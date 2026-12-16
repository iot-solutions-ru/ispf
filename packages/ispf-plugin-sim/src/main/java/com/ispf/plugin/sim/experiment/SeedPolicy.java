package com.ispf.plugin.sim.experiment;

/** How replication seeds are derived across runs and parameter variants. */
public enum SeedPolicy {
    /** Each replication index gets a seed independent of scenario salt (default Monte Carlo). */
    INDEPENDENT,
    /**
     * Common random numbers: replication {@code i} uses the same derived seed for all parameter
     * sets sharing the same {@link ExperimentSpec#baseSeed()} (paired comparison / CRN).
     */
    CRN
}