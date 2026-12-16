package com.ispf.plugin.sim.experiment;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OptimizerApiTest {

    @Test
    void gridFindsLowerSojournWithMoreServers() {
        CompiledSimModel model = compileMm(1, 0.5, 1.0, 6_000);
        OptimizerApi.OptimizationRequest request = OptimizerApi.OptimizationRequest.fromMap(Map.of(
                "method", "GRID",
                "sense", "MINIMIZE",
                "primaryKpi", "sojourn.mean",
                "replicationsPerCandidate", 4,
                "baseSeed", 11L,
                "factors", List.of(Map.of(
                        "parameterName", "serversCount",
                        "levels", List.of(1.0, 2.0, 3.0)
                ))
        ));
        OptimizerApi.OptimizationResult result = OptimizerApi.optimize(model, request, new AtomicBoolean(false));
        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.evaluations()).isEqualTo(3);
        assertThat(result.bestParams().get("serversCount")).isGreaterThanOrEqualTo(2.0);
        double best = result.bestObjective();
        double worstAmongTop = result.topCandidates().stream()
                .mapToDouble(c -> ((Number) c.get("objective")).doubleValue())
                .max()
                .orElse(best);
        assertThat(best).isLessThanOrEqualTo(worstAmongTop);
    }

    @Test
    void geneticRunsAndReturnsBestParams() {
        CompiledSimModel model = compileMm(1, 0.5, 1.0, 4_000);
        OptimizerApi.OptimizationRequest request = OptimizerApi.OptimizationRequest.fromMap(Map.of(
                "method", "GA",
                "sense", "MINIMIZE",
                "primaryKpi", "sojourn.mean",
                "replicationsPerCandidate", 2,
                "baseSeed", 7L,
                "populationSize", 6,
                "generations", 3,
                "continuousBounds", List.of(Map.of(
                        "parameterName", "serversCount",
                        "min", 1.0,
                        "max", 4.0
                ))
        ));
        OptimizerApi.OptimizationResult result = OptimizerApi.optimize(model, request, new AtomicBoolean(false));
        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.method()).isEqualTo("GA");
        assertThat(result.evaluations()).isGreaterThan(0);
        assertThat(result.bestParams()).containsKey("serversCount");
        assertThat(result.note()).containsIgnoringCase("genetic");
    }

    @Test
    void basicCmaEsRuns() {
        CompiledSimModel model = compileMm(1, 0.5, 1.0, 4_000);
        OptimizerApi.OptimizationRequest request = OptimizerApi.OptimizationRequest.fromMap(Map.of(
                "method", "CMA_ES",
                "sense", "MINIMIZE",
                "primaryKpi", "sojourn.mean",
                "replicationsPerCandidate", 2,
                "baseSeed", 3L,
                "populationSize", 6,
                "generations", 2,
                "continuousBounds", List.of(Map.of(
                        "parameterName", "serversCount",
                        "min", 1.0,
                        "max", 3.0
                ))
        ));
        OptimizerApi.OptimizationResult result = OptimizerApi.optimize(model, request, new AtomicBoolean(false));
        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.method()).isEqualTo("CMA_ES");
        assertThat(result.note()).containsIgnoringCase("diagonal");
    }

    @Test
    void fromMapRejectsMissingContinuousBoundMax() {
        Map<String, Object> bound = new LinkedHashMap<>();
        bound.put("parameterName", "serversCount");
        bound.put("min", 1.0);
        assertThatThrownBy(() -> OptimizerApi.OptimizationRequest.fromMap(Map.of(
                "method", "GA",
                "continuousBounds", List.of(bound)
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("min and max");
    }

    @Test
    void cartesianRejectsOversizeGridBeforeAllocating() {
        List<Double> levels = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            levels.add((double) i);
        }
        // 100×100 = 10_000 > MAX_GRID_CELLS — must fail before allocating the product.
        CompiledSimModel model = compileMm(1, 0.5, 1.0, 2_000);
        OptimizerApi.OptimizationRequest request = OptimizerApi.OptimizationRequest.fromMap(Map.of(
                "method", "GRID",
                "primaryKpi", "sojourn.mean",
                "replicationsPerCandidate", 1,
                "factors", List.of(
                        Map.of("parameterName", "serversCount", "levels", levels),
                        Map.of("parameterName", "unused", "levels", levels)
                )
        ));
        assertThatThrownBy(() -> OptimizerApi.optimize(model, request, new AtomicBoolean(false)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("GRID cell count");
    }

    @Test
    void populationSizeIsCapped() {
        OptimizerApi.OptimizationRequest request = OptimizerApi.OptimizationRequest.fromMap(Map.of(
                "method", "GA",
                "populationSize", 50_000,
                "continuousBounds", List.of(Map.of(
                        "parameterName", "serversCount",
                        "min", 1.0,
                        "max", 3.0
                ))
        ));
        assertThat(request.populationSize()).isEqualTo(OptimizerApi.MAX_POPULATION_SIZE);
    }

    @Test
    void primaryKpiIsIncludedInKpiNames() {
        OptimizerApi.OptimizationRequest request = OptimizerApi.OptimizationRequest.fromMap(Map.of(
                "method", "GRID",
                "primaryKpi", "sojourn.mean",
                "kpiNames", List.of("departures"),
                "factors", List.of(Map.of("parameterName", "serversCount", "levels", List.of(1.0, 2.0)))
        ));
        assertThat(request.experimentSpec().kpiNames()).contains("departures", "sojourn.mean");
    }

    @Test
    void omittedKpiNamesStayEmptyMeaningAllKpis() {
        OptimizerApi.OptimizationRequest request = OptimizerApi.OptimizationRequest.fromMap(Map.of(
                "method", "GRID",
                "primaryKpi", "sojourn.mean",
                "factors", List.of(Map.of("parameterName", "serversCount", "levels", List.of(1.0, 2.0)))
        ));
        assertThat(request.experimentSpec().kpiNames()).isEmpty();
    }

    @Test
    void gridEvalCapMarksTruncatedNotCompleted() {
        OptimizerApi.setEvaluationCapOverrideForTests(2);
        try {
            CompiledSimModel model = compileMm(1, 0.5, 1.0, 2_000);
            OptimizerApi.OptimizationRequest request = OptimizerApi.OptimizationRequest.fromMap(Map.of(
                    "method", "GRID",
                    "sense", "MINIMIZE",
                    "primaryKpi", "sojourn.mean",
                    "replicationsPerCandidate", 1,
                    "baseSeed", 99L,
                    "factors", List.of(Map.of(
                            "parameterName", "serversCount",
                            "levels", List.of(1.0, 2.0, 3.0, 4.0)
                    ))
            ));
            OptimizerApi.OptimizationResult result = OptimizerApi.optimize(model, request, new AtomicBoolean(false));
            assertThat(result.status()).isEqualTo("TRUNCATED");
            assertThat(result.truncated()).isTrue();
            assertThat(result.evaluations()).isEqualTo(2);
            assertThat(result.note()).contains("evaluation cap (2)");
        } finally {
            OptimizerApi.setEvaluationCapOverrideForTests(0);
        }
    }

    @Test
    void geneticExactEvalCapWithoutSkippingGenerationIsCompleted() {
        OptimizerApi.setEvaluationCapOverrideForTests(4);
        try {
            CompiledSimModel model = compileMm(1, 0.5, 1.0, 2_000);
            // pop=4 × gens=1 = 4 evaluations — finishes exactly on the cap with no skipped generation.
            OptimizerApi.OptimizationRequest request = OptimizerApi.OptimizationRequest.fromMap(Map.of(
                    "method", "GA",
                    "sense", "MINIMIZE",
                    "primaryKpi", "sojourn.mean",
                    "replicationsPerCandidate", 1,
                    "baseSeed", 5L,
                    "populationSize", 4,
                    "generations", 1,
                    "continuousBounds", List.of(Map.of(
                            "parameterName", "serversCount",
                            "min", 1.0,
                            "max", 3.0
                    ))
            ));
            OptimizerApi.OptimizationResult result = OptimizerApi.optimize(model, request, new AtomicBoolean(false));
            assertThat(result.evaluations()).isEqualTo(4);
            assertThat(result.status()).isEqualTo("COMPLETED");
            assertThat(result.truncated()).isFalse();
        } finally {
            OptimizerApi.setEvaluationCapOverrideForTests(0);
        }
    }

    @Test
    void validateGridCellCountRejectsOversizeProduct() {
        List<Double> levels = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            levels.add((double) i);
        }
        assertThatThrownBy(() -> OptimizerApi.validateGridCellCount(List.of(
                new ExperimentFactor("a", levels),
                new ExperimentFactor("b", levels)
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("GRID cell count");
    }

    private static CompiledSimModel compileMm(int servers, double arrival, double service, long horizonMin) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "opt-mm");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", horizonMin + "m", "tickResolutionMs", 1_000));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "exponential", "mean", 1.0 / arrival),
                Map.of("id", "svc", "type", "exponential", "mean", 1.0 / service)
        ));
        doc.put("parameters", List.of(Map.of("name", "serversCount", "type", "int", "default", servers)));
        doc.put("resources", List.of(Map.of("id", "servers", "kind", "pool", "capacity", "param.serversCount")));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Job", "interarrival", "dist.arr", "next", "svc"));
        flow.add(Map.of(
                "id", "svc",
                "block", "Service",
                "seize", List.of("servers"),
                "delay", "dist.svc",
                "next", "sink"
        ));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);
        doc.put("outputs", Map.of("kpi", List.of("departures", "sojourn.mean")));
        return new SimModelCompiler().compile(doc);
    }
}
