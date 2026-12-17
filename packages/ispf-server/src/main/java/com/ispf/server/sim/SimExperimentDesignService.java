package com.ispf.server.sim;

import com.ispf.plugin.sim.experiment.CrnPairResult;
import com.ispf.plugin.sim.experiment.ExperimentFactor;
import com.ispf.plugin.sim.experiment.ExperimentSpec;
import com.ispf.plugin.sim.experiment.ExperimentRunner;
import com.ispf.plugin.sim.experiment.MonteCarloResult;
import com.ispf.plugin.sim.experiment.OptimizerApi;
import com.ispf.plugin.sim.experiment.ParallelExperimentFanOut;
import com.ispf.plugin.sim.experiment.SeedPolicy;
import com.ispf.plugin.sim.experiment.StopRule;
import com.ispf.plugin.sim.experiment.VariationRow;
import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.server.platform.PlatformJobService;
import tools.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Queues and runs E3 experiment designs (Monte Carlo, OFAT, CRN, optimizer) via {@code sim_experiment} jobs. */
@Service
public class SimExperimentDesignService {

    public static final int MAX_REPLICATIONS = 10_000;
    public static final int MAX_REPLICATIONS_PER_LEVEL = 1_000;
    public static final int MAX_FACTOR_LEVELS = 50;
    public static final int MAX_FACTORS = 32;
    /** Cap on OFAT work: Σ(levels) × replicationsPerLevel. */
    public static final int MAX_SENSITIVITY_TOTAL_REPLICATIONS = 50_000;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final PlatformJobService jobService;
    private final SimModelService modelService;
    private final SimTwinBindingService bindings;

    public SimExperimentDesignService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            PlatformJobService jobService,
            SimModelService modelService,
            @org.springframework.context.annotation.Lazy SimTwinBindingService bindings
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.jobService = jobService;
        this.modelService = modelService;
        this.bindings = bindings;
    }

    @Transactional
    public Map<String, Object> queueMonteCarlo(
            String modelPath,
            MonteCarloDesignRequest request,
            String createdBy
    ) {
        modelService.ensureSimModelStructure(modelPath);
        ExperimentSpec spec = toSpec(request);
        validateMonteCarloSpec(spec);
        UUID experimentId = UUID.randomUUID();
        Instant now = Instant.now();
        Map<String, Object> plan = basePlan(ParallelExperimentFanOut.DESIGN_MONTE_CARLO, spec, request.params());
        String name = request.name() != null ? request.name() : "monte-carlo-" + experimentId;
        return enqueueExperiment(
                modelPath,
                name,
                experimentId,
                plan,
                ParallelExperimentFanOut.DESIGN_MONTE_CARLO,
                request.params(),
                createdBy,
                now
        );
    }

    @Transactional
    public Map<String, Object> queueSensitivity(
            String modelPath,
            SensitivityDesignRequest request,
            String createdBy
    ) {
        modelService.ensureSimModelStructure(modelPath);
        if (request.factors() == null || request.factors().isEmpty()) {
            throw new IllegalArgumentException("factors are required for sensitivity design");
        }
        Instant now = Instant.now();
        ExperimentSpec spec = ExperimentSpec.builder()
                .baseParams(request.baseParams() != null ? request.baseParams() : Map.of())
                .baseSeed(request.baseSeed() != null ? request.baseSeed() : now.toEpochMilli())
                .seedPolicy(parseSeedPolicy(request.seedPolicy()))
                .minReplications(request.replicationsPerLevel())
                .maxReplications(request.replicationsPerLevel())
                .kpiNames(request.kpiNames())
                .factors(request.factors().stream().map(SimExperimentDesignService::toFactor).toList())
                .useParallel(Boolean.TRUE.equals(request.useParallel()))
                .build();
        validateSensitivitySpec(spec);
        UUID experimentId = UUID.randomUUID();
        Map<String, Object> plan = basePlan(ParallelExperimentFanOut.DESIGN_SENSITIVITY, spec, Map.of());
        String name = request.name() != null ? request.name() : "sensitivity-" + experimentId;
        return enqueueExperiment(
                modelPath,
                name,
                experimentId,
                plan,
                ParallelExperimentFanOut.DESIGN_SENSITIVITY,
                Map.of(),
                createdBy,
                now
        );
    }

    @Transactional
    public Map<String, Object> queueCrnCompare(
            String modelPath,
            CrnCompareDesignRequest request,
            String createdBy
    ) {
        modelService.ensureSimModelStructure(modelPath);
        if (request.paramsA() == null || request.paramsB() == null) {
            throw new IllegalArgumentException("paramsA and paramsB are required for CRN compare");
        }
        if (request.primaryKpi() == null || request.primaryKpi().isBlank()) {
            throw new IllegalArgumentException("primaryKpi is required for CRN compare");
        }
        Instant now = Instant.now();
        int reps = request.replications() != null ? request.replications() : 10;
        if (reps < 1 || reps > MAX_REPLICATIONS) {
            throw new IllegalArgumentException("replications must be between 1 and " + MAX_REPLICATIONS);
        }
        ExperimentSpec spec = ExperimentSpec.builder()
                .baseParams(request.baseParams() != null ? request.baseParams() : Map.of())
                .baseSeed(request.baseSeed() != null ? request.baseSeed() : now.toEpochMilli())
                .seedPolicy(SeedPolicy.CRN)
                .stopRule(StopRule.FIXED)
                .minReplications(reps)
                .maxReplications(reps)
                .primaryKpi(request.primaryKpi())
                .kpiNames(request.kpiNames())
                .useParallel(Boolean.TRUE.equals(request.useParallel()))
                .build();
        UUID experimentId = UUID.randomUUID();
        Map<String, Object> plan = basePlan(ParallelExperimentFanOut.DESIGN_CRN_COMPARE, spec, Map.of());
        plan.put("paramsA", request.paramsA());
        plan.put("paramsB", request.paramsB());
        plan.put("primaryKpi", request.primaryKpi());
        String name = request.name() != null ? request.name() : "crn-compare-" + experimentId;
        return enqueueExperiment(
                modelPath,
                name,
                experimentId,
                plan,
                ParallelExperimentFanOut.DESIGN_CRN_COMPARE,
                Map.of(),
                createdBy,
                now
        );
    }

    /**
     * Enqueues an optimizer plan on {@code sim_experiment}. REST must not run optimize synchronously —
     * cancel/heartbeat come from {@link SimExperimentDesignJobExecutor}.
     */
    @Transactional
    public Map<String, Object> queueOptimizer(
            String modelPath,
            Map<String, Object> requestBody,
            String createdBy
    ) {
        modelService.ensureSimModelStructure(modelPath);
        if (requestBody == null || requestBody.isEmpty()) {
            throw new IllegalArgumentException("optimizer request required");
        }
        Map<String, Object> optimizerRequest = new LinkedHashMap<>(requestBody);
        optimizerRequest.remove("modelPath");
        optimizerRequest.remove("_compiledModel");
        // Validate parse + method requirements at enqueue time → 400, not a failed job.
        OptimizerApi.OptimizationRequest parsed = OptimizerApi.OptimizationRequest.fromMap(optimizerRequest);
        validateOptimizerRequest(parsed);
        // Persist resolved seeds so job re-parse does not draw a new System.currentTimeMillis().
        optimizerRequest.put("baseSeed", parsed.experimentSpec().baseSeed());
        optimizerRequest.put("searchSeed", parsed.searchSeed());

        Instant now = Instant.now();
        UUID experimentId = UUID.randomUUID();
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("type", ParallelExperimentFanOut.DESIGN_OPTIMIZER);
        plan.put("spec", specToMap(parsed.experimentSpec()));
        plan.put("params", Map.of());
        plan.put("optimizerRequest", optimizerRequest);
        Object rawName = requestBody.get("name");
        String name = rawName instanceof String s && !s.isBlank()
                ? s
                : "optimizer-" + experimentId;
        return enqueueExperiment(
                modelPath,
                name,
                experimentId,
                plan,
                ParallelExperimentFanOut.DESIGN_OPTIMIZER,
                Map.of(),
                createdBy,
                now
        );
    }

    static void validateOptimizerRequest(OptimizerApi.OptimizationRequest request) {
        switch (request.method()) {
            case GRID -> OptimizerApi.validateGridCellCount(request.factors());
            case GA, CMA_ES -> {
                if (request.continuousBounds() == null || request.continuousBounds().isEmpty()) {
                    throw new IllegalArgumentException(
                            request.method() + " optimizer requires continuousBounds");
                }
            }
        }
    }

    private Map<String, Object> enqueueExperiment(
            String modelPath,
            String name,
            UUID experimentId,
            Map<String, Object> plan,
            String design,
            Map<String, Double> params,
            String createdBy,
            Instant now
    ) {
        plan = new LinkedHashMap<>(plan);
        plan.put("inputSnapshot", SimInputs.capture(modelPath, modelService, bindings, Map.of()));
        jdbcTemplate.update(
                """
                        INSERT INTO sim_experiments
                            (experiment_id, model_path, name, status, plan_json, created_at, created_by, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                experimentId,
                modelPath,
                name,
                "QUEUED",
                writeJson(plan),
                Timestamp.from(now),
                createdBy,
                Timestamp.from(now)
        );
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("modelPath", modelPath);
        payload.put("experimentId", experimentId.toString());
        payload.put("design", design);
        payload.put("params", params != null ? params : Map.of());
        UUID jobId = jobService.submit(PlatformJobService.TYPE_SIM_EXPERIMENT, payload, createdBy);
        return Map.of(
                "experimentId", experimentId.toString(),
                "jobId", jobId.toString(),
                "status", "QUEUED",
                "design", design
        );
    }

    public Map<String, Object> getExperiment(UUID experimentId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                """
                        SELECT experiment_id, model_path, name, status, plan_json, created_at, created_by, updated_at
                        FROM sim_experiments WHERE experiment_id = ?
                        """,
                experimentId
        );
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Unknown experiment: " + experimentId);
        }
        return rows.getFirst();
    }

    /**
     * Marks an experiment cancelled only while it is still QUEUED/RUNNING.
     * No-ops when status is already COMPLETED or FAILED so a late cancel cannot overwrite a terminal result.
     */
    void markExperimentCancelled(UUID experimentId, UUID jobId) {
        int updated = jobService.writeOwned(jobId, () -> jdbcTemplate.update(
                """
                        UPDATE sim_experiments SET status = ?, updated_at = ?
                        WHERE experiment_id = ? AND status IN (?, ?)
                        """,
                "CANCELLED",
                Timestamp.from(Instant.now()),
                experimentId,
                "QUEUED",
                "RUNNING"
        ));
        if (updated > 0) {
            jobService.updateProgress(jobId, 0, "cancelled");
        }
    }

    /** Runs design inline (job worker / tests). */
    public Map<String, Object> executeDesignJob(
            UUID experimentId,
            String modelPath,
            String design,
            Map<String, Double> params,
            UUID jobId,
            PlatformJobService jobService,
            AtomicBoolean cancel
    ) {
        AtomicBoolean effectiveCancel = cancel != null ? cancel : new AtomicBoolean(false);
        try {
            Map<String, Object> row = getExperiment(experimentId);
            Map<String, Object> plan = readJsonMap(String.valueOf(row.get("plan_json")));
            // The previous worker may have committed the design before it lost the job lease.
            String previous = String.valueOf(row.get("status"));
            if ("COMPLETED".equals(previous) || "TRUNCATED".equals(previous)) {
                Map<String, Object> saved = toObjectMap(plan.get("results"));
                saved.put("status", previous);
                return saved;
            }
            if ("CANCELLED".equals(previous)) return Map.of("status", previous);
            if ("FAILED".equals(previous)) throw new IllegalStateException("Experiment already failed");
            ExperimentSpec spec = specFromPlan(plan);

            // Legacy queued designs predate snapshots.
            SimInputs inputs = plan.containsKey("inputSnapshot")
                    ? objectMapper.convertValue(plan.get("inputSnapshot"), SimInputs.class)
                    : SimInputs.capture(modelPath, modelService, bindings, Map.of());
            plan.put("inputSnapshot", inputs);
            CompiledSimModel compiled = modelService.compileDocument(inputs.expandedDocument());
            ExperimentRunner runner = new ExperimentRunner(compiled, inputs.params(), inputs.initState());

            jobService.writeOwned(jobId, () -> jdbcTemplate.update(
                    "UPDATE sim_experiments SET status = ?, updated_at = ? WHERE experiment_id = ?",
                    "RUNNING",
                    Timestamp.from(Instant.now()),
                    experimentId
            ));

            Map<String, Object> resultsPayload = new LinkedHashMap<>();
            resultsPayload.put("design", design);
            if (effectiveCancel.get()) {
                markExperimentCancelled(experimentId, jobId);
                resultsPayload.put("status", "CANCELLED");
                return resultsPayload;
            }
            if (ParallelExperimentFanOut.DESIGN_SENSITIVITY.equals(design)) {
                List<VariationRow> table = runner.runOneFactorAtATime(spec, effectiveCancel);
                resultsPayload.put("variationTable", variationToMaps(table));
            } else if (ParallelExperimentFanOut.DESIGN_CRN_COMPARE.equals(design)) {
                Map<String, Double> paramsA = toDoubleParamMap(plan.get("paramsA"));
                Map<String, Double> paramsB = toDoubleParamMap(plan.get("paramsB"));
                String primaryKpi = plan.get("primaryKpi") != null
                        ? String.valueOf(plan.get("primaryKpi"))
                        : spec.primaryKpi();
                CrnPairResult pair = runner.comparePairedCrn(spec, paramsA, paramsB, primaryKpi, effectiveCancel);
                resultsPayload.put("crnCompare", crnPairToMap(pair));
            } else if (ParallelExperimentFanOut.DESIGN_OPTIMIZER.equals(design)) {
                Map<String, Object> optimizerRequest = toObjectMap(plan.get("optimizerRequest"));
                if (optimizerRequest.isEmpty()) {
                    throw new IllegalArgumentException("plan_json missing optimizerRequest");
                }
                OptimizerApi.OptimizationRequest optReq = OptimizerApi.OptimizationRequest.fromMap(optimizerRequest);
                OptimizerApi.OptimizationResult opt =
                        OptimizerApi.optimize(compiled, optReq, effectiveCancel, runner);
                resultsPayload.put("optimizer", opt.toMap());
            } else {
                MonteCarloResult mc = runner.runMonteCarlo(spec, params, effectiveCancel);
                resultsPayload.put("monteCarlo", monteCarloToMap(mc));
            }
            if (effectiveCancel.get()) {
                markExperimentCancelled(experimentId, jobId);
                resultsPayload.put("status", "CANCELLED");
                return resultsPayload;
            }
            String terminalStatus = "COMPLETED";
            if (resultsPayload.get("optimizer") instanceof Map<?, ?> optMap
                    && "TRUNCATED".equals(String.valueOf(optMap.get("status")))) {
                terminalStatus = "TRUNCATED";
            }
            plan.put("results", resultsPayload);
            plan.put("status", terminalStatus);
            String persistedStatus = terminalStatus;
            jobService.writeOwned(jobId, () -> jdbcTemplate.update(
                    "UPDATE sim_experiments SET status = ?, plan_json = ?, updated_at = ? WHERE experiment_id = ?",
                    persistedStatus,
                    writeJson(plan),
                    Timestamp.from(Instant.now()),
                    experimentId
            ));
            jobService.updateProgress(jobId, 100, terminalStatus.toLowerCase(Locale.ROOT));
            resultsPayload.put("status", terminalStatus);
            return resultsPayload;
        } catch (Exception ex) {
            // Never overwrite an already-terminal COMPLETED/TRUNCATED row (e.g. late updateProgress failure).
            String status = effectiveCancel.get() ? "CANCELLED" : "FAILED";
            try {
                jobService.writeOwned(jobId, () -> jdbcTemplate.update(
                        """
                                UPDATE sim_experiments SET status = ?, updated_at = ?
                                WHERE experiment_id = ? AND status IN (?, ?)
                                """,
                        status,
                        Timestamp.from(Instant.now()),
                        experimentId,
                        "QUEUED",
                        "RUNNING"
                ));
            } catch (RuntimeException statusFailure) {
                if (statusFailure != ex) ex.addSuppressed(statusFailure);
            }
            throw ex;
        }
    }

    static void validateMonteCarloSpec(ExperimentSpec spec) {
        if (spec.maxReplications() > MAX_REPLICATIONS || spec.minReplications() > MAX_REPLICATIONS) {
            throw new IllegalArgumentException(
                    "replications must not exceed " + MAX_REPLICATIONS + " (got max="
                            + spec.maxReplications() + ", min=" + spec.minReplications() + ")");
        }
    }

    static void validateSensitivitySpec(ExperimentSpec spec) {
        if (spec.maxReplications() > MAX_REPLICATIONS_PER_LEVEL) {
            throw new IllegalArgumentException(
                    "replicationsPerLevel must not exceed " + MAX_REPLICATIONS_PER_LEVEL);
        }
        if (spec.factors().size() > MAX_FACTORS) {
            throw new IllegalArgumentException("too many factors (max " + MAX_FACTORS + ")");
        }
        long levelCount = 0L;
        for (ExperimentFactor factor : spec.factors()) {
            if (factor.levels().size() > MAX_FACTOR_LEVELS) {
                throw new IllegalArgumentException(
                        "factor " + factor.parameterName() + " has too many levels (max " + MAX_FACTOR_LEVELS + ")");
            }
            levelCount += factor.levels().size();
        }
        long totalReplications = levelCount * (long) spec.maxReplications();
        if (totalReplications > MAX_SENSITIVITY_TOTAL_REPLICATIONS) {
            throw new IllegalArgumentException(
                    "sensitivity design exceeds " + MAX_SENSITIVITY_TOTAL_REPLICATIONS
                            + " total replications (Σ(levels) × replicationsPerLevel = " + totalReplications + ")");
        }
    }

    private static Map<String, Object> basePlan(String design, ExperimentSpec spec, Map<String, Double> params) {
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("type", design);
        plan.put("spec", specToMap(spec));
        plan.put("params", params != null ? params : Map.of());
        return plan;
    }

    static ExperimentSpec toSpec(MonteCarloDesignRequest request) {
        int minRep = resolveReplicationCount(request.minReplications(), request.maxReplications());
        int maxRep = resolveReplicationCount(request.maxReplications(), request.minReplications());
        if (minRep > maxRep) {
            throw new IllegalArgumentException(
                    "minReplications must not exceed maxReplications (got min=" + minRep + ", max=" + maxRep + ")");
        }
        return ExperimentSpec.builder()
                .baseParams(request.baseParams() != null ? request.baseParams() : Map.of())
                .baseSeed(request.baseSeed() != null ? request.baseSeed() : System.currentTimeMillis())
                .seedPolicy(parseSeedPolicy(request.seedPolicy()))
                .stopRule(parseStopRule(request.stopRule()))
                .primaryKpi(request.primaryKpi())
                .ciHalfWidthTarget(request.ciHalfWidthTarget() != null ? request.ciHalfWidthTarget() : 0.05)
                .minReplications(minRep)
                .maxReplications(maxRep)
                .kpiNames(request.kpiNames())
                .useParallel(Boolean.TRUE.equals(request.useParallel()))
                .build();
    }

    static int resolveReplicationCount(Integer primary, Integer fallback) {
        if (primary != null) {
            return primary;
        }
        if (fallback != null) {
            return fallback;
        }
        return 10;
    }

    static ExperimentSpec specFromPlan(Map<String, Object> plan) {
        @SuppressWarnings("unchecked")
        Map<String, Object> specMap = (Map<String, Object>) plan.get("spec");
        if (specMap == null) {
            throw new IllegalArgumentException("plan_json missing spec");
        }
        ExperimentSpec.Builder b = ExperimentSpec.builder();
        if (specMap.get("baseParams") instanceof Map<?, ?> bp) {
            Map<String, Double> baseParams = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : bp.entrySet()) {
                if (e.getValue() instanceof Number num) {
                    baseParams.put(String.valueOf(e.getKey()), num.doubleValue());
                }
            }
            b.baseParams(baseParams);
        }
        if (specMap.get("baseSeed") instanceof Number n) {
            b.baseSeed(n.longValue());
        }
        b.seedPolicy(parseSeedPolicy(stringVal(specMap.get("seedPolicy"))));
        b.stopRule(parseStopRule(stringVal(specMap.get("stopRule"))));
        if (specMap.get("primaryKpi") != null) {
            b.primaryKpi(stringVal(specMap.get("primaryKpi")));
        }
        if (specMap.get("ciHalfWidthTarget") instanceof Number n) {
            b.ciHalfWidthTarget(n.doubleValue());
        }
        if (specMap.get("minReplications") instanceof Number n) {
            b.minReplications(n.intValue());
        }
        if (specMap.get("maxReplications") instanceof Number n) {
            b.maxReplications(n.intValue());
        }
        if (specMap.get("kpiNames") instanceof List<?> names) {
            b.kpiNames(names.stream().map(String::valueOf).toList());
        }
        if (specMap.get("factors") instanceof List<?> factors) {
            List<ExperimentFactor> parsed = new ArrayList<>();
            for (Object fo : factors) {
                if (fo instanceof Map<?, ?> fm) {
                    String pname = stringVal(fm.get("parameterName"));
                    Object levels = fm.get("levels");
                    if (levels instanceof List<?> lv) {
                        parsed.add(new ExperimentFactor(pname, lv.stream().map(v -> ((Number) v).doubleValue()).toList()));
                    }
                }
            }
            b.factors(parsed);
        }
        if (specMap.get("useParallel") instanceof Boolean up) {
            b.useParallel(up);
        } else if (specMap.get("useParallel") != null) {
            b.useParallel(Boolean.parseBoolean(String.valueOf(specMap.get("useParallel"))));
        }
        return b.build();
    }

    static Map<String, Object> specToMap(ExperimentSpec spec) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("baseParams", spec.baseParams());
        m.put("baseSeed", spec.baseSeed());
        m.put("seedPolicy", spec.seedPolicy().name());
        m.put("stopRule", spec.stopRule().name());
        m.put("primaryKpi", spec.primaryKpi());
        m.put("ciHalfWidthTarget", spec.ciHalfWidthTarget());
        m.put("minReplications", spec.minReplications());
        m.put("maxReplications", spec.maxReplications());
        m.put("kpiNames", spec.kpiNames());
        m.put("factors", spec.factors().stream().map(f -> Map.of(
                "parameterName", f.parameterName(),
                "levels", f.levels()
        )).toList());
        m.put("useParallel", spec.useParallel());
        return m;
    }

    private static Map<String, Object> monteCarloToMap(MonteCarloResult mc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("replicationsRun", mc.replicationsRun());
        m.put("stoppedEarly", mc.stoppedEarly());
        m.put("seedPolicy", mc.seedPolicy().name());
        m.put("stopRule", mc.stopRule().name());
        m.put("replicationSeeds", mc.replicationSeeds());
        m.put("kpiEstimates", mc.kpiEstimates().stream().map(e -> Map.of(
                "name", e.name(),
                "mean", e.mean(),
                "sampleStdDev", e.sampleStdDev(),
                "halfWidth95", e.halfWidth95(),
                "n", e.n()
        )).toList());
        return m;
    }

    private static List<Map<String, Object>> variationToMaps(List<VariationRow> table) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (VariationRow row : table) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("factor", row.factor());
            r.put("level", row.level());
            r.put("replications", row.replications());
            r.put("kpiEstimates", row.kpiEstimates().stream().map(e -> Map.of(
                    "name", e.name(),
                    "mean", e.mean(),
                    "halfWidth95", e.halfWidth95(),
                    "n", e.n()
            )).toList());
            out.add(r);
        }
        return out;
    }

    private static Map<String, Object> crnPairToMap(CrnPairResult pair) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("replications", pair.replications());
        m.put("primaryKpi", pair.primaryKpi());
        m.put("scenarioA", kpiEstimateToMap(pair.scenarioA()));
        m.put("scenarioB", kpiEstimateToMap(pair.scenarioB()));
        m.put("pairedDifference", kpiEstimateToMap(pair.pairedDifference()));
        m.put("perReplicationDifference", pair.perReplicationDifference());
        return m;
    }

    private static Map<String, Object> kpiEstimateToMap(com.ispf.plugin.sim.experiment.KpiEstimate e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", e.name());
        m.put("mean", e.mean());
        m.put("sampleStdDev", e.sampleStdDev());
        m.put("halfWidth95", e.halfWidth95());
        m.put("n", e.n());
        return m;
    }

    private static Map<String, Double> toDoubleParamMap(Object raw) {
        Map<String, Double> out = new LinkedHashMap<>();
        if (raw instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getValue() instanceof Number n) {
                    out.put(String.valueOf(e.getKey()), n.doubleValue());
                }
            }
        }
        return out;
    }

    private static Map<String, Object> toObjectMap(Object raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (raw instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                out.put(String.valueOf(e.getKey()), e.getValue());
            }
        }
        return out;
    }

    private static ExperimentFactor toFactor(FactorLevels f) {
        return new ExperimentFactor(f.parameterName(), f.levels());
    }

    private static SeedPolicy parseSeedPolicy(String raw) {
        if (raw == null || raw.isBlank()) {
            return SeedPolicy.INDEPENDENT;
        }
        return SeedPolicy.valueOf(raw.toUpperCase(Locale.ROOT));
    }

    private static StopRule parseStopRule(String raw) {
        if (raw == null || raw.isBlank()) {
            return StopRule.FIXED;
        }
        return StopRule.valueOf(raw.toUpperCase(Locale.ROOT));
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Map<String, Object> readJsonMap(String json) {
        try {
            return objectMapper.readValue(json, new tools.jackson.core.type.TypeReference<>() {
            });
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private static String stringVal(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    public record MonteCarloDesignRequest(
            String name,
            Map<String, Double> baseParams,
            Map<String, Double> params,
            Long baseSeed,
            String seedPolicy,
            String stopRule,
            String primaryKpi,
            Double ciHalfWidthTarget,
            Integer minReplications,
            Integer maxReplications,
            List<String> kpiNames,
            Boolean useParallel
    ) {
        /** Back-compat for callers omitting useParallel. */
        public MonteCarloDesignRequest(
                String name,
                Map<String, Double> baseParams,
                Map<String, Double> params,
                Long baseSeed,
                String seedPolicy,
                String stopRule,
                String primaryKpi,
                Double ciHalfWidthTarget,
                Integer minReplications,
                Integer maxReplications,
                List<String> kpiNames
        ) {
            this(
                    name, baseParams, params, baseSeed, seedPolicy, stopRule, primaryKpi,
                    ciHalfWidthTarget, minReplications, maxReplications, kpiNames, false
            );
        }
    }

    public record FactorLevels(String parameterName, List<Double> levels) {
    }

    public record SensitivityDesignRequest(
            String name,
            Map<String, Double> baseParams,
            Long baseSeed,
            String seedPolicy,
            int replicationsPerLevel,
            List<String> kpiNames,
            List<FactorLevels> factors,
            Boolean useParallel
    ) {
        public SensitivityDesignRequest(
                String name,
                Map<String, Double> baseParams,
                Long baseSeed,
                String seedPolicy,
                int replicationsPerLevel,
                List<String> kpiNames,
                List<FactorLevels> factors
        ) {
            this(name, baseParams, baseSeed, seedPolicy, replicationsPerLevel, kpiNames, factors, false);
        }
    }

    public record CrnCompareDesignRequest(
            String name,
            Map<String, Double> baseParams,
            Map<String, Double> paramsA,
            Map<String, Double> paramsB,
            Long baseSeed,
            String primaryKpi,
            Integer replications,
            List<String> kpiNames,
            Boolean useParallel
    ) {
    }
}