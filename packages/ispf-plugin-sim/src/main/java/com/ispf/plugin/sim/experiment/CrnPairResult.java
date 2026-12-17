package com.ispf.plugin.sim.experiment;

import java.util.List;

/** Paired CRN comparison of two parameter sets. */
public record CrnPairResult(
        int replications,
        String primaryKpi,
        KpiEstimate scenarioA,
        KpiEstimate scenarioB,
        KpiEstimate pairedDifference,
        List<Double> perReplicationDifference
) {
}