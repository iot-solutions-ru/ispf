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
    void crossCheckDesAgainstPythonAnalyticalMm1() throws Exception {
        // §5 cross-check: DES vs analytical W; Little uses measured time-weighted L (not λW tautology).
        // Full 100-seed suite lives in AnalyticalQueueingSuiteTest.
        double analyticalW = readAnalyticalWFromPython("mm1_simpy_reference.py");
        assertThat(analyticalW).isEqualTo(2.0);
        double analyticalL = 1.0; // λ=0.5, μ=1 → L=ρ/(1-ρ)=1

        Map<String, Object> doc = mm1Doc();
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        double sumW = 0;
        double sumL = 0;
        double sumArrivals = 0;
        double sumDepartures = 0;
        int reps = 12;
        for (int i = 0; i < reps; i++) {
            SimResults r = model.run(1000L + i, Map.of(), Map.of(), new AtomicBoolean(false));
            sumW += r.kpi().getOrDefault("sojourn.mean", 0.0);
            sumL += r.kpi().getOrDefault("inSystem.avg", 0.0);
            sumArrivals += r.kpi().getOrDefault("arrivals", 0.0);
            sumDepartures += r.kpi().getOrDefault("departures", 0.0);
            double horizonMin = r.horizonTicks() / model.ticksPerMinute();
            double lambdaHat = r.kpi().getOrDefault("departures", 0.0) / Math.max(1e-9, horizonMin);
            double L = r.kpi().getOrDefault("inSystem.avg", 0.0);
            double W = r.kpi().getOrDefault("sojourn.mean", 0.0);
            double little = Math.abs(L - lambdaHat * W) / Math.max(1e-9, Math.max(L, lambdaHat * W));
            assertThat(little).as("seed %d Little measured L", i).isLessThan(0.05);
        }
        double meanW = sumW / reps;
        double meanL = sumL / reps;
        assertThat(Math.abs(meanW - analyticalW) / analyticalW)
                .as("DES meanW=%.3f vs analytical %.3f", meanW, analyticalW)
                .isLessThanOrEqualTo(0.15);
        assertThat(Math.abs(meanL - analyticalL) / analyticalL)
                .as("DES meanL=%.3f vs analytical %.3f (time-weighted)", meanL, analyticalL)
                .isLessThanOrEqualTo(0.20);
        assertThat(sumArrivals).isGreaterThan(0);
        assertThat(sumDepartures).isGreaterThan(0);
    }

    @Test
    void ciGateRunsPythonAnalyticalReferenceScripts() throws Exception {
        // Scripts always emit analytical KPIs; optional --simpy/--salabim DES is not required in CI.
        double wSimpy = readAnalyticalWFromPython("mm1_simpy_reference.py");
        double wSalabim = readAnalyticalWFromPython("mm1_salabim_reference.py");
        assertThat(wSimpy).isEqualTo(2.0);
        assertThat(wSalabim).isEqualTo(2.0);
    }

    private static double readAnalyticalWFromPython(String script) throws Exception {
        Path refDir = Path.of("src/test/resources/reference").toAbsolutePath().normalize();
        if (!Files.isDirectory(refDir)) {
            refDir = Path.of("packages/ispf-plugin-sim/src/test/resources/reference").toAbsolutePath().normalize();
        }
        Path py = refDir.resolve(script);
        assertThat(py).exists();
        ProcessBuilder pb = new ProcessBuilder("python3", py.toString());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        assertThat(code).as("%s exit", script).isEqualTo(0);
        assertThat(out).contains("\"source\": \"analytical\"");
        // Minimal JSON parse for "W": <number>
        int idx = out.indexOf("\"W\"");
        assertThat(idx).isGreaterThanOrEqualTo(0);
        int colon = out.indexOf(':', idx);
        int end = colon + 1;
        while (end < out.length() && (Character.isWhitespace(out.charAt(end)) || out.charAt(end) == ':')) {
            end++;
        }
        int stop = end;
        while (stop < out.length() && (Character.isDigit(out.charAt(stop)) || out.charAt(stop) == '.' || out.charAt(stop) == '-')) {
            stop++;
        }
        return Double.parseDouble(out.substring(end, stop));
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
        doc.put("time", Map.of("unit", "min", "horizon", "20000m", "tickResolutionMs", 1_000));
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
        doc.put("outputs", Map.of("kpi", List.of("departures", "sojourn.mean", "inSystem.avg", "queueWait.mean")));
        return doc;
    }
}

