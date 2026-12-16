package com.ispf.plugin.sim.twin.mes;

/**
 * Tolerance for MES plan/fact KPI comparison stub.
 */
public record PlanFactCompareSpec(double relativeTolerance, double absoluteTolerance) {

    public static PlanFactCompareSpec defaults() {
        return new PlanFactCompareSpec(0.05, 1.0);
    }

    public boolean withinTolerance(double planned, double actual) {
        double delta = Math.abs(actual - planned);
        if (delta <= absoluteTolerance) {
            return true;
        }
        double denom = Math.max(Math.abs(planned), 1e-9);
        return delta / denom <= relativeTolerance;
    }
}