package com.ispf.plugin.sim.twin.mes;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PlanFactKpiComparatorTest {

    private final PlanFactKpiComparator comparator = new PlanFactKpiComparator.DefaultStub();

    @Test
    void syntheticForecastMatchesFactWithinTolerance() {
        List<PlanFactKpiRow> forecast = List.of(
                new PlanFactKpiRow("throughput", "m2", 1000.0),
                new PlanFactKpiRow("scrap_rate", "pct", 2.0)
        );
        List<PlanFactKpiRow> fact = List.of(
                new PlanFactKpiRow("throughput", "m2", 980.0),
                new PlanFactKpiRow("scrap_rate", "pct", 2.05)
        );
        PlanFactCompareResult result = comparator.compare(forecast, fact, PlanFactCompareSpec.defaults());
        assertThat(result.status()).isEqualTo("OK");
        assertThat(result.deltas()).hasSize(2);
        assertThat(result.deltas().get(0).delta()).isEqualTo(-20.0);
    }

    @Test
    void flagsMismatchWhenOutsideTolerance() {
        List<PlanFactKpiRow> forecast = List.of(new PlanFactKpiRow("oee_proxy", "ratio", 0.85));
        List<PlanFactKpiRow> fact = List.of(new PlanFactKpiRow("oee_proxy", "ratio", 0.60));
        PlanFactCompareResult result = comparator.compare(forecast, fact, new PlanFactCompareSpec(0.05, 0.01));
        assertThat(result.status()).isEqualTo("MISMATCH");
        assertThat(result.deltas().get(0).withinTolerance()).isFalse();
    }

    @Test
    void defaultsDoNotSilentlyAcceptOeeLikeFractionMismatch() {
        assertThat(PlanFactCompareSpec.defaults().absoluteTolerance()).isEqualTo(0.0);
        assertThat(PlanFactCompareSpec.defaults().relativeTolerance()).isEqualTo(0.05);

        List<PlanFactKpiRow> forecast = List.of(new PlanFactKpiRow("oee_proxy", "ratio", 0.85));
        List<PlanFactKpiRow> fact = List.of(new PlanFactKpiRow("oee_proxy", "ratio", 0.60));
        PlanFactCompareResult result = comparator.compare(forecast, fact, PlanFactCompareSpec.defaults());
        assertThat(result.status()).isEqualTo("MISMATCH");
        assertThat(result.deltas().get(0).withinTolerance()).isFalse();
        // With the old abs=1.0 default, |0.85-0.60|<=1 would have been OK.
        assertThat(PlanFactCompareSpec.defaults().withinTolerance(0.85, 0.60)).isFalse();
    }

    @Test
    void missingFactKpiIsMismatchWithNaNActual() {
        List<PlanFactKpiRow> forecast = List.of(
                new PlanFactKpiRow("throughput", "m2", 1000.0),
                new PlanFactKpiRow("oee_proxy", "ratio", 0.85)
        );
        List<PlanFactKpiRow> fact = List.of(new PlanFactKpiRow("throughput", "m2", 990.0));
        PlanFactCompareResult result = comparator.compare(forecast, fact, PlanFactCompareSpec.defaults());
        assertThat(result.status()).isEqualTo("MISMATCH");
        assertThat(result.deltas()).hasSize(2);
        PlanFactCompareResult.PlanFactKpiDelta missing = result.deltas().get(1);
        assertThat(missing.kpiId()).isEqualTo("oee_proxy");
        assertThat(missing.actual()).isNaN();
        assertThat(missing.delta()).isNaN();
        assertThat(missing.withinTolerance()).isFalse();
    }
}
