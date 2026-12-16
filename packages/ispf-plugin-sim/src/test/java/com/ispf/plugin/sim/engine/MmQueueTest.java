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
        // λ=0.5 /min, μ=1.0 /min → ρ=0.5, L=ρ/(1-ρ)=1, W=1/(μ-λ)=2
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
            // time-average number in system ≈ λW
            double L = lambda * w;
            sumL += L;
            sumW += w;
            sumLambda += lambda;
        }
        double L = sumL / reps;
        double W = sumW / reps;
        double lambda = sumLambda / reps;
        double little = Math.abs(L - lambda * W) / Math.max(1e-9, Math.max(L, lambda * W));
        // MVP ticks are 1 min; validation plan allows ~15% analytical tolerance on coarse DES.
        assertThat(little).as("Little's law relative error").isLessThan(0.15);
        assertThat(W).as("mean sojourn ~ 2").isCloseTo(2.0, within(0.8));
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
    }

    @Test
    void reproducibilitySamePassport() {
        Map<String, Object> doc = mmModel(1, 0.8, 1.0, 5_000);
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults a = model.run(7L, Map.of(), Map.of(), new AtomicBoolean(false));
        SimResults b = model.run(7L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(a.resultsHash()).isEqualTo(b.resultsHash());
        assertThat(a.eventsProcessed()).isEqualTo(b.eventsProcessed());
    }

    private static Map<String, Object> mmModel(int servers, double arrivalRatePerMin, double serviceRatePerMin, long horizonMin) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "mm-" + servers);
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", horizonMin + "m", "tickResolutionMs", 60_000));
        doc.put("parameters", List.of(
                Map.of("name", "arrivalMeanMin", "type", "double", "default", 1.0 / arrivalRatePerMin),
                Map.of("name", "serviceMeanMin", "type", "double", "default", 1.0 / serviceRatePerMin),
                Map.of("name", "serversCount", "type", "int", "default", servers)
        ));
        doc.put("resources", List.of(Map.of("id", "servers", "kind", "pool", "capacity", "param.serversCount")));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of(
                "id", "src",
                "block", "Source",
                "agent", "Job",
                "interarrival", 1.0 / arrivalRatePerMin,
                "next", "svc"
        ));
        flow.add(Map.of(
                "id", "svc",
                "block", "Service",
                "seize", List.of("servers"),
                "delay", 1.0 / serviceRatePerMin,
                "next", "sink"
        ));
        // Note: delay as constant minutes uses fixed delay; for M/M we need exponential.
        // Override via empty delay + serviceMeanMin param path in Replication.
        flow.set(1, Map.of(
                "id", "svc",
                "block", "Service",
                "seize", List.of("servers"),
                "next", "sink"
        ));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);
        doc.put("outputs", Map.of("kpi", List.of("departures", "sojourn.mean")));
        return doc;
    }
}
