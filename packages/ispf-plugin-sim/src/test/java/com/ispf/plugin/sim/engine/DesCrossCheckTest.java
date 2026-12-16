package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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
 * SimPy / Salabim DES cross-check. Analytical smoke always runs.
 * Real DES is optional — packages are NOT installed in pr-fast CI; missing
 * imports abort with Assumptions (not a green DES pass).
 * <p>
 * Same-host ×3 seed reproducibility is covered elsewhere; two-host
 * bit-identical reproducibility remains unproven.
 */
class DesCrossCheckTest {

    private static final double LAM = 0.5;
    private static final double MU = 1.0;
    private static final long HORIZON = 20_000L;
    private static final long SEED0 = 1000L;
    private static final int SEEDS = 4;

    @Test
    void analyticalSmokeScriptsEmitMm1W() throws Exception {
        JsonNode simpy = runPython("mm1_simpy_reference.py");
        JsonNode salabim = runPython("mm1_salabim_reference.py");
        assertThat(simpy.path("source").asText()).isEqualTo("analytical");
        assertThat(salabim.path("source").asText()).isEqualTo("analytical");
        assertThat(simpy.path("W").asDouble()).isEqualTo(2.0);
        assertThat(salabim.path("W").asDouble()).isEqualTo(2.0);
    }

    @Test
    void simpyDesCrossCheckWhenAvailable() throws Exception {
        DesResult ref = tryDes("mm1_simpy_reference.py", "simpy");
        Assumptions.assumeTrue(ref.available,
                "SimPy is NOT installed in pr-fast CI — DES cross-check aborted (not a pass)");
        assertDesCloseToIspf(ref, "simpy");
    }

    @Test
    void salabimDesCrossCheckWhenAvailable() throws Exception {
        DesResult ref = tryDes("mm1_salabim_reference.py", "salabim");
        Assumptions.assumeTrue(ref.available,
                "Salabim is NOT installed in pr-fast CI — DES cross-check aborted (not a pass)");
        assertDesCloseToIspf(ref, "salabim");
    }

    private void assertDesCloseToIspf(DesResult ref, String label) throws Exception {
        CompiledSimModel model = new SimModelCompiler().compile(mm1Doc());
        List<Double> ispfW = new ArrayList<>();
        List<Double> refW = new ArrayList<>();
        for (int i = 0; i < SEEDS; i++) {
            long seed = SEED0 + i;
            SimResults r = model.run(seed, Map.of(), Map.of(), new AtomicBoolean(false));
            ispfW.add(r.kpi().getOrDefault("sojourn.mean", 0.0));
            JsonNode one = runPythonDes(ref.script, seed);
            refW.add(one.path("W").asDouble());
        }
        double meanIspf = mean(ispfW);
        double meanRef = mean(refW);
        double rel = Math.abs(meanIspf - meanRef) / Math.max(1e-9, meanRef);
        System.out.printf("DES cross-check %s: ISPF W=%.4f %s W=%.4f rel=%.3f seeds=%d%n",
                label, meanIspf, label, meanRef, rel, SEEDS);
        assertThat(rel)
                .as("%s |W_ispf-W_ref|/W_ref (ISPF=%.4f ref=%.4f); Welch p>0.05 expected with ≥8 seeds locally",
                        label, meanIspf, meanRef)
                .isLessThan(0.2);
        // Overlapping bands: each engine's min..max should overlap the other.
        double iMin = ispfW.stream().mapToDouble(d -> d).min().orElse(0);
        double iMax = ispfW.stream().mapToDouble(d -> d).max().orElse(0);
        double rMin = refW.stream().mapToDouble(d -> d).min().orElse(0);
        double rMax = refW.stream().mapToDouble(d -> d).max().orElse(0);
        assertThat(iMax >= rMin && rMax >= iMin)
                .as("%s seed W bands overlap ISPF[%.3f,%.3f] vs ref[%.3f,%.3f]", label, iMin, iMax, rMin, rMax)
                .isTrue();
    }

    private record DesResult(boolean available, String script, String message) {
    }

    private static DesResult tryDes(String script, String expectedSource) throws Exception {
        Path py = resolveScript(script);
        ProcessBuilder pb = new ProcessBuilder(
                "python3", py.toString(),
                "--des",
                "--lambda", String.valueOf(LAM),
                "--mu", String.valueOf(MU),
                "--horizon", String.valueOf(HORIZON),
                "--seed", String.valueOf(SEED0)
        );
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        if (code != 0 || out.toLowerCase().contains("not installed")) {
            return new DesResult(false, script, out.trim());
        }
        JsonNode node = new ObjectMapper().readTree(out);
        String source = node.path("source").asText();
        if (!expectedSource.equals(source) && !source.contains(expectedSource)) {
            return new DesResult(false, script, "unexpected source=" + source + " out=" + out);
        }
        return new DesResult(true, script, "ok");
    }

    private static JsonNode runPython(String script) throws Exception {
        Path py = resolveScript(script);
        ProcessBuilder pb = new ProcessBuilder("python3", py.toString());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        assertThat(code).as("%s exit", script).isEqualTo(0);
        return new ObjectMapper().readTree(out);
    }

    private static JsonNode runPythonDes(String script, long seed) throws Exception {
        Path py = resolveScript(script);
        ProcessBuilder pb = new ProcessBuilder(
                "python3", py.toString(),
                "--des",
                "--lambda", String.valueOf(LAM),
                "--mu", String.valueOf(MU),
                "--horizon", String.valueOf(HORIZON),
                "--seed", String.valueOf(seed)
        );
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        assertThat(code).as("%s --des seed=%d", script, seed).isEqualTo(0);
        return new ObjectMapper().readTree(out);
    }

    private static Path resolveScript(String script) {
        Path refDir = Path.of("src/test/resources/reference").toAbsolutePath().normalize();
        if (!Files.isDirectory(refDir)) {
            refDir = Path.of("packages/ispf-plugin-sim/src/test/resources/reference").toAbsolutePath().normalize();
        }
        Path py = refDir.resolve(script);
        assertThat(py).exists();
        return py;
    }

    private static double mean(List<Double> xs) {
        return xs.stream().mapToDouble(d -> d).average().orElse(Double.NaN);
    }

    private static Map<String, Object> mm1Doc() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "mm1-des-crosscheck");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", HORIZON + "m", "tickResolutionMs", 60_000));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "exponential", "mean", 1.0 / LAM),
                Map.of("id", "svc", "type", "exponential", "mean", 1.0 / MU)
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
