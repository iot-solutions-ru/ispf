package com.ispf.plugin.sim.twin.mes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stub contract for comparing simulation forecast KPIs against MES/ERP fact tables.
 * Customer-specific ERP adapters are out of scope for the core library.
 */
public interface PlanFactKpiComparator {

    PlanFactCompareResult compare(
            List<PlanFactKpiRow> forecastKpis,
            List<PlanFactKpiRow> factKpis,
            PlanFactCompareSpec spec
    );

    /**
     * Reference stub: keyed join on {@code kpiId}, numeric tolerance only.
     * <p>
     * Stub limits (documented, not fixed in this foundation): {@code uom} is not compared;
     * duplicate fact {@code kpiId}s last-wins; fact-only KPIs (present in fact, absent from
     * forecast) are omitted from the report.
     */
    final class DefaultStub implements PlanFactKpiComparator {

        @Override
        public PlanFactCompareResult compare(
                List<PlanFactKpiRow> forecastKpis,
                List<PlanFactKpiRow> factKpis,
                PlanFactCompareSpec spec
        ) {
            PlanFactCompareSpec effective = spec != null ? spec : PlanFactCompareSpec.defaults();
            Map<String, Double> factById = new LinkedHashMap<>();
            for (PlanFactKpiRow row : factKpis) {
                factById.put(row.kpiId(), row.value());
            }
            List<PlanFactCompareResult.PlanFactKpiDelta> deltas = new ArrayList<>();
            boolean allOk = true;
            for (PlanFactKpiRow forecast : forecastKpis) {
                Double actual = factById.get(forecast.kpiId());
                if (actual == null) {
                    allOk = false;
                    deltas.add(new PlanFactCompareResult.PlanFactKpiDelta(
                            forecast.kpiId(), forecast.value(), Double.NaN, Double.NaN, false));
                    continue;
                }
                boolean ok = effective.withinTolerance(forecast.value(), actual);
                allOk &= ok;
                deltas.add(new PlanFactCompareResult.PlanFactKpiDelta(
                        forecast.kpiId(),
                        forecast.value(),
                        actual,
                        actual - forecast.value(),
                        ok
                ));
            }
            return allOk ? PlanFactCompareResult.ok(deltas) : PlanFactCompareResult.mismatch(deltas);
        }
    }
}
