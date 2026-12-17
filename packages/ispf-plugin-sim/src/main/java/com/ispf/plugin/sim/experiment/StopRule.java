package com.ispf.plugin.sim.experiment;

/** When to stop accumulating replications in Monte Carlo. */
public enum StopRule {
    /** Run exactly {@link ExperimentSpec#maxReplications()} replications. */
    FIXED,
    /**
     * After each replication, estimate 95% CI half-width for {@link ExperimentSpec#primaryKpi()};
     * stop when half-width ≤ {@link ExperimentSpec#ciHalfWidthTarget()} and
     * {@code n >= minReplications}, or when {@code n >= maxReplications}.
     */
    CI_HALFWIDTH
}