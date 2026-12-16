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
 * Golden passport: fixed model + seed ⇒ pinned {@code resultsHash} (regression gate).
 * <p>
 * Three same-JVM runs must match the committed fixture. Two-host bit-identical
 * reproducibility is <strong>not</strong> claimed from one runner: CI writes
 * {@code build/test-results/sim-golden-passport.txt} so a second host/OS can
 * compare against {@code reference/golden-delay-chain.fixture.txt}.
 */
class GoldenPassportTest {

    private static final long SEED = 20261216L;
    private static final int RUNS = 3;

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.LOCALE)
    void resultHashDoesNotDependOnDecimalSeparator() {
        var result = new SimResults(1, 10, 5, Map.of("throughput", 1.25), Map.of(), Map.of(), List.of(), "demo");
        var category = java.util.Locale.Category.FORMAT;
        var original = java.util.Locale.getDefault(category);
        try {
            java.util.Locale.setDefault(category, java.util.Locale.US);
            var expected = result.resultsHash();
            java.util.Locale.setDefault(category, java.util.Locale.forLanguageTag("ru-RU"));
            assertThat(result.resultsHash()).isEqualTo(expected);
        } finally {
            java.util.Locale.setDefault(category, original);
        }
    }

    @Test
    void fixedSeedProducesStableResultsHash() throws Exception {
        Map<String, Object> doc = goldModel();
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        Fixture pin = readFixture();
        assertThat(model.modelSha256())
                .as("modelSha256 must match committed golden fixture")
                .isEqualTo(pin.modelSha256);

        List<String> hashes = new ArrayList<>();
        long events = -1;
        for (int i = 0; i < RUNS; i++) {
            SimResults r = model.run(SEED, Map.of(), Map.of(), new AtomicBoolean(false));
            hashes.add(r.resultsHash());
            if (events < 0) {
                events = r.eventsProcessed();
            } else {
                assertThat(r.eventsProcessed()).isEqualTo(events);
            }
        }
        assertThat(hashes).as("three same-JVM runs must agree").containsOnly(hashes.getFirst());
        assertThat(hashes.getFirst())
                .as("resultsHash must match committed golden fixture (semantic drift fails here)")
                .isEqualTo(pin.resultsHash);
        assertThat(events).isEqualTo(pin.events);
        assertThat(hashes.getFirst()).hasSize(64);

        Path out = Path.of("build/test-results/sim-golden-passport.txt");
        Files.createDirectories(out.getParent());
        String line = "modelSha256=" + model.modelSha256()
                + " seed=" + SEED
                + " resultsHash=" + hashes.getFirst()
                + " events=" + events
                + " runs=" + RUNS
                + " host=" + System.getProperty("os.name") + "/" + System.getProperty("os.arch")
                + " java=" + System.getProperty("java.version")
                + "\n"
                + "# Two-host: compare resultsHash to reference/golden-delay-chain.fixture.txt "
                + "on a second OS/runner. pr-fast is a single host — not a two-host claim.\n";
        Files.writeString(out, line, StandardCharsets.UTF_8);
        System.out.print(line);
    }

    @Test
    void crossCheckDesAgainstPythonAnalyticalMm1() throws Exception {
        double analyticalW = readAnalyticalWFromPython("mm1_simpy_reference.py");
        assertThat(analyticalW).isEqualTo(2.0);
        double analyticalL = 1.0;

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
        double wSimpy = readAnalyticalWFromPython("mm1_simpy_reference.py");
        double wSalabim = readAnalyticalWFromPython("mm1_salabim_reference.py");
        assertThat(wSimpy).isEqualTo(2.0);
        assertThat(wSalabim).isEqualTo(2.0);
    }

    private static Fixture readFixture() throws Exception {
        Path path = Path.of("src/test/resources/reference/golden-delay-chain.fixture.txt")
                .toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) {
            path = Path.of("packages/ispf-plugin-sim/src/test/resources/reference/golden-delay-chain.fixture.txt")
                    .toAbsolutePath().normalize();
        }
        assertThat(path).exists();
        String modelSha = null;
        String resultsHash = null;
        long events = -1;
        for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            if (t.startsWith("modelSha256=")) {
                modelSha = t.substring("modelSha256=".length()).trim();
            } else if (t.startsWith("resultsHash=")) {
                resultsHash = t.substring("resultsHash=".length()).trim();
            } else if (t.startsWith("events=")) {
                events = Long.parseLong(t.substring("events=".length()).trim());
            }
        }
        assertThat(modelSha).isNotBlank();
        assertThat(resultsHash).isNotBlank();
        assertThat(events).isGreaterThan(0);
        return new Fixture(modelSha, resultsHash, events);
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

    private record Fixture(String modelSha256, String resultsHash, long events) {
    }
}
