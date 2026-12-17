package com.ispf.plugin.sim.experiment;

import java.util.List;

/** Aggregate Monte Carlo output. */
public record MonteCarloResult(
        int replicationsRun,
        StopRule stopRule,
        SeedPolicy seedPolicy,
        boolean stoppedEarly,
        List<KpiEstimate> kpiEstimates,
        List<Long> replicationSeeds
) {
}