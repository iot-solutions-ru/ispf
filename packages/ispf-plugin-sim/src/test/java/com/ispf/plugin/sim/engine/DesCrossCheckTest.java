package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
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
 * §5 DES cross-check vs SimPy / Salabim.
 * <p>
 * Packages are installed in the backend CI job ({@code pip install simpy salabim}).
 * Missing packages FAIL the test (not Assumptions.abort).
 * <p>
 * JaamSim is not wired: no headless Maven/PyPI artifact suitable for pr-fast
 * (desktop Java app, large download, GUI-centric). See
 * {@code src/test/resources/reference/README.md}.
 */
class DesCrossCheckTest {

    private static final long SEED0 = 1000L;
    private static final int SEEDS = 8;
    private static final double HORIZON = 8_000.0;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void analyticalSmokeScriptsEmitMm1W() throws Exception {
        JsonNode simpy = runPython(List.of("python3", resolveScript("mm1_simpy_reference.py").toString()));
        JsonNode salabim = runPython(List.of("python3", resolveScript("mm1_salabim_reference.py").toString()));
        assertThat(simpy.path("source").asText()).isEqualTo("analytical");
        assertThat(salabim.path("source").asText()).isEqualTo("analytical");
        assertThat(simpy.path("W").asDouble()).isEqualTo(2.0);
        assertThat(salabim.path("W").asDouble()).isEqualTo(2.0);
    }

    @Test
    void simpyFiveSection5ModelsWelchAndCi() throws Exception {
        requirePackage("simpy");
        crossCheck("bank", "simpy", bankDoc(), List.of(
                "python3", resolveScript("des_models_simpy.py").toString(),
                "--model", "bank", "--des",
                "--lambda", "0.5", "--mu", "1.0", "--servers", "3",
                "--horizon", String.valueOf(HORIZON)
        ));
        crossCheck("jobshop", "simpy", jobshopDoc(), List.of(
                "python3", resolveScript("des_models_simpy.py").toString(),
                "--model", "jobshop", "--des",
                "--horizon", String.valueOf(HORIZON)
        ));
        crossCheck("berth", "simpy", berthDoc(), List.of(
                "python3", resolveScript("des_models_simpy.py").toString(),
                "--model", "berth", "--des",
                "--horizon", String.valueOf(HORIZON)
        ));
        crossCheck("conveyor", "simpy", conveyorDoc(), List.of(
                "python3", resolveScript("des_models_simpy.py").toString(),
                "--model", "conveyor", "--des",
                "--horizon", String.valueOf(HORIZON)
        ));
        crossCheck("assembly", "simpy", assemblyDoc(), List.of(
                "python3", resolveScript("des_models_simpy.py").toString(),
                "--model", "assembly", "--des",
                "--horizon", String.valueOf(HORIZON)
        ));
    }

    @Test
    void salabimMm1AndBankWelchAndCi() throws Exception {
        requirePackage("salabim");
        crossCheck("mm1", "salabim", mm1Doc(), List.of(
                "python3", resolveScript("des_models_salabim.py").toString(),
                "--model", "mm1", "--des",
                "--lambda", "0.5", "--mu", "1.0",
                "--horizon", String.valueOf(HORIZON)
        ));
        crossCheck("bank", "salabim", bankDoc(), List.of(
                "python3", resolveScript("des_models_salabim.py").toString(),
                "--model", "bank", "--des",
                "--lambda", "0.5", "--mu", "1.0", "--servers", "3",
                "--horizon", String.valueOf(HORIZON)
        ));
    }

    private void crossCheck(String model, String engine, Map<String, Object> doc, List<String> pyBase)
            throws Exception {
        CompiledSimModel compiled = new SimModelCompiler().compile(doc);
        List<Double> ispf = new ArrayList<>();
        List<Double> ref = new ArrayList<>();
        for (int i = 0; i < SEEDS; i++) {
            long seed = SEED0 + i;
            SimResults r = compiled.run(seed, Map.of(), Map.of(), new AtomicBoolean(false));
            ispf.add(r.kpi().getOrDefault("sojourn.mean", Double.NaN));
            List<String> cmd = new ArrayList<>(pyBase);
            cmd.add("--seed");
            cmd.add(String.valueOf(seed));
            JsonNode node = runPython(cmd);
            assertThat(node.path("source").asText()).contains(engine);
            ref.add(node.path("W").asDouble());
        }
        assertEnginesAgree(model + "/" + engine, ispf, ref);
    }

    private static void assertEnginesAgree(String label, List<Double> a, List<Double> b) {
        double meanA = mean(a);
        double meanB = mean(b);
        double[] ciA = meanCi95(a);
        double[] ciB = meanCi95(b);
        boolean overlap = ciA[1] >= ciB[0] && ciB[1] >= ciA[0];
        double welchP = welchPValue(a, b);
        // Distribution of seed means: KS on the 8-point empirical CDFs.
        double ks = ksTwoSample(a, b);
        System.out.printf(
                "DES %s: ISPF mean=%.4f CI[%.4f,%.4f] ref mean=%.4f CI[%.4f,%.4f] Welch_p=%.4f KS=%.4f%n",
                label, meanA, ciA[0], ciA[1], meanB, ciB[0], ciB[1], welchP, ks);
        assertThat(overlap)
                .as("%s 95%% t-CI of mean W must overlap ISPF[%.4f,%.4f] vs ref[%.4f,%.4f]",
                        label, ciA[0], ciA[1], ciB[0], ciB[1])
                .isTrue();
        assertThat(Math.min(1.0, welchP))
                .as("%s Welch two-sample p=%.4f (need >0.05); ISPF=%.4f ref=%.4f", label, welchP, meanA, meanB)
                .isGreaterThan(0.05);
        // Soft distribution check: KS on seed means should not explode (D < 0.75 for n=8).
        assertThat(ks)
                .as("%s KS on seed-mean samples D=%.4f", label, ks)
                .isLessThan(0.75);
    }

    private static void requirePackage(String pkg) throws Exception {
        ProcessBuilder pb = new ProcessBuilder("python3", "-c", "import " + pkg);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        assertThat(code)
                .as("%s must be installed in CI (pip install); import failed: %s", pkg, out.trim())
                .isEqualTo(0);
    }

    private static JsonNode runPython(List<String> cmd) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        assertThat(code).as("cmd=%s out=%s", cmd, out).isEqualTo(0);
        return MAPPER.readTree(out);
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

    private static double variance(List<Double> xs) {
        double m = mean(xs);
        double s = 0;
        for (double x : xs) {
            double d = x - m;
            s += d * d;
        }
        return s / Math.max(1, xs.size() - 1);
    }

    /** Student-t 95% CI for the mean (df = n-1). */
    private static double[] meanCi95(List<Double> xs) {
        int n = xs.size();
        double m = mean(xs);
        double se = Math.sqrt(variance(xs) / n);
        double t = studentT975(n - 1);
        return new double[]{m - t * se, m + t * se};
    }

    private static double welchPValue(List<Double> a, List<Double> b) {
        int n1 = a.size();
        int n2 = b.size();
        double m1 = mean(a);
        double m2 = mean(b);
        double v1 = variance(a);
        double v2 = variance(b);
        double se2 = v1 / n1 + v2 / n2;
        if (se2 <= 0) {
            return m1 == m2 ? 1.0 : 0.0;
        }
        double t = (m1 - m2) / Math.sqrt(se2);
        double df = se2 * se2 / (
                (v1 / n1) * (v1 / n1) / Math.max(1, n1 - 1)
                        + (v2 / n2) * (v2 / n2) / Math.max(1, n2 - 1)
        );
        return 2.0 * studentTSf(Math.abs(t), df);
    }

    private static double ksTwoSample(List<Double> a, List<Double> b) {
        double[] x = a.stream().mapToDouble(d -> d).sorted().toArray();
        double[] y = b.stream().mapToDouble(d -> d).sorted().toArray();
        int i = 0;
        int j = 0;
        double d = 0;
        while (i < x.length || j < y.length) {
            double vx = i < x.length ? x[i] : Double.POSITIVE_INFINITY;
            double vy = j < y.length ? y[j] : Double.POSITIVE_INFINITY;
            if (vx <= vy) {
                i++;
            }
            if (vy <= vx) {
                j++;
            }
            d = Math.max(d, Math.abs(i / (double) x.length - j / (double) y.length));
        }
        return d;
    }

    /** Approximate t critical value for two-sided 95% (df≥1). */
    private static double studentT975(int df) {
        if (df <= 1) {
            return 12.71;
        }
        if (df == 2) {
            return 4.303;
        }
        if (df <= 4) {
            return 2.776;
        }
        if (df <= 7) {
            return 2.365;
        }
        if (df <= 10) {
            return 2.228;
        }
        if (df <= 20) {
            return 2.086;
        }
        if (df <= 30) {
            return 2.042;
        }
        return 1.96;
    }

    /** Two-sided survival approx via normal for df≥7 (adequate for gate p>0.05). */
    private static double studentTSf(double t, double df) {
        // Hill's approximation of the t CDF tail → convert to normal-ish for large df.
        double z = t * (1.0 - 1.0 / (4.0 * df)) / Math.sqrt(1.0 + t * t / (2.0 * df));
        return 2.0 * (1.0 - normalCdf(Math.abs(z)));
    }

    private static double normalCdf(double x) {
        return 0.5 * (1.0 + erf(x / Math.sqrt(2.0)));
    }

    private static double erf(double x) {
        // Abramowitz–Stegun 7.1.26
        double sign = x < 0 ? -1 : 1;
        x = Math.abs(x);
        double a1 = 0.254829592;
        double a2 = -0.284496736;
        double a3 = 1.421413741;
        double a4 = -1.453152027;
        double a5 = 1.061405429;
        double p = 0.3275911;
        double t = 1.0 / (1.0 + p * x);
        double y = 1.0 - (((((a5 * t + a4) * t) + a3) * t + a2) * t + a1) * t * Math.exp(-x * x);
        return sign * y;
    }

    private static Map<String, Object> mm1Doc() {
        return queueDoc("mm1-des", 0.5, 1.0, 1);
    }

    private static Map<String, Object> bankDoc() {
        return queueDoc("bank-des", 0.5, 1.0, 3);
    }

    private static Map<String, Object> queueDoc(String id, double lam, double mu, int servers) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", id);
        doc.put("version", "1.0.0");
        // 1s ticks so Exp(mean≈1–2 min) delays are not quantized to whole minutes.
        doc.put("time", Map.of("unit", "min", "horizon", ((long) HORIZON) + "m", "tickResolutionMs", 1_000));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "exponential", "mean", 1.0 / lam),
                Map.of("id", "svc", "type", "exponential", "mean", 1.0 / mu)
        ));
        doc.put("resources", List.of(Map.of("id", "servers", "kind", "pool", "capacity", servers)));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "agent", "Job", "interarrival", "dist.arr", "next", "svc"),
                Map.of("id", "svc", "block", "Service", "seize", List.of("servers"), "delay", "dist.svc", "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        doc.put("outputs", Map.of("zoneTrace", false, "kpi", List.of("departures", "sojourn.mean")));
        return doc;
    }

    private static Map<String, Object> jobshopDoc() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "jobshop-des");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", ((long) HORIZON) + "m", "tickResolutionMs", 1_000));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "exponential", "mean", 1.0 / 0.4),
                Map.of("id", "m1", "type", "exponential", "mean", 1.0),
                Map.of("id", "m2", "type", "exponential", "mean", 1.0 / 1.2)
        ));
        doc.put("resources", List.of(
                Map.of("id", "m1", "capacity", 1),
                Map.of("id", "m2", "capacity", 1)
        ));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "agent", "Job", "interarrival", "dist.arr", "next", "op1"),
                Map.of("id", "op1", "block", "Service", "seize", List.of("m1"), "delay", "dist.m1", "next", "op2"),
                Map.of("id", "op2", "block", "Service", "seize", List.of("m2"), "delay", "dist.m2", "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        doc.put("outputs", Map.of("zoneTrace", false, "kpi", List.of("sojourn.mean")));
        return doc;
    }

    private static Map<String, Object> berthDoc() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "berth-des");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", ((long) HORIZON) + "m", "tickResolutionMs", 1_000));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "exponential", "mean", 1.0 / 0.15),
                Map.of("id", "unload", "type", "exponential", "mean", 1.0 / 0.2)
        ));
        doc.put("resources", List.of(
                Map.of("id", "berths", "capacity", 2),
                Map.of("id", "cranes", "capacity", 3)
        ));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "agent", "Ship", "interarrival", "dist.arr", "next", "svc"),
                Map.of("id", "svc", "block", "Service", "seize", List.of("berths", "cranes"),
                        "delay", "dist.unload", "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        doc.put("outputs", Map.of("zoneTrace", false, "kpi", List.of("sojourn.mean")));
        return doc;
    }

    private static Map<String, Object> conveyorDoc() {
        // Periodic downtime: open 95 of every 100 minutes (matches SimPy conveyor calendar twin).
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "conveyor-des");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", ((long) HORIZON) + "m", "tickResolutionMs", 1_000));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "exponential", "mean", 2.0),
                Map.of("id", "svc", "type", "exponential", "mean", 1.0)
        ));
        doc.put("calendars", Map.of(
                "lineUp", Map.of(
                        "periodMinutes", 100,
                        "windows", List.of(Map.of("start", "0m", "end", "95m"))
                )
        ));
        doc.put("resources", List.of(Map.of("id", "line", "capacity", 1, "calendar", "lineUp")));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "agent", "Unit", "interarrival", "dist.arr", "next", "svc"),
                Map.of("id", "svc", "block", "Service", "seize", List.of("line"), "delay", "dist.svc", "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        doc.put("outputs", Map.of("zoneTrace", false, "kpi", List.of("sojourn.mean")));
        return doc;
    }

    private static Map<String, Object> assemblyDoc() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "assembly-des");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", ((long) HORIZON) + "m", "tickResolutionMs", 1_000));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "exponential", "mean", 2.0)
        ));
        // Two sources feed Combine/Match of size 2 (A+B pairing approximated by batch of 2).
        doc.put("flow", List.of(
                Map.of("id", "srcA", "block", "Source", "agent", "Part", "interarrival", "dist.arr", "next", "join"),
                Map.of("id", "srcB", "block", "Source", "agent", "Part", "interarrival", "dist.arr", "next", "join"),
                Map.of("id", "join", "block", "Match", "batchSize", 2, "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        doc.put("outputs", Map.of("zoneTrace", false, "kpi", List.of("sojourn.mean")));
        return doc;
    }
}
