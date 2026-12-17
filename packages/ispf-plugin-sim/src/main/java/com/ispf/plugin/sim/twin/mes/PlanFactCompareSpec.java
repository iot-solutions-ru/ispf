package com.ispf.plugin.sim.twin.mes;

/**
 * Tolerance for MES plan/fact KPI comparison stub.
 * <p>
 * Absolute tolerance defaults to {@code 0} so ratio/fraction KPIs (OEE, utilization)
 * are judged by relative error only. Callers that compare large absolute counts may
 * pass a positive absolute tolerance or a per-KPI spec.
 */
public record PlanFactCompareSpec(double relativeTolerance, double absoluteTolerance) {

    /**
     * 5% relative, 0 absolute — safe for OEE-like fractions (abs=1.0 would silently accept any ratio delta).
     */
    public static PlanFactCompareSpec defaults() {
        return new PlanFactCompareSpec(0.05, 0.0);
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
