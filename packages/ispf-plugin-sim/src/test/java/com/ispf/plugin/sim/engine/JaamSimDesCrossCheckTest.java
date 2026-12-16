package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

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
 * §5 DES cross-check vs JaamSim for the same five models as SimPy/Salabim.
 * <p>
 * Opt-in only ({@code ISPF_JAAMSIM_DES=1} / {@code ISPF_JAAMSIM_PROBE=1} /
 * {@code -Dispf.jaamsim.jar=…}); tagged {@code jaamsim} so default pr-fast does
 * not download the 19 MB jar. Gates match {@link DesCrossCheckTest}: 95% CI
 * overlap, Welch p&gt;0.05, sojourn KS D≤0.15.
 */
@Tag("jaamsim")
@EnabledIf("jaamsimEnabled")
class JaamSimDesCrossCheckTest {

    @SuppressWarnings("unused")
    static boolean jaamsimEnabled() {
        return JaamSimSupport.probeEnabled();
    }

    private static final long SEED0 = 1000L;
    /** Independent of ISPF seeds (same salt as {@link DesCrossCheckTest}). */
    private static final long REF_SEED_SALT = 0x9E3779B97F4A7C15L;
    private static final int SEEDS = 8;
    private static final double HORIZON = 8_000.0;
    private static final double KS_D_MAX = 0.15;

    @Test
    void jaamsimFiveSection5ModelsWelchAndCi() throws Exception {
        Path jar = JaamSimSupport.resolveJar();
        crossCheck("bank", bankDoc(), jar);
        crossCheck("jobshop", jobshopDoc(), jar);
        crossCheck("berth", berthDoc(), jar);
        crossCheck("conveyor", conveyorDoc(), jar);
        crossCheck("assembly", assemblyDoc(), jar);
    }

    private void crossCheck(String model, Map<String, Object> doc, Path jar) throws Exception {
        CompiledSimModel compiled = new SimModelCompiler().compile(doc);
        List<Double> ispf = new ArrayList<>();
        List<Double> ref = new ArrayList<>();
        List<Double> ispfSojourns = null;
        List<Double> refSojourns = null;
        Path template = resolveTemplate(model + ".cfg.template");
        String templateText = Files.readString(template, StandardCharsets.UTF_8);

        for (int i = 0; i < SEEDS; i++) {
            long ispfSeed = SEED0 + i;
            // Non-negative 31-bit: JaamSim GlobalSubstreamSeed rejects signed 64-bit values.
            long refSeed = (ispfSeed ^ REF_SEED_SALT) & 0x7fff_ffffL;
            SimResults r = compiled.run(ispfSeed, Map.of(), Map.of(), new AtomicBoolean(false));
            ispf.add(r.kpi().getOrDefault("sojourn.mean", Double.NaN));

            Path work = Files.createTempDirectory("jaamsim-" + model + "-" + refSeed + "-");
            Path cfg = work.resolve(model + ".cfg");
            Files.writeString(cfg, templateText.replace("SEED", String.valueOf(refSeed)), StandardCharsets.UTF_8);
            JaamSimSupport.Proc proc = JaamSimSupport.runHeadlessBatch(jar, cfg, work, 180);
            assertThat(proc.exit())
                    .as("%s JaamSim headless exit; out=%s log=%s", model, proc.combined(),
                            readLog(work, model))
                    .isEqualTo(0);
            ref.add(JaamSimSupport.meanSojournFromReport(work, model));
            if (i == 0) {
                ispfSojourns = extractPassportSojourns(r);
                refSojourns = JaamSimSupport.sojournsFromLogger(work, model, 5000);
            }
        }
        assertEnginesAgree(model + "/jaamsim", ispf, ref, ispfSojourns, refSojourns);
    }

    private static String readLog(Path work, String model) throws Exception {
        Path log = work.resolve(model + ".log");
        return Files.isRegularFile(log) ? Files.readString(log, StandardCharsets.UTF_8) : "";
    }

    private static Path resolveTemplate(String name) {
        Path refDir = Path.of("src/test/resources/reference/jaamsim").toAbsolutePath().normalize();
        if (!Files.isDirectory(refDir)) {
            refDir = Path.of("packages/ispf-plugin-sim/src/test/resources/reference/jaamsim")
                    .toAbsolutePath().normalize();
        }
        Path t = refDir.resolve(name);
        assertThat(t).as("JaamSim template %s", name).exists();
        return t;
    }

    @SuppressWarnings("unchecked")
    private static List<Double> extractPassportSojourns(SimResults r) {
        Object entities = r.entityStats().get("entities");
        List<Double> out = new ArrayList<>();
        if (!(entities instanceof List<?> list)) {
            return out;
        }
        for (Object row : list) {
            if (!(row instanceof Map<?, ?> m)) {
                continue;
            }
            if ("sink".equals(m.get("disposition")) && m.get("sojournMin") instanceof Number n) {
                out.add(n.doubleValue());
            }
        }
        return out;
    }

    private static void assertEnginesAgree(
            String label, List<Double> a, List<Double> b,
            List<Double> sojournA, List<Double> sojournB
    ) {
        double meanA = mean(a);
        double meanB = mean(b);
        double[] ciA = meanCi95(a);
        double[] ciB = meanCi95(b);
        boolean overlap = ciA[1] >= ciB[0] && ciB[1] >= ciA[0];
        double welchP = welchPValue(a, b);
        System.out.printf(
                "DES %s: ISPF mean=%.4f CI[%.4f,%.4f] ref mean=%.4f CI[%.4f,%.4f] Welch_p=%.4f%n",
                label, meanA, ciA[0], ciA[1], meanB, ciB[0], ciB[1], welchP);
        assertThat(overlap)
                .as("%s 95%% t-CI overlap ISPF[%.4f,%.4f] vs JaamSim[%.4f,%.4f]",
                        label, ciA[0], ciA[1], ciB[0], ciB[1])
                .isTrue();
        assertThat(welchP)
                .as("%s Welch p=%.4f (need >0.05)", label, welchP)
                .isGreaterThan(0.05);
        assertThat(sojournA).as("%s ISPF sojourns", label).isNotEmpty();
        assertThat(sojournB).as("%s JaamSim sojourns", label).isNotEmpty();
        double d = ksTwoSample(sojournA, sojournB);
        System.out.printf(
                "DES %s sojourn KS: n_ispf=%d n_ref=%d D=%.4f (gate D≤%.2f)%n",
                label, sojournA.size(), sojournB.size(), d, KS_D_MAX);
        assertThat(d)
                .as("%s KS D=%.4f (need ≤ %.2f)", label, d, KS_D_MAX)
                .isLessThanOrEqualTo(KS_D_MAX);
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

    private static double[] meanCi95(List<Double> xs) {
        int n = xs.size();
        double m = mean(xs);
        double se = Math.sqrt(variance(xs) / n);
        double t = n <= 8 ? 2.365 : 2.086;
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
        double z = Math.abs(t) * (1.0 - 1.0 / (4.0 * df)) / Math.sqrt(1.0 + t * t / (2.0 * df));
        return 2.0 * (1.0 - normalCdf(z));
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

    private static double normalCdf(double x) {
        return 0.5 * (1.0 + erf(x / Math.sqrt(2.0)));
    }

    private static double erf(double x) {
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

    // Same ISPF docs as DesCrossCheckTest (numeric minutes ≡ JaamSim seconds).
    private static Map<String, Object> bankDoc() {
        return queueDoc("bank-des", 0.5, 1.0, 3);
    }

    private static Map<String, Object> queueDoc(String id, double lam, double mu, int servers) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", id);
        doc.put("version", "1.0.0");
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
        doc.put("resources", List.of(Map.of("id", "m1", "capacity", 1), Map.of("id", "m2", "capacity", 1)));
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
        doc.put("distributions", List.of(Map.of("id", "arr", "type", "exponential", "mean", 2.0)));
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
