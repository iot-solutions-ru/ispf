package com.ispf.plugin.sim.experiment;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.Replication;
import com.ispf.plugin.sim.engine.SimResults;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Runs experiment designs against a compiled model using {@link Replication}.
 * Pure Java — callable without Spring.
 */
public final class ExperimentRunner {

    private final CompiledSimModel model;
    private final Function<CompiledSimModel, Replication> replicationFactory;

    public ExperimentRunner(CompiledSimModel model) {
        this(model, Replication::new);
    }

    ExperimentRunner(CompiledSimModel model, Function<CompiledSimModel, Replication> replicationFactory) {
        this.model = model;
        this.replicationFactory = replicationFactory;
    }

    public MonteCarloResult runMonteCarlo(ExperimentSpec spec, Map<String, Double> params, AtomicBoolean cancel) {
        Map<String, Double> effective = mergeParams(spec.baseParams(), params);
        long salt = ReplicationSeeds.scenarioSalt(effective);
        Map<String, List<Double>> accum = new LinkedHashMap<>();
        Set<String> kpiKeys = null;
        List<Long> seedsUsed = new ArrayList<>();
        int n = 0;
        boolean stoppedEarly = false;
        boolean cancelled = false;

        for (int i = 0; i < spec.maxReplications(); i++) {
            if (cancel != null && cancel.get()) {
                cancelled = true;
                stoppedEarly = true;
                break;
            }
            long seed = ReplicationSeeds.seedForReplication(spec, i, salt);
            SimResults result = runOneReplication(seed, effective, cancel);
            if (cancel != null && cancel.get()) {
                cancelled = true;
                stoppedEarly = true;
                break;
            }
            if (kpiKeys == null) {
                kpiKeys = resolveKpiKeysFromSpecOrResult(spec, result);
                for (String k : kpiKeys) {
                    accum.put(k, new ArrayList<>());
                }
            }
            seedsUsed.add(seed);
            n++;
            recordKpiSamples(accum, kpiKeys, result);
            if (spec.stopRule() == StopRule.CI_HALFWIDTH && n >= spec.minReplications()) {
                List<Double> primarySamples = accum.get(spec.primaryKpi());
                if (primarySamples != null && !primarySamples.isEmpty()) {
                    KpiEstimate primary = SampleStats.estimate(spec.primaryKpi(), primarySamples);
                    if (primary.halfWidth95() <= spec.ciHalfWidthTarget()) {
                        stoppedEarly = n < spec.maxReplications();
                        break;
                    }
                }
            }
            if (spec.stopRule() == StopRule.FIXED && n >= spec.maxReplications()) {
                break;
            }
        }

        if (kpiKeys == null) {
            kpiKeys = Set.of();
        }
        List<KpiEstimate> estimates = new ArrayList<>();
        for (String k : kpiKeys) {
            estimates.add(SampleStats.estimate(k, accum.getOrDefault(k, List.of())));
        }
        return new MonteCarloResult(
                n,
                spec.stopRule(),
                spec.seedPolicy(),
                stoppedEarly || cancelled,
                estimates,
                List.copyOf(seedsUsed)
        );
    }

    /** One-factor-at-a-time sensitivity table. */
    public List<VariationRow> runOneFactorAtATime(ExperimentSpec spec, AtomicBoolean cancel) {
        List<ExperimentFactor> factors = spec.factors();
        if (factors.isEmpty()) {
            throw new IllegalArgumentException("ExperimentSpec.factors required for variation");
        }
        List<VariationRow> rows = new ArrayList<>();
        int reps = spec.maxReplications();
        ExperimentSpec cellSpec = ExperimentSpec.builder()
                .baseParams(spec.baseParams())
                .baseSeed(spec.baseSeed())
                .seedPolicy(spec.seedPolicy())
                .stopRule(StopRule.FIXED)
                .minReplications(reps)
                .maxReplications(reps)
                .kpiNames(spec.kpiNames())
                .build();

        for (ExperimentFactor factor : factors) {
            for (double level : factor.levels()) {
                if (cancel != null && cancel.get()) {
                    return rows;
                }
                Map<String, Double> params = new LinkedHashMap<>(spec.baseParams());
                params.put(factor.parameterName(), level);
                MonteCarloResult mc = runMonteCarlo(cellSpec, params, cancel);
                rows.add(new VariationRow(factor.parameterName(), level, mc.replicationsRun(), mc.kpiEstimates()));
            }
        }
        return rows;
    }

    /** Paired CRN comparison: same replication seeds for {@code paramsA} and {@code paramsB}. */
    public CrnPairResult comparePairedCrn(
            ExperimentSpec spec,
            Map<String, Double> paramsA,
            Map<String, Double> paramsB,
            String primaryKpi,
            AtomicBoolean cancel
    ) {
        if (spec.seedPolicy() != SeedPolicy.CRN) {
            throw new IllegalArgumentException("comparePairedCrn requires SeedPolicy.CRN");
        }
        Map<String, Double> a = mergeParams(spec.baseParams(), paramsA);
        Map<String, Double> b = mergeParams(spec.baseParams(), paramsB);
        int reps = spec.maxReplications();
        List<Double> samplesA = new ArrayList<>();
        List<Double> samplesB = new ArrayList<>();
        List<Double> diffs = new ArrayList<>();
        long salt = 0L; // CRN ignores scenario salt for replication index alignment

        for (int i = 0; i < reps; i++) {
            if (cancel != null && cancel.get()) {
                break;
            }
            long seed = ReplicationSeeds.seedForReplication(spec, i, salt);
            double kpiA = runOneReplication(seed, a, cancel).kpi().getOrDefault(primaryKpi, Double.NaN);
            if (cancel != null && cancel.get()) {
                break;
            }
            double kpiB = runOneReplication(seed, b, cancel).kpi().getOrDefault(primaryKpi, Double.NaN);
            if (cancel != null && cancel.get()) {
                break;
            }
            samplesA.add(kpiA);
            samplesB.add(kpiB);
            if (!Double.isNaN(kpiA) && !Double.isNaN(kpiB)) {
                diffs.add(kpiA - kpiB);
            }
        }
        return new CrnPairResult(
                diffs.size(),
                primaryKpi,
                SampleStats.estimate(primaryKpi, samplesA),
                SampleStats.estimate(primaryKpi, samplesB),
                SampleStats.estimate(primaryKpi + ".diff(A-B)", diffs),
                List.copyOf(diffs)
        );
    }

    /** Exposed for tests asserting CRN seed alignment across scenarios. */
    public static long replicationSeed(ExperimentSpec spec, int replicationIndex, Map<String, Double> scenarioParams) {
        return ReplicationSeeds.seedForReplication(spec, replicationIndex, ReplicationSeeds.scenarioSalt(scenarioParams));
    }

    private SimResults runOneReplication(long seed, Map<String, Double> params, AtomicBoolean cancel) {
        Replication rep = replicationFactory.apply(model);
        return rep.run(seed, params, Map.of(), cancel != null ? cancel : new AtomicBoolean(false));
    }

    private static Set<String> resolveKpiKeysFromSpecOrResult(ExperimentSpec spec, SimResults firstResult) {
        Set<String> keys;
        if (!spec.kpiNames().isEmpty()) {
            keys = new LinkedHashSet<>(spec.kpiNames());
        } else {
            keys = new LinkedHashSet<>(firstResult.kpi().keySet());
        }
        if (spec.stopRule() == StopRule.CI_HALFWIDTH && spec.primaryKpi() != null && !spec.primaryKpi().isBlank()) {
            keys.add(spec.primaryKpi());
        }
        return keys;
    }

    private static void recordKpiSamples(Map<String, List<Double>> accum, Set<String> kpiKeys, SimResults result) {
        for (String k : kpiKeys) {
            double v = result.kpi().getOrDefault(k, Double.NaN);
            if (!Double.isNaN(v)) {
                accum.get(k).add(v);
            }
        }
    }

    private static Map<String, Double> mergeParams(Map<String, Double> base, Map<String, Double> overlay) {
        Map<String, Double> out = new LinkedHashMap<>();
        if (base != null) {
            out.putAll(base);
        }
        if (overlay != null) {
            out.putAll(overlay);
        }
        return out;
    }
}