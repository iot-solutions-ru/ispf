package com.ispf.plugin.sim.twin.mes;

import java.util.List;

public record PlanFactCompareResult(
        String status,
        List<PlanFactKpiDelta> deltas,
        String message
) {

    public record PlanFactKpiDelta(
            String kpiId,
            double planned,
            double actual,
            double delta,
            boolean withinTolerance
    ) {
    }

    public static PlanFactCompareResult ok(List<PlanFactKpiDelta> deltas) {
        return new PlanFactCompareResult("OK", deltas, "");
    }

    public static PlanFactCompareResult mismatch(List<PlanFactKpiDelta> deltas) {
        return new PlanFactCompareResult("MISMATCH", deltas, "One or more KPIs outside tolerance");
    }
}
