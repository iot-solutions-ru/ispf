package com.ispf.plugin.sim.experiment;

import java.util.Map;

/**
 * Design notes for scaling experiments beyond one JVM thread (not fully implemented).
 *
 * <p><b>Current MVP:</b> {@link ExperimentRunner#runMonteCarlo} runs replications <em>sequentially</em> in one
 * JVM per {@code sim_experiment} job. There is no in-runner ForkJoin switch today.</p>
 *
 * <p><b>Planned (not implemented):</b> an optional {@code useForkJoin=true} path that would fan out across the
 * JVM {@link java.util.concurrent.ForkJoinPool#commonPool()} for coarse single-host parallelism (still not a
 * cluster scheduler).</p>
 *
 * <p><b>Intended platform path (E3+):</b> {@code platform_jobs} job type {@code sim_experiment} with payload
 * {@code { modelPath, experimentId, design: "monte_carlo"|"sensitivity", specJson }}. A coordinator splits
 * replication ranges into child {@code sim_run} jobs (or batched payloads), aggregates KPI samples in
 * {@code sim_experiments.plan_json}, and respects cancel via {@code platform_jobs.cancel_requested}. Worker
 * count is bounded by {@code ispf.cluster.job-max-concurrent} per replica; cross-node fan-out uses multiple
 * ISPF replicas consuming the same queue — not claimed as production-grade until back-pressure and result
 * merge idempotency are hardened.</p>
 */
public final class ParallelExperimentFanOut {

    public static final String JOB_TYPE_SIM_EXPERIMENT = "sim_experiment";
    public static final String DESIGN_MONTE_CARLO = "monte_carlo";
    public static final String DESIGN_SENSITIVITY = "sensitivity";

    private ParallelExperimentFanOut() {
    }

    public static Map<String, Object> designSketch(int replications, int workers) {
        int perWorker = (replications + workers - 1) / workers;
        return Map.of(
                "replications", replications,
                "workers", workers,
                "replicationsPerWorkerCeiling", perWorker,
                "note", "Sketch only — server queues a single sim_experiment job in E3 MVP"
        );
    }
}