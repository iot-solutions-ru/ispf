package com.ispf.plugin.sim.experiment;

import java.util.List;

/** One-factor-at-a-time sensitivity row. */
public record VariationRow(
        String factor,
        double level,
        int replications,
        List<KpiEstimate> kpiEstimates
) {
}