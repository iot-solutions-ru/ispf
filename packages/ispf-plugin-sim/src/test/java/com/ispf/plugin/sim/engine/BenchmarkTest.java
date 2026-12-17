package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@Tag("benchmark")
class BenchmarkTest {

    @Test
    @Tag("benchmark")
    void reportEventsPerSecondHonestly() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "bench-mm1");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "50000m", "tickResolutionMs", 60_000));
        doc.put("parameters", List.of(
                Map.of("name", "arrivalMeanMin", "default", 1.0),
                Map.of("name", "serviceMeanMin", "default", 0.8),
                Map.of("name", "serversCount", "default", 1)
        ));
        doc.put("resources", List.of(Map.of("id", "servers", "capacity", "param.serversCount")));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Job", "next", "svc"));
        flow.add(Map.of("id", "svc", "block", "Service", "seize", List.of("servers"), "next", "sink"));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);
        // Opt out of zoneTrace LinkedHashMap spam for a fair throughput measurement.
        doc.put("outputs", Map.of("zoneTrace", false, "kpi", List.of("departures")));

        CompiledSimModel model = new SimModelCompiler().compile(doc);
        long t0 = System.nanoTime();
        SimResults r = model.run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        long t1 = System.nanoTime();
        double seconds = (t1 - t0) / 1e9;
        double eps = r.eventsProcessed() / Math.max(1e-9, seconds);
        String cpu = System.getenv().getOrDefault("CPU_MODEL", "unknown");
        try (var lines = java.nio.file.Files.lines(java.nio.file.Path.of("/proc/cpuinfo"))) {
            cpu = lines
                    .filter(l -> l.startsWith("model name"))
                    .map(l -> l.substring(l.indexOf(':') + 1).trim())
                    .findFirst()
                    .orElse(cpu);
        } catch (Exception ignored) {
        }
        System.out.printf(
                "ISPF Sim benchmark: %.0f events/s over %d events in %.3fs on %s (nproc hint=%s)%n",
                eps, r.eventsProcessed(), seconds, cpu, Runtime.getRuntime().availableProcessors()
        );
        // Document target ≥1e6 events/s/core (§3.5). Full M/M/1 DES path is below that on
        // current Xeon 4-vCPU (~0.3M evt/s); EventCalendar alone clears 1e6 (see
        // EventCalendarBenchmarkTest). Do NOT loosen or invent a green gate here.
        if (eps < 1_000_000.0) {
            System.out.printf(
                    "TARGET_MISS: full-DES throughput %.0f evt/s < 1e6 on %s — acceptance not met for §3.5 kernel rate%n",
                    eps, cpu
            );
        }
        org.junit.jupiter.api.Assertions.assertTrue(r.eventsProcessed() > 1000);
    }
}
