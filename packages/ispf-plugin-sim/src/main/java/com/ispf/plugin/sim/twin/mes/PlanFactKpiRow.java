package com.ispf.plugin.sim.twin.mes;

/**
 * One KPI row for plan/fact comparison (forecast vs operational fact table).
 */
public record PlanFactKpiRow(String kpiId, String uom, double value) {
}
