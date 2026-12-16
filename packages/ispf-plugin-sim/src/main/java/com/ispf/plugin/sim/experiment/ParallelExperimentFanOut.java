package com.ispf.plugin.sim.experiment;

import java.util.Map;

/**
 * Scaling notes for experiment replications.
 *
 * <p><b>In-JVM (shipped):</b> set {@link ExperimentSpec#useParallel()} {@code true}.
 * {@link ExperimentRunner} fans out replications on {@link ExperimentParallelism#pool()} with
 * cooperative cancel. This is single-host parallelism only — <b>not</b> a claim of 32-core lab
 * SSP efficiency.</p>
 *
 * <p><b>Platform path (not production-hardened):</b> {@code platform_jobs} job type
 * {@code sim_experiment} with payload
 * {@code { modelPath, experimentId, design: "monte_carlo"|"sensitivity"|"crn_compare"|"optimizer", ... }}.
 * Optional multi-replica child-job split / merge idempotency remains out of scope for this slice.</p>
 */
public final class ParallelExperimentFanOut {

    public static final String JOB_TYPE_SIM_EXPERIMENT = "sim_experiment";
    public static final String DESIGN_MONTE_CARLO = "monte_carlo";
    public static final String DESIGN_SENSITIVITY = "sensitivity";
    public static final String DESIGN_CRN_COMPARE = "crn_compare";
    public static final String DESIGN_OPTIMIZER = "optimizer";

    private ParallelExperimentFanOut() {
    }

    public static Map<String, Object> designSketch(int replications, int workers) {
        int pool = ExperimentParallelism.parallelism();
        int perWorker = (replications + Math.max(1, workers) - 1) / Math.max(1, workers);
        return Map.of(
                "replications", replications,
                "workers", workers,
                "experimentPoolParallelism", pool,
                "replicationsPerWorkerCeiling", perWorker,
                "note", "In-JVM useParallel uses ExperimentParallelism pool; cross-node fan-out is not claimed"
        );
    }
}
