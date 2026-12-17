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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Runs experiment designs against a compiled model using {@link Replication}.
 * Pure Java — callable without Spring.
 *
 * <p>When {@link ExperimentSpec#useParallel()} is true, replications fan out on
 * {@link ExperimentParallelism#pool()} (in-JVM only; not a cluster scheduler). Cancel is cooperative:
 * pending tasks check the flag before starting; in-flight replications see the same
 * {@link AtomicBoolean}.</p>
 */
public final class ExperimentRunner {

    private final CompiledSimModel model;
    private final Map<String, Double> boundParams;
    private final Map<String, Object> initialState;
    private final Function<CompiledSimModel, Replication> replicationFactory;

    public ExperimentRunner(CompiledSimModel model) {
        this(model, Replication::new);
    }

    ExperimentRunner(CompiledSimModel model, Function<CompiledSimModel, Replication> replicationFactory) {
        this(model, replicationFactory, Map.of(), Map.of());
    }

    public ExperimentRunner(CompiledSimModel model, Map<String, Double> boundParams, Map<String, Object> initialState) {
        this(model, Replication::new, boundParams, initialState);
    }

    private ExperimentRunner(CompiledSimModel model, Function<CompiledSimModel, Replication> replicationFactory,
                             Map<String, Double> boundParams, Map<String, Object> initialState) {
        this.boundParams = Map.copyOf(boundParams);
        this.initialState = Map.copyOf(initialState);
        this.model = model;
        this.replicationFactory = replicationFactory;
    }

    public MonteCarloResult runMonteCarlo(ExperimentSpec spec, Map<String, Double> params, AtomicBoolean cancel) {
        if (spec.useParallel()) {
            return runMonteCarloParallel(spec, params, cancel);
        }
        return runMonteCarloSequential(spec, params, cancel);
    }

    private MonteCarloResult runMonteCarloSequential(
            ExperimentSpec spec,
            Map<String, Double> params,
            AtomicBoolean cancel
    ) {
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

        return toMonteCarloResult(spec, kpiKeys, accum, seedsUsed, n, stoppedEarly || cancelled);
    }

    /**
     * Parallel FIXED: submit all replications to {@link ExperimentParallelism#pool()}.
     * Parallel CI_HALFWIDTH: run in batches of pool parallelism, stop when half-width met.
     */
    private MonteCarloResult runMonteCarloParallel(
            ExperimentSpec spec,
            Map<String, Double> params,
            AtomicBoolean cancel
    ) {
        Map<String, Double> effective = mergeParams(spec.baseParams(), params);
        long salt = ReplicationSeeds.scenarioSalt(effective);
        AtomicBoolean effectiveCancel = cancel != null ? cancel : new AtomicBoolean(false);

        if (spec.stopRule() == StopRule.FIXED) {
            return runFixedParallel(spec, effective, salt, effectiveCancel);
        }
        return runCiBatchParallel(spec, effective, salt, effectiveCancel);
    }

    private MonteCarloResult runFixedParallel(
            ExperimentSpec spec,
            Map<String, Double> effective,
            long salt,
            AtomicBoolean cancel
    ) {
        int total = spec.maxReplications();
        List<Future<ReplicationOutcome>> futures = new ArrayList<>(total);
        ExecutorService pool = ExperimentParallelism.pool();
        for (int i = 0; i < total; i++) {
            final int index = i;
            futures.add(pool.submit(() -> {
                if (cancel.get()) {
                    return null;
                }
                long seed = ReplicationSeeds.seedForReplication(spec, index, salt);
                SimResults result = runOneReplication(seed, effective, cancel);
                if (cancel.get()) {
                    return null;
                }
                return new ReplicationOutcome(index, seed, result);
            }));
        }

        Map<String, List<Double>> accum = new LinkedHashMap<>();
        Set<String> kpiKeys = null;
        List<Long> seedsUsed = new ArrayList<>();
        int n = 0;
        boolean cancelled = false;
        List<ReplicationOutcome> ordered = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            ordered.add(null);
        }
        for (Future<ReplicationOutcome> future : futures) {
            try {
                ReplicationOutcome outcome = future.get();
                if (outcome == null) {
                    cancelled = true;
                    continue;
                }
                ordered.set(outcome.index(), outcome);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                cancel.set(true);
                cancelled = true;
                break;
            } catch (ExecutionException ee) {
                cancel.set(true);
                throw unwrapExecution(ee);
            }
        }
        for (ReplicationOutcome outcome : ordered) {
            if (outcome == null) {
                continue;
            }
            if (kpiKeys == null) {
                kpiKeys = resolveKpiKeysFromSpecOrResult(spec, outcome.result());
                for (String k : kpiKeys) {
                    accum.put(k, new ArrayList<>());
                }
            }
            seedsUsed.add(outcome.seed());
            n++;
            recordKpiSamples(accum, kpiKeys, outcome.result());
        }
        return toMonteCarloResult(spec, kpiKeys, accum, seedsUsed, n, cancelled || n < total);
    }

    private MonteCarloResult runCiBatchParallel(
            ExperimentSpec spec,
            Map<String, Double> effective,
            long salt,
            AtomicBoolean cancel
    ) {
        Map<String, List<Double>> accum = new LinkedHashMap<>();
        Set<String> kpiKeys = null;
        List<Long> seedsUsed = new ArrayList<>();
        int n = 0;
        boolean stoppedEarly = false;
        boolean cancelled = false;
        int nextIndex = 0;
        int batchSize = Math.max(1, ExperimentParallelism.parallelism());
        ExecutorService pool = ExperimentParallelism.pool();

        while (nextIndex < spec.maxReplications()) {
            if (cancel.get()) {
                cancelled = true;
                stoppedEarly = true;
                break;
            }
            int remaining = spec.maxReplications() - nextIndex;
            int thisBatch = Math.min(batchSize, remaining);
            List<Future<ReplicationOutcome>> futures = new ArrayList<>(thisBatch);
            for (int b = 0; b < thisBatch; b++) {
                final int index = nextIndex + b;
                futures.add(pool.submit(() -> {
                    if (cancel.get()) {
                        return null;
                    }
                    long seed = ReplicationSeeds.seedForReplication(spec, index, salt);
                    SimResults result = runOneReplication(seed, effective, cancel);
                    if (cancel.get()) {
                        return null;
                    }
                    return new ReplicationOutcome(index, seed, result);
                }));
            }
            nextIndex += thisBatch;

            List<ReplicationOutcome> batch = new ArrayList<>();
            for (Future<ReplicationOutcome> future : futures) {
                try {
                    ReplicationOutcome outcome = future.get();
                    if (outcome == null) {
                        cancelled = true;
                        continue;
                    }
                    batch.add(outcome);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    cancel.set(true);
                    cancelled = true;
                    break;
                } catch (ExecutionException ee) {
                    cancel.set(true);
                    throw unwrapExecution(ee);
                }
            }
            batch.sort((a, b) -> Integer.compare(a.index(), b.index()));
            for (ReplicationOutcome outcome : batch) {
                if (kpiKeys == null) {
                    kpiKeys = resolveKpiKeysFromSpecOrResult(spec, outcome.result());
                    for (String k : kpiKeys) {
                        accum.put(k, new ArrayList<>());
                    }
                }
                seedsUsed.add(outcome.seed());
                n++;
                recordKpiSamples(accum, kpiKeys, outcome.result());
            }
            if (cancelled || cancel.get()) {
                cancelled = true;
                stoppedEarly = true;
                break;
            }
            if (n >= spec.minReplications()) {
                List<Double> primarySamples = accum.get(spec.primaryKpi());
                if (primarySamples != null && !primarySamples.isEmpty()) {
                    KpiEstimate primary = SampleStats.estimate(spec.primaryKpi(), primarySamples);
                    if (primary.halfWidth95() <= spec.ciHalfWidthTarget()) {
                        stoppedEarly = n < spec.maxReplications();
                        break;
                    }
                }
            }
        }
        return toMonteCarloResult(spec, kpiKeys, accum, seedsUsed, n, stoppedEarly || cancelled);
    }

    private static MonteCarloResult toMonteCarloResult(
            ExperimentSpec spec,
            Set<String> kpiKeys,
            Map<String, List<Double>> accum,
            List<Long> seedsUsed,
            int n,
            boolean stoppedEarly
    ) {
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
                stoppedEarly,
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
                .useParallel(spec.useParallel())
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
        if (primaryKpi == null || primaryKpi.isBlank()) {
            throw new IllegalArgumentException("primaryKpi is required for CRN compare");
        }
        Map<String, Double> a = mergeParams(spec.baseParams(), paramsA);
        Map<String, Double> b = mergeParams(spec.baseParams(), paramsB);
        int reps = spec.maxReplications();
        AtomicBoolean effectiveCancel = cancel != null ? cancel : new AtomicBoolean(false);
        long salt = 0L; // CRN ignores scenario salt for replication index alignment

        if (spec.useParallel()) {
            return comparePairedCrnParallel(spec, a, b, primaryKpi, reps, salt, effectiveCancel);
        }

        List<Double> samplesA = new ArrayList<>();
        List<Double> samplesB = new ArrayList<>();
        List<Double> diffs = new ArrayList<>();

        for (int i = 0; i < reps; i++) {
            if (effectiveCancel.get()) {
                break;
            }
            long seed = ReplicationSeeds.seedForReplication(spec, i, salt);
            double kpiA = runOneReplication(seed, a, effectiveCancel).kpi().getOrDefault(primaryKpi, Double.NaN);
            if (effectiveCancel.get()) {
                break;
            }
            double kpiB = runOneReplication(seed, b, effectiveCancel).kpi().getOrDefault(primaryKpi, Double.NaN);
            if (effectiveCancel.get()) {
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

    private CrnPairResult comparePairedCrnParallel(
            ExperimentSpec spec,
            Map<String, Double> a,
            Map<String, Double> b,
            String primaryKpi,
            int reps,
            long salt,
            AtomicBoolean cancel
    ) {
        ExecutorService pool = ExperimentParallelism.pool();
        List<Future<CrnPairOutcome>> futures = new ArrayList<>(reps);
        for (int i = 0; i < reps; i++) {
            final int index = i;
            futures.add(pool.submit(() -> {
                if (cancel.get()) {
                    return null;
                }
                long seed = ReplicationSeeds.seedForReplication(spec, index, salt);
                double kpiA = runOneReplication(seed, a, cancel).kpi().getOrDefault(primaryKpi, Double.NaN);
                if (cancel.get()) {
                    return null;
                }
                double kpiB = runOneReplication(seed, b, cancel).kpi().getOrDefault(primaryKpi, Double.NaN);
                if (cancel.get()) {
                    return null;
                }
                return new CrnPairOutcome(index, kpiA, kpiB);
            }));
        }
        List<CrnPairOutcome> ordered = new ArrayList<>(reps);
        for (int i = 0; i < reps; i++) {
            ordered.add(null);
        }
        for (Future<CrnPairOutcome> future : futures) {
            try {
                CrnPairOutcome outcome = future.get();
                if (outcome != null) {
                    ordered.set(outcome.index(), outcome);
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                cancel.set(true);
                break;
            } catch (ExecutionException ee) {
                cancel.set(true);
                throw unwrapExecution(ee);
            }
        }
        List<Double> samplesA = new ArrayList<>();
        List<Double> samplesB = new ArrayList<>();
        List<Double> diffs = new ArrayList<>();
        for (CrnPairOutcome outcome : ordered) {
            if (outcome == null) {
                continue;
            }
            samplesA.add(outcome.kpiA());
            samplesB.add(outcome.kpiB());
            if (!Double.isNaN(outcome.kpiA()) && !Double.isNaN(outcome.kpiB())) {
                diffs.add(outcome.kpiA() - outcome.kpiB());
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
        Map<String, Double> effective = new java.util.LinkedHashMap<>(boundParams);
        if (params != null) {
            effective.putAll(params);
        }
        return rep.run(seed, effective, new java.util.LinkedHashMap<>(initialState), cancel != null ? cancel : new AtomicBoolean(false));
    }

    private static Set<String> resolveKpiKeysFromSpecOrResult(ExperimentSpec spec, SimResults firstResult) {
        Set<String> keys;
        if (!spec.kpiNames().isEmpty()) {
            keys = new LinkedHashSet<>(spec.kpiNames());
        } else {
            keys = new LinkedHashSet<>(firstResult.kpi().keySet());
        }
        if (spec.primaryKpi() != null && !spec.primaryKpi().isBlank()) {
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

    private static RuntimeException unwrapExecution(ExecutionException ee) {
        Throwable cause = ee.getCause();
        if (cause instanceof RuntimeException re) {
            return re;
        }
        if (cause instanceof Error err) {
            throw err;
        }
        return new IllegalStateException(cause != null ? cause : ee);
    }

    private record ReplicationOutcome(int index, long seed, SimResults result) {
    }

    private record CrnPairOutcome(int index, double kpiA, double kpiB) {
    }
}
