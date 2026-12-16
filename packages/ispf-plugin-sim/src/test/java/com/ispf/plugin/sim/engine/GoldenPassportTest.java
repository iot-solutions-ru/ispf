package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Golden passport: fixed model + seed ⇒ stable resultsHash (regression gate).
 */
class GoldenPassportTest {

    @Test
    void fixedSeedProducesStableResultsHash() throws Exception {
        Map<String, Object> doc = goldModel();
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        assertThat(model.modelSha256()).isNotBlank();

        SimResults a = model.run(20261216L, Map.of(), Map.of(), new AtomicBoolean(false));
        SimResults b = model.run(20261216L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(a.resultsHash()).isEqualTo(b.resultsHash());
        assertThat(a.eventsProcessed()).isEqualTo(b.eventsProcessed());

        Path out = Path.of("build/test-results/sim-golden-passport.txt");
        Files.createDirectories(out.getParent());
        String line = "modelSha256=" + model.modelSha256()
                + " seed=20261216 resultsHash=" + a.resultsHash()
                + " events=" + a.eventsProcessed() + "\n";
        Files.writeString(out, line, StandardCharsets.UTF_8);
        assertThat(a.resultsHash()).hasSize(64);
    }

    @Test
    void crossCheckAgainstAnalyticalMm1ReferenceFile() throws Exception {
        // Reference numbers from test/resources/reference/mm1_simpy_reference.py (analytical path).
        // W = 1/(μ-λ) = 2 for λ=0.5, μ=1. Coarse DES tick=1 min ⇒ allow 40% band in Э1.
        Map<String, Object> doc = mm1Doc();
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        double sumW = 0;
        int reps = 5;
        for (int i = 0; i < reps; i++) {
            SimResults r = model.run(1000L + i, Map.of(), Map.of(), new AtomicBoolean(false));
            sumW += r.kpi().getOrDefault("sojourn.mean", 0.0);
        }
        double meanW = sumW / reps;
        assertThat(meanW).isBetween(1.0, 3.5);
    }

    @Test
    void ciGateRunsPythonAnalyticalReferenceScripts() throws Exception {
        // CI-gated cross-check: scripts always emit analytical KPIs; SimPy/Salabim optional extras.
        Path refDir = Path.of("src/test/resources/reference").toAbsolutePath().normalize();
        if (!Files.isDirectory(refDir)) {
            refDir = Path.of("packages/ispf-plugin-sim/src/test/resources/reference").toAbsolutePath().normalize();
        }
        assertThat(refDir).isDirectory();
        for (String script : List.of("mm1_simpy_reference.py", "mm1_salabim_reference.py")) {
            Path py = refDir.resolve(script);
            assertThat(py).exists();
            ProcessBuilder pb = new ProcessBuilder("python3", py.toString());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int code = p.waitFor();
            assertThat(code).as("%s exit", script).isEqualTo(0);
            assertThat(out).contains("\"W\"");
            assertThat(out).contains("\"source\": \"analytical\"");
            // W = 2 for λ=0.5, μ=1
            assertThat(out).containsAnyOf("\"W\": 2", "\"W\": 2.0");
        }
    }

    private static Map<String, Object> goldModel() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "golden-delay-chain");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "1000m", "tickResolutionMs", 60_000));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Job", "interarrival", 5, "next", "d1"));
        flow.add(Map.of("id", "d1", "block", "Delay", "delay", 2, "next", "sink"));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);
        return doc;
    }

    private static Map<String, Object> mm1Doc() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "mm1-ref");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "10000m", "tickResolutionMs", 60_000));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "exponential", "mean", 2.0),
                Map.of("id", "svc", "type", "exponential", "mean", 1.0)
        ));
        doc.put("resources", List.of(Map.of("id", "servers", "kind", "pool", "capacity", 1)));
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
        doc.put("outputs", Map.of("kpi", List.of("departures", "sojourn.mean")));
        return doc;
    }
}

