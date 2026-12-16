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
