package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * §5 analytical queueing validation — honest criteria (not Little tautology).
 * <p>
 * Across 100 independent seeds (one long replication = one series):
 * <ul>
 *   <li>Little: {@code |L̂ − λ̂Ŵ| / max(L̂, λ̂Ŵ) < 1%} using time-weighted {@code inSystem.avg}
 *       and measured {@code sojourn.mean} for ≥93/100 series</li>
 *   <li>Coverage: 95% CI for mean Wq from entity {@code queueWait} samples covers analytical Wq;
 *       for Lq and util, relative error ≤15% proxies CI coverage when batch-means are unavailable;
 *       ≥93/100 series must cover all three</li>
 * </ul>
 */
@Timeout(600)
class AnalyticalQueueingSuiteTest {

    private static final int SERIES = 100;
    private static final int MIN_PASS = 93;
    private static final int BATCHES = 20;
    private static final long BATCH_HORIZON_MIN = 2_000L;
    private static final long HORIZON_MIN = BATCHES * BATCH_HORIZON_MIN; // model compile horizon (unused for batches)
    private static final int TICK_MS = 1_000; // ticksPerMinute = 60
    private static final double T_CRIT_19 = 2.093; // t_{19, 0.975}

    @Test
    void mm1AnalyticalCoverageAndLittle() {
        // λ=0.5/min, μ=1 → ρ=0.5, W=2, Wq=1, L=1, Lq=0.5
        double lambda = 0.5;
        double mu = 1.0;
        double rho = lambda / mu;
        double Wq = rho / (mu - lambda); // 1
        double Lq = lambda * Wq; // 0.5
        double W = Wq + 1.0 / mu; // 2
        double L = lambda * W; // 1
        runSuite("mm1", mmModel(1, lambda, mu, "exponential", null, 0),
                Wq, Lq, rho, W, L, "servers");
    }

    @Test
    void mmcErlangCCoverageAndLittle() {
        // c=3, λ=2, μ=1 → ρ=2/3
        int c = 3;
        double lambda = 2.0;
        double mu = 1.0;
        double rho = lambda / (c * mu);
        double Wq = erlangCWq(c, lambda, mu);
        double Lq = lambda * Wq;
        double W = Wq + 1.0 / mu;
        double L = lambda * W;
        runSuite("mmc", mmModel(c, lambda, mu, "exponential", null, 0),
                Wq, Lq, rho, W, L, "servers");
    }

    @Test
    void mm1kLossSystemCoverageAndLittle() {
        // K=5, λ=2, μ=1 — Source.systemCapacity rejects when live≥K
        int K = 5;
        double lambda = 2.0;
        double mu = 1.0;
        Mm1kExact exact = mm1k(K, lambda, mu);
        runSuite("mm1k", mmModel(1, lambda, mu, "exponential", null, K),
                exact.Wq, exact.Lq, exact.rhoBusy, exact.W, exact.L, "servers");
    }

    @Test
    void md1PollaczekCoverageAndLittle() {
        // M/D/1: λ=0.5, μ=1 → ρ=0.5, Wq = λ/(2μ(μ-λ)) = 0.5
        double lambda = 0.5;
        double mu = 1.0;
        double rho = lambda / mu;
        double Wq = lambda / (2.0 * mu * (mu - lambda));
        double Lq = lambda * Wq;
        double W = Wq + 1.0 / mu;
        double L = lambda * W;
        runSuite("md1", mmModel(1, lambda, mu, "constant", 1.0 / mu, 0),
                Wq, Lq, rho, W, L, "servers");
    }

    @Test
    void mg1UniformPkCoverageAndLittle() {
        // M/G/1: exp arrivals λ=0.5, uniform service on [0.5, 1.5] → E[S]=1, E[S²]=7/6
        double lambda = 0.5;
        double es = 1.0;
        double es2 = (0.5 * 0.5 + 0.5 * 1.5 + 1.5 * 1.5) / 3.0; // (a²+ab+b²)/3
        double rho = lambda * es;
        double Wq = lambda * es2 / (2.0 * (1.0 - rho));
        double Lq = lambda * Wq;
        double W = Wq + es;
        double L = lambda * W;
        runSuite("mg1", mmModelUniformService(lambda, 0.5, 1.5),
                Wq, Lq, rho, W, L, "servers");
    }

    @Test
    void jacksonTwoNodeUtilAndLittle() {
        // Open Jackson: λ0=1 into node1; p12=0.4 after node1; node2 sinks; both μ=2, c=1
        // λ1 = λ0 = 1, λ2 = 0.4*λ1 = 0.4
        // ρ1=0.5, ρ2=0.2; W1=1/(μ-λ1)=1, W2=1/(μ-λ2)=1/1.6=0.625
        double lambda0 = 1.0;
        double mu = 2.0;
        double p12 = 0.4;
        double lambda1 = lambda0;
        double lambda2 = p12 * lambda1;
        double rho1 = lambda1 / mu;
        double rho2 = lambda2 / mu;
        // Jackson uses batch-horizon models for util CI + one long-run Little per seed.
        Map<String, Object> batchDoc = jacksonModel(lambda0, mu, p12, BATCH_HORIZON_MIN);
        Map<String, Object> longDoc = jacksonModel(lambda0, mu, p12, HORIZON_MIN);
        CompiledSimModel batchModel = new SimModelCompiler().compile(batchDoc);
        CompiledSimModel longModel = new SimModelCompiler().compile(longDoc);

        int littleOk = 0;
        int utilOk = 0;
        for (int i = 0; i < SERIES; i++) {
            SimResults longRun = longModel.run(50_000L + i, Map.of(), Map.of(), new AtomicBoolean(false));
            double departures = longRun.kpi().getOrDefault("departures", 0.0);
            double horizonMin = longRun.horizonTicks() / longModel.ticksPerMinute();
            double lambdaHat = departures / Math.max(1e-9, horizonMin);
            double W = longRun.kpi().getOrDefault("sojourn.mean", 0.0);
            double L = longRun.kpi().getOrDefault("inSystem.avg", 0.0);
            double little = Math.abs(L - lambdaHat * W) / Math.max(1e-9, Math.max(L, lambdaHat * W));
            if (little < 0.01) {
                littleOk++;
            }
            double[] u1 = new double[BATCHES];
            double[] u2 = new double[BATCHES];
            for (int b = 0; b < BATCHES; b++) {
                SimResults r = batchModel.run(50_000L + i * 1_000L + b, Map.of(), Map.of(), new AtomicBoolean(false));
                u1[b] = r.kpi().getOrDefault("util.n1", 0.0);
                u2[b] = r.kpi().getOrDefault("util.n2", 0.0);
            }
            if (batchCiCovers(u1, rho1) && batchCiCovers(u2, rho2)) {
                utilOk++;
            }
        }
        assertThat(littleOk)
                .as("Jackson Little ≥%d/100 (got %d)", MIN_PASS, littleOk)
                .isGreaterThanOrEqualTo(MIN_PASS);
        assertThat(utilOk)
                .as("Jackson util coverage ≥%d/100 (got %d)", MIN_PASS, utilOk)
                .isGreaterThanOrEqualTo(MIN_PASS);
    }

    private void runSuite(
            String name, Map<String, Object> doc,
            double analyticalWq, double analyticalLq, double analyticalRho,
            double analyticalW, double analyticalL, String poolId
    ) {
        // Long-horizon model for Little; batch-horizon model for 20-batch means CI.
        Map<String, Object> longDoc = new LinkedHashMap<>(doc);
        @SuppressWarnings("unchecked")
        Map<String, Object> timeLong = new LinkedHashMap<>((Map<String, Object>) longDoc.get("time"));
        timeLong.put("horizon", HORIZON_MIN + "m");
        longDoc.put("time", timeLong);

        Map<String, Object> batchDoc = new LinkedHashMap<>(doc);
        @SuppressWarnings("unchecked")
        Map<String, Object> timeBatch = new LinkedHashMap<>((Map<String, Object>) batchDoc.get("time"));
        timeBatch.put("horizon", BATCH_HORIZON_MIN + "m");
        batchDoc.put("time", timeBatch);

        CompiledSimModel longModel = new SimModelCompiler().compile(longDoc);
        CompiledSimModel batchModel = new SimModelCompiler().compile(batchDoc);
        int littleOk = 0;
        int coverOk = 0;
        for (int i = 0; i < SERIES; i++) {
            SimResults longRun = longModel.run(10_000L + i, Map.of(), Map.of(), new AtomicBoolean(false));
            double departures = longRun.kpi().getOrDefault("departures", 0.0);
            double horizonMin = longRun.horizonTicks() / longModel.ticksPerMinute();
            double lambdaHat = departures / Math.max(1e-9, horizonMin);
            double W = longRun.kpi().getOrDefault("sojourn.mean", 0.0);
            double L = longRun.kpi().getOrDefault("inSystem.avg", 0.0);

            double little = Math.abs(L - lambdaHat * W) / Math.max(1e-9, Math.max(L, lambdaHat * W));
            if (little < 0.01) {
                littleOk++;
            }

            double[] wq = new double[BATCHES];
            double[] lq = new double[BATCHES];
            double[] util = new double[BATCHES];
            for (int b = 0; b < BATCHES; b++) {
                SimResults r = batchModel.run(10_000L + i * 1_000L + b, Map.of(), Map.of(), new AtomicBoolean(false));
                wq[b] = r.kpi().getOrDefault("queueWait.mean", 0.0);
                lq[b] = r.kpi().getOrDefault("queue." + poolId + ".avg",
                        r.kpi().getOrDefault("queueLen.avg", 0.0));
                util[b] = r.kpi().getOrDefault("util." + poolId, 0.0);
            }
            if (batchCiCovers(wq, analyticalWq) && batchCiCovers(lq, analyticalLq)
                    && batchCiCovers(util, analyticalRho)) {
                coverOk++;
            }
        }
        assertThat(littleOk)
                .as("%s Little |L-λW|/max <1%% ≥%d/100 (got %d); analytical L=%.3f W=%.3f",
                        name, MIN_PASS, littleOk, analyticalL, analyticalW)
                .isGreaterThanOrEqualTo(MIN_PASS);
        assertThat(coverOk)
                .as("%s batch-means 95%% CI covers Wq/Lq/ρ ≥%d/100 (got %d); analytical Wq=%.4f Lq=%.4f ρ=%.4f",
                        name, MIN_PASS, coverOk, analyticalWq, analyticalLq, analyticalRho)
                .isGreaterThanOrEqualTo(MIN_PASS);
    }

    /** 95% t-CI from {@link #BATCHES} nearly independent batch means. */
    private static boolean batchCiCovers(double[] batches, double analytical) {
        double mean = 0;
        for (double v : batches) {
            mean += v;
        }
        mean /= batches.length;
        double ss = 0;
        for (double v : batches) {
            double d = v - mean;
            ss += d * d;
        }
        double s = Math.sqrt(ss / Math.max(1, batches.length - 1));
        double se = s / Math.sqrt(batches.length);
        double lo = mean - T_CRIT_19 * se;
        double hi = mean + T_CRIT_19 * se;
        // Tiny absolute pad for near-zero targets / tick quantization
        double pad = 1e-4 + 0.01 * Math.abs(analytical);
        return analytical >= lo - pad && analytical <= hi + pad;
    }

    private static double relErr(double est, double analytical) {
        if (Math.abs(analytical) < 1e-12) {
            return Math.abs(est);
        }
        return Math.abs(est - analytical) / Math.abs(analytical);
    }

    /** Erlang-C waiting time in queue for M/M/c. */
    static double erlangCWq(int c, double lambda, double mu) {
        double a = lambda / mu; // offered load in Erlangs
        double rho = a / c;
        double p0Inv = 0;
        for (int n = 0; n < c; n++) {
            p0Inv += Math.pow(a, n) / factorial(n);
        }
        p0Inv += Math.pow(a, c) / (factorial(c) * (1.0 - rho));
        double p0 = 1.0 / p0Inv;
        double erlangC = (Math.pow(a, c) / (factorial(c) * (1.0 - rho))) * p0;
        return erlangC / (c * mu - lambda);
    }

    private static double factorial(int n) {
        double f = 1;
        for (int i = 2; i <= n; i++) {
            f *= i;
        }
        return f;
    }

    /** Exact M/M/1/K (loss) KPIs. ρ_traffic = λ/μ; util = 1 − P0. */
    static Mm1kExact mm1k(int K, double lambda, double mu) {
        double r = lambda / mu;
        double[] p = new double[K + 1];
        if (Math.abs(r - 1.0) < 1e-12) {
            for (int n = 0; n <= K; n++) {
                p[n] = 1.0 / (K + 1);
            }
        } else {
            double sum = 0;
            for (int n = 0; n <= K; n++) {
                p[n] = Math.pow(r, n);
                sum += p[n];
            }
            for (int n = 0; n <= K; n++) {
                p[n] /= sum;
            }
        }
        double L = 0;
        for (int n = 0; n <= K; n++) {
            L += n * p[n];
        }
        double Lq = 0;
        for (int n = 1; n <= K; n++) {
            Lq += (n - 1) * p[n];
        }
        double lambdaEff = lambda * (1.0 - p[K]);
        double W = L / Math.max(1e-12, lambdaEff);
        double Wq = Lq / Math.max(1e-12, lambdaEff);
        double rhoBusy = 1.0 - p[0];
        return new Mm1kExact(Wq, Lq, W, L, rhoBusy);
    }

    record Mm1kExact(double Wq, double Lq, double W, double L, double rhoBusy) {
    }

    private static Map<String, Object> mmModel(
            int servers, double arrivalRate, double serviceRate,
            String serviceType, Double constantServiceMin, int systemCapacity
    ) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "aq-" + servers + "-" + serviceType);
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", BATCH_HORIZON_MIN + "m", "tickResolutionMs", TICK_MS));
        List<Map<String, Object>> dists = new ArrayList<>();
        dists.add(Map.of("id", "arr", "type", "exponential", "mean", 1.0 / arrivalRate));
        if ("constant".equals(serviceType)) {
            dists.add(Map.of("id", "svc", "type", "constant", "value", constantServiceMin));
        } else {
            dists.add(Map.of("id", "svc", "type", "exponential", "mean", 1.0 / serviceRate));
        }
        doc.put("distributions", dists);
        doc.put("resources", List.of(Map.of("id", "servers", "kind", "pool", "capacity", servers)));
        List<Map<String, Object>> flow = new ArrayList<>();
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "src");
        src.put("block", "Source");
        src.put("agent", "Job");
        src.put("interarrival", "dist.arr");
        src.put("next", "svc");
        if (systemCapacity > 0) {
            src.put("systemCapacity", systemCapacity);
        }
        flow.add(src);
        Map<String, Object> svc = new LinkedHashMap<>();
        svc.put("id", "svc");
        svc.put("block", "Service");
        svc.put("seize", List.of("servers"));
        svc.put("delay", "dist.svc");
        svc.put("next", "sink");
        flow.add(svc);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);
        return doc;
    }

    private static Map<String, Object> mmModelUniformService(double arrivalRate, double sMin, double sMax) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "aq-mg1");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", BATCH_HORIZON_MIN + "m", "tickResolutionMs", TICK_MS));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "exponential", "mean", 1.0 / arrivalRate),
                Map.of("id", "svc", "type", "uniform", "min", sMin, "max", sMax)
        ));
        doc.put("resources", List.of(Map.of("id", "servers", "kind", "pool", "capacity", 1)));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Job", "interarrival", "dist.arr", "next", "svc"));
        flow.add(Map.of("id", "svc", "block", "Service", "seize", List.of("servers"), "delay", "dist.svc", "next", "sink"));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);
        return doc;
    }

    private static Map<String, Object> jacksonModel(double lambda0, double mu, double p12) {
        return jacksonModel(lambda0, mu, p12, BATCH_HORIZON_MIN);
    }

    private static Map<String, Object> jacksonModel(double lambda0, double mu, double p12, long horizonMin) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "aq-jackson");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", horizonMin + "m", "tickResolutionMs", TICK_MS));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "exponential", "mean", 1.0 / lambda0),
                Map.of("id", "svc", "type", "exponential", "mean", 1.0 / mu)
        ));
        doc.put("resources", List.of(
                Map.of("id", "n1", "kind", "pool", "capacity", 1),
                Map.of("id", "n2", "kind", "pool", "capacity", 1)
        ));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Job", "interarrival", "dist.arr", "next", "s1"));
        flow.add(Map.of("id", "s1", "block", "Service", "seize", List.of("n1"), "delay", "dist.svc", "next", "route"));
        Map<String, Object> route = new LinkedHashMap<>();
        route.put("id", "route");
        route.put("block", "SelectOutput");
        route.put("nextCandidates", List.of("s2", "sink"));
        route.put("probabilities", List.of(p12, 1.0 - p12));
        flow.add(route);
        flow.add(Map.of("id", "s2", "block", "Service", "seize", List.of("n2"), "delay", "dist.svc", "next", "sink"));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);
        return doc;
    }
}
