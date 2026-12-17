package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class MmQueueTest {

    @Test
    void mm1LittleLawHolds() {
        // λ=0.5 /min, μ=1.0 /min → ρ=0.5, L=1, W=2
        // Little uses time-weighted inSystem.avg (measured L), not λW tautology.
        Map<String, Object> doc = mmModel(1, 0.5, 1.0, 20_000);
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        double sumL = 0;
        double sumW = 0;
        double sumLambda = 0;
        int reps = 8;
        for (int i = 0; i < reps; i++) {
            SimResults r = model.run(1000L + i, Map.of(), Map.of(), new AtomicBoolean(false));
            double departures = r.kpi().getOrDefault("departures", 0.0);
            double horizonMin = r.horizonTicks() / model.ticksPerMinute();
            double lambda = departures / Math.max(1e-9, horizonMin);
            double w = r.kpi().getOrDefault("sojourn.mean", 0.0);
            double L = r.kpi().getOrDefault("inSystem.avg", 0.0);
            sumL += L;
            sumW += w;
            sumLambda += lambda;
        }
        double L = sumL / reps;
        double W = sumW / reps;
        double lambda = sumLambda / reps;
        double little = Math.abs(L - lambda * W) / Math.max(1e-9, Math.max(L, lambda * W));
        assertThat(little).as("Little's law relative error (measured L)").isLessThan(0.05);
        assertThat(W).as("mean sojourn ~ 2").isCloseTo(2.0, within(0.5));
        assertThat(L).as("time-weighted L ~ 1").isCloseTo(1.0, within(0.35));
    }

    @Test
    void mmcProducesFiniteSojourn() {
        Map<String, Object> doc = mmModel(3, 2.0, 1.0, 15_000);
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults r = model.run(42L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("departures", 0.0)).isGreaterThan(100);
        assertThat(r.kpi().getOrDefault("sojourn.mean", 0.0)).isGreaterThan(0.1);
        Double util = r.kpi().get("util.servers");
        if (util == null) {
            Object fromEntity = r.entityStats().get("resource.servers.util");
            util = fromEntity instanceof Number n ? n.doubleValue() : 0.0;
        }
        assertThat(util).isBetween(0.05, 1.0);
        assertThat(r.kpi().getOrDefault("queueWait.mean", -1.0)).isGreaterThanOrEqualTo(0.0);
    }

    @Test
    void reproducibilitySamePassport() {
        // Same-host ×3 only — two-host bit-identical reproducibility remains unproven in one VM.
        Map<String, Object> doc = mmModel(1, 0.8, 1.0, 5_000);
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults a = model.run(7L, Map.of(), Map.of(), new AtomicBoolean(false));
        SimResults b = model.run(7L, Map.of(), Map.of(), new AtomicBoolean(false));
        SimResults c = model.run(7L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(a.resultsHash()).isEqualTo(b.resultsHash()).isEqualTo(c.resultsHash());
        assertThat(a.eventsProcessed()).isEqualTo(b.eventsProcessed()).isEqualTo(c.eventsProcessed());
    }

    @Test
    void mm1kProducesFiniteQueueAndDepartures() {
        Map<String, Object> doc = mmModel(1, 2.0, 1.0, 8_000);
        doc.put("id", "mm-1k-smoke");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> flow = (List<Map<String, Object>>) doc.get("flow");
        Map<String, Object> src = new LinkedHashMap<>(flow.getFirst());
        src.put("systemCapacity", 5);
        flow.set(0, src);
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults r = model.run(11L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("departures", 0.0)).isGreaterThan(50);
        assertThat(r.kpi().getOrDefault("lost", 0.0)).isGreaterThan(0);
        assertThat(r.kpi().getOrDefault("sojourn.mean", 0.0)).isGreaterThan(0.5);
    }

    @Test
    void pollaczekKhinchineSmokeForHighUtilization() {
        // M/M/1 with ρ≈0.9 → W ≈ 1/(μ-λ) = 10
        Map<String, Object> doc = mmModel(1, 0.9, 1.0, 30_000);
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        double sumW = 0;
        int reps = 4;
        for (int i = 0; i < reps; i++) {
            SimResults r = model.run(2000L + i, Map.of(), Map.of(), new AtomicBoolean(false));
            sumW += r.kpi().getOrDefault("sojourn.mean", 0.0);
        }
        double W = sumW / reps;
        assertThat(W).as("PK/M/M/1 sojourn at ρ=0.9 ~10").isBetween(4.0, 25.0);
    }

    private static Map<String, Object> mmModel(int servers, double arrivalRatePerMin, double serviceRatePerMin, long horizonMin) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "mm-" + servers);
        doc.put("version", "1.0.0");
        // Fine ticks for better exponential fidelity (ticksPerMinute=60).
        doc.put("time", Map.of("unit", "min", "horizon", horizonMin + "m", "tickResolutionMs", 1_000));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "exponential", "mean", 1.0 / arrivalRatePerMin),
                Map.of("id", "svc", "type", "exponential", "mean", 1.0 / serviceRatePerMin)
        ));
        doc.put("parameters", List.of(
                Map.of("name", "serversCount", "type", "int", "default", servers)
        ));
        doc.put("resources", List.of(Map.of("id", "servers", "kind", "pool", "capacity", "param.serversCount")));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of(
                "id", "src",
                "block", "Source",
                "agent", "Job",
                "interarrival", "dist.arr",
                "next", "svc"
        ));
        flow.add(Map.of(
                "id", "svc",
                "block", "Service",
                "seize", List.of("servers"),
                "delay", "dist.svc",
                "next", "sink"
        ));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);
        doc.put("outputs", Map.of("kpi", List.of("departures", "sojourn.mean", "inSystem.avg", "queueWait.mean")));
        return doc;
    }
}
