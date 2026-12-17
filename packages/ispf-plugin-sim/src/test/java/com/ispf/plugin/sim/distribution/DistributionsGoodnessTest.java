package com.ispf.plugin.sim.distribution;

import com.ispf.plugin.sim.rng.SimRandom;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;
import java.util.function.IntToDoubleFunction;
import java.util.random.RandomGenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * §3.4 goodness-of-fit battery for {@link Distributions#fromSpec}.
 * Implements one-sample KS (continuous) and Pearson χ² (discrete) inline —
 * no Apache Commons dependency. Failures report theoretical moments and p-values.
 */
class DistributionsGoodnessTest {

    private static final int N = 10_000;
    private static final double P_FLOOR = 0.01;

    @Test
    void uniformGoodness() {
        checkContinuous(
                Map.of("type", "uniform", "min", 0, "max", 10),
                5.0, 100.0 / 12.0,
                x -> x <= 0 ? 0 : x >= 10 ? 1 : x / 10.0,
                "uniform");
    }

    @Test
    void exponentialGoodness() {
        double mean = 4.0;
        checkContinuous(
                Map.of("type", "exponential", "mean", mean),
                mean, mean * mean,
                x -> x <= 0 ? 0 : 1.0 - Math.exp(-x / mean),
                "exponential");
    }

    @Test
    void normalGoodness() {
        double mean = 10.0;
        double sd = 1.0;
        checkContinuous(
                Map.of("type", "normal", "mean", mean, "sd", sd),
                mean, sd * sd,
                x -> normalCdf(x, mean, sd),
                "normal");
    }

    @Test
    void truncatedNormalGoodness() {
        double mean = 5.0;
        double sd = 1.0;
        double min = 2.0;
        double max = 8.0;
        double zA = (min - mean) / sd;
        double zB = (max - mean) / sd;
        double alpha = normalPdf(zA);
        double beta = normalPdf(zB);
        double PhiA = normalCdf(zA, 0, 1);
        double PhiB = normalCdf(zB, 0, 1);
        double Z = PhiB - PhiA;
        double mu = mean + sd * (alpha - beta) / Z;
        double var = sd * sd * (1.0 + (zA * alpha - zB * beta) / Z - Math.pow((alpha - beta) / Z, 2));
        checkContinuous(
                Map.of("type", "truncatednormal", "mean", mean, "sd", sd, "min", min, "max", max),
                mu, var,
                x -> {
                    if (x <= min) {
                        return 0;
                    }
                    if (x >= max) {
                        return 1;
                    }
                    return (normalCdf(x, mean, sd) - PhiA) / Z;
                },
                "truncatednormal");
    }

    @Test
    void lognormalGoodness() {
        double mu = 0.0;
        double sigma = 0.5;
        double mean = Math.exp(mu + 0.5 * sigma * sigma);
        double var = Math.exp(2 * mu + sigma * sigma) * (Math.exp(sigma * sigma) - 1);
        checkContinuous(
                Map.of("type", "lognormal", "mu", mu, "sigma", sigma),
                mean, var,
                x -> x <= 0 ? 0 : normalCdf(Math.log(x), mu, sigma),
                "lognormal");
    }

    @Test
    void triangularGoodness() {
        double a = 0;
        double c = 5;
        double b = 10;
        double mean = (a + b + c) / 3.0;
        double var = (a * a + b * b + c * c - a * b - a * c - b * c) / 18.0;
        checkContinuous(
                Map.of("type", "triangular", "min", a, "mode", c, "max", b),
                mean, var,
                x -> triangularCdf(x, a, c, b),
                "triangular");
    }

    @Test
    void pertGoodness() {
        double a = 0;
        double c = 5;
        double b = 10;
        double mean = (a + 4 * c + b) / 6.0;
        double alpha = 1 + 4 * (mean - a) / (b - a);
        double betaP = 1 + 4 * (b - mean) / (b - a);
        double var = (b - a) * (b - a) * alpha * betaP / ((alpha + betaP) * (alpha + betaP) * (alpha + betaP + 1));
        checkContinuous(
                Map.of("type", "pert", "min", a, "mode", c, "max", b),
                mean, var,
                x -> {
                    if (x <= a) {
                        return 0;
                    }
                    if (x >= b) {
                        return 1;
                    }
                    return regularizedIncompleteBeta(alpha, betaP, (x - a) / (b - a));
                },
                "pert");
    }

    @Test
    void gammaGoodness() {
        double shape = 2.0;
        double scale = 3.0;
        checkContinuous(
                Map.of("type", "gamma", "shape", shape, "scale", scale),
                shape * scale, shape * scale * scale,
                x -> x <= 0 ? 0 : regularizedGammaP(shape, x / scale),
                "gamma");
    }

    @Test
    void erlangGoodness() {
        int k = 3;
        double mean = 6.0;
        // Erlang(k, mean) = Gamma(k, scale=mean/k)
        double scale = mean / k;
        checkContinuous(
                Map.of("type", "erlang", "k", k, "mean", mean),
                mean, mean * mean / k,
                x -> x <= 0 ? 0 : regularizedGammaP(k, x / scale),
                "erlang");
    }

    @Test
    void weibullGoodness() {
        double shape = 1.5;
        double scale = 2.0;
        double mean = scale * gammaOf(1.0 + 1.0 / shape);
        double m2 = scale * scale * gammaOf(1.0 + 2.0 / shape);
        double var = m2 - mean * mean;
        checkContinuous(
                Map.of("type", "weibull", "shape", shape, "scale", scale),
                mean, var,
                x -> x <= 0 ? 0 : 1.0 - Math.exp(-Math.pow(x / scale, shape)),
                "weibull");
    }

    @Test
    void betaGoodness() {
        double alpha = 2.0;
        double beta = 5.0;
        double mean = alpha / (alpha + beta);
        double var = alpha * beta / ((alpha + beta) * (alpha + beta) * (alpha + beta + 1));
        checkContinuous(
                Map.of("type", "beta", "alpha", alpha, "beta", beta),
                mean, var,
                x -> x <= 0 ? 0 : x >= 1 ? 1 : regularizedIncompleteBeta(alpha, beta, x),
                "beta");
    }

    @Test
    void bernoulliGoodness() {
        double p = 0.3;
        checkDiscrete(
                Map.of("type", "bernoulli", "p", p),
                p, p * (1 - p),
                k -> k == 0 ? 1 - p : k == 1 ? p : 0,
                0, 1,
                "bernoulli");
    }

    @Test
    void binomialGoodness() {
        int n = 10;
        double p = 0.5;
        checkDiscrete(
                Map.of("type", "binomial", "n", n, "p", p),
                n * p, n * p * (1 - p),
                k -> binomialPmf(n, p, k),
                0, n,
                "binomial");
    }

    @Test
    void poissonGoodness() {
        double lambda = 3.0;
        checkDiscrete(
                Map.of("type", "poisson", "lambda", lambda),
                lambda, lambda,
                k -> poissonPmf(lambda, k),
                0, 20,
                "poisson");
    }

    @Test
    void geometricGoodness() {
        // ISPF geometric = number of failures before first success (support 0,1,2,...)
        double p = 0.4;
        double mean = (1 - p) / p;
        double var = (1 - p) / (p * p);
        checkDiscrete(
                Map.of("type", "geometric", "p", p),
                mean, var,
                k -> k < 0 ? 0 : p * Math.pow(1 - p, k),
                0, 40,
                "geometric");
    }

    @Test
    void constantGoodness() {
        double value = 7.5;
        Distribution dist = Distributions.fromSpec(Map.of("type", "constant", "value", value));
        RandomGenerator r = new SimRandom(77L).stream("constant");
        double[] samples = sample(dist, r, N);
        Moments m = moments(samples);
        assertThat(m.mean).as("constant mean").isCloseTo(value, within(1e-12));
        assertThat(m.var).as("constant variance").isCloseTo(0.0, within(1e-12));
        for (double s : samples) {
            assertThat(s).isEqualTo(value);
        }
    }

    @Test
    void empiricalContinuousOptionalGoodness() {
        // Piecewise-linear CDF on [0,1] with knots at 0,0.5,1 → Uniform(0,1) moments.
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("type", "empirical");
        spec.put("x", java.util.List.of(0, 0.5, 1));
        spec.put("cdf", java.util.List.of(0, 0.5, 1));
        checkContinuous(spec, 0.5, 1.0 / 12.0, x -> x <= 0 ? 0 : x >= 1 ? 1 : x, "empirical");
    }

    @Test
    void empiricalDiscreteGoodness() {
        // Three-point table: values {1,2,5} with p {0.2,0.5,0.3}.
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("type", "empirical_discrete");
        spec.put("table", java.util.List.of(
                Map.of("value", 1, "p", 0.2),
                Map.of("value", 2, "p", 0.5),
                Map.of("value", 5, "p", 0.3)
        ));
        double mean = 1 * 0.2 + 2 * 0.5 + 5 * 0.3;
        double ex2 = 1 * 0.2 + 4 * 0.5 + 25 * 0.3;
        double var = ex2 - mean * mean;
        IntToDoubleFunction pmf = k -> switch (k) {
            case 1 -> 0.2;
            case 2 -> 0.5;
            case 5 -> 0.3;
            default -> 0.0;
        };
        checkDiscrete(spec, mean, var, pmf, 1, 5, "empirical_discrete");
    }

    // --- helpers -----------------------------------------------------------------

    private static void checkContinuous(
            Map<String, Object> spec,
            double theoryMean,
            double theoryVar,
            DoubleUnaryOperator cdf,
            String name
    ) {
        Distribution dist = Distributions.fromSpec(spec);
        RandomGenerator r = new SimRandom(name.hashCode() * 31L + 17L).stream(name);
        double[] samples = sample(dist, r, N);
        Moments m = moments(samples);
        double seMean = Math.sqrt(Math.max(theoryVar, 1e-18) / N);
        // Asymptotic ~4σ band (~99.99% under CLT); slightly looser for heavy tails / truncation.
        double meanTol = Math.max(4.5 * seMean, 0.02 * Math.abs(theoryMean) + 1e-6);
        assertThat(m.mean)
                .as("%s sampleMean=%.5f theory=%.5f se=%.5f", name, m.mean, theoryMean, seMean)
                .isCloseTo(theoryMean, within(meanTol));
        // Variance: asymptotic Var(s²) ≈ 2σ⁴/(n-1) for normal; allow wider for non-normal families.
        double seVar = Math.sqrt(2.0) * theoryVar / Math.sqrt(Math.max(1, N - 1));
        double varTol = Math.max(6.0 * seVar, 0.15 * Math.abs(theoryVar) + 1e-6);
        assertThat(m.var)
                .as("%s sampleVar=%.5f theory=%.5f", name, m.var, theoryVar)
                .isCloseTo(theoryVar, within(varTol));

        Arrays.sort(samples);
        double d = ksStatistic(samples, cdf);
        double p = ksPValue(d, samples.length);
        assertThat(p)
                .as("%s KS D=%.5f p=%.5f (fail if p≤%.2f)", name, d, p, P_FLOOR)
                .isGreaterThan(P_FLOOR);
    }

    private static void checkDiscrete(
            Map<String, Object> spec,
            double theoryMean,
            double theoryVar,
            IntToDoubleFunction pmf,
            int kMin,
            int kMax,
            String name
    ) {
        Distribution dist = Distributions.fromSpec(spec);
        // Moments on a long single stream.
        RandomGenerator r0 = new SimRandom(1_000_003L + name.hashCode()).stream(name);
        double[] samples0 = sample(dist, r0, N);
        Moments m = moments(samples0);
        double seMean = Math.sqrt(Math.max(theoryVar, 1e-18) / N);
        double meanTol = Math.max(4.5 * seMean, 0.02 * Math.abs(theoryMean) + 1e-6);
        assertThat(m.mean)
                .as("%s sampleMean=%.5f theory=%.5f", name, m.mean, theoryMean)
                .isCloseTo(theoryMean, within(meanTol));
        double seVar = Math.sqrt(2.0) * theoryVar / Math.sqrt(Math.max(1, N - 1));
        double varTol = Math.max(6.0 * seVar, 0.2 * Math.abs(theoryVar) + 1e-6);
        assertThat(m.var)
                .as("%s sampleVar=%.5f theory=%.5f", name, m.var, theoryVar)
                .isCloseTo(theoryVar, within(varTol));

        // χ² over several independent master seeds — a single LXM stream can sit in the
        // α=0.01 tail even when the sampler is correct; require median p > 0.01.
        double[] pValues = new double[5];
        double[] chiStats = new double[5];
        int[] dfs = new int[5];
        for (int rep = 0; rep < pValues.length; rep++) {
            RandomGenerator r = new SimRandom(2_000_000L + rep * 97_631L + name.hashCode()).stream(name + ":" + rep);
            double[] samples = sample(dist, r, N);
            ChiSquare cs = discreteChiSquare(samples, pmf, kMin, kMax);
            chiStats[rep] = cs.statistic;
            dfs[rep] = cs.df;
            pValues[rep] = chiSquareSurvival(cs.statistic, cs.df);
        }
        double[] sorted = pValues.clone();
        Arrays.sort(sorted);
        double medianP = sorted[sorted.length / 2];
        assertThat(medianP)
                .as("%s χ² p-values=%s chi2=%s df=%s medianP=%.5f (fail if median p≤%.2f)",
                        name, Arrays.toString(pValues), Arrays.toString(chiStats), Arrays.toString(dfs),
                        medianP, P_FLOOR)
                .isGreaterThan(P_FLOOR);
    }

    private static ChiSquare discreteChiSquare(
            double[] samples, IntToDoubleFunction pmf, int kMin, int kMax
    ) {
        int span = kMax - kMin + 1;
        int[] counts = new int[span + 1]; // last = overflow / upper tail
        for (double s : samples) {
            int k = (int) Math.round(s);
            if (k < kMin) {
                counts[0]++;
            } else if (k > kMax) {
                counts[span]++;
            } else {
                counts[k - kMin]++;
            }
        }
        double[] expected = new double[span + 1];
        double mass = 0;
        for (int k = kMin; k <= kMax; k++) {
            double p = Math.max(0, pmf.applyAsDouble(k));
            expected[k - kMin] = samples.length * p;
            mass += p;
        }
        expected[span] = samples.length * Math.max(0, 1.0 - mass);
        return chiSquareMerged(counts, expected, 5.0);
    }

    private static double[] sample(Distribution dist, RandomGenerator r, int n) {
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            out[i] = dist.sample(r);
        }
        return out;
    }

    private record Moments(double mean, double var) {
    }

    private static Moments moments(double[] samples) {
        double sum = 0;
        for (double s : samples) {
            sum += s;
        }
        double mean = sum / samples.length;
        double ss = 0;
        for (double s : samples) {
            double d = s - mean;
            ss += d * d;
        }
        return new Moments(mean, ss / (samples.length - 1));
    }

    /** Two-sided KS statistic against continuous CDF. */
    private static double ksStatistic(double[] sorted, DoubleUnaryOperator cdf) {
        int n = sorted.length;
        double d = 0;
        for (int i = 0; i < n; i++) {
            double F = clamp01(cdf.applyAsDouble(sorted[i]));
            double fnPrev = i / (double) n;
            double fn = (i + 1) / (double) n;
            d = Math.max(d, Math.max(Math.abs(fn - F), Math.abs(fnPrev - F)));
        }
        return d;
    }

    /**
     * Approximate KS p-value via Marsaglia/Stephens: λ = (√n + 0.12 + 0.11/√n)·D,
     * Q = 2 Σ (-1)^{j-1} exp(-2 j² λ²).
     */
    private static double ksPValue(double d, int n) {
        double sqrtN = Math.sqrt(n);
        double lambda = (sqrtN + 0.12 + 0.11 / sqrtN) * d;
        if (lambda < 1e-8) {
            return 1.0;
        }
        double sum = 0;
        for (int j = 1; j <= 200; j++) {
            double term = Math.exp(-2.0 * j * j * lambda * lambda);
            if (j % 2 == 0) {
                sum -= term;
            } else {
                sum += term;
            }
            if (term < 1e-14) {
                break;
            }
        }
        return clamp01(2.0 * sum);
    }

    private record ChiSquare(double statistic, int df) {
    }

    private static ChiSquare chiSquareMerged(int[] counts, double[] expected, double minExpected) {
        java.util.List<Integer> c = new java.util.ArrayList<>();
        java.util.List<Double> e = new java.util.ArrayList<>();
        int accC = 0;
        double accE = 0;
        for (int i = 0; i < counts.length; i++) {
            accC += counts[i];
            accE += expected[i];
            if (accE >= minExpected || i == counts.length - 1) {
                c.add(accC);
                e.add(accE);
                accC = 0;
                accE = 0;
            }
        }
        // If last merged bin still tiny, fold into previous.
        if (e.size() >= 2 && e.get(e.size() - 1) < minExpected) {
            int last = e.size() - 1;
            c.set(last - 1, c.get(last - 1) + c.get(last));
            e.set(last - 1, e.get(last - 1) + e.get(last));
            c.remove(/* index */ last);
            e.remove(/* index */ last);
        }
        double chi2 = 0;
        for (int i = 0; i < c.size(); i++) {
            double ei = Math.max(e.get(i), 1e-12);
            double d = c.get(i) - ei;
            chi2 += d * d / ei;
        }
        int df = Math.max(1, c.size() - 1);
        return new ChiSquare(chi2, df);
    }

    /** Upper-tail P(χ²_df ≥ x) via regularized gamma Q(df/2, x/2). */
    private static double chiSquareSurvival(double x, int df) {
        if (x <= 0) {
            return 1.0;
        }
        return regularizedGammaQ(df / 2.0, x / 2.0);
    }

    private static double triangularCdf(double x, double a, double c, double b) {
        if (x <= a) {
            return 0;
        }
        if (x >= b) {
            return 1;
        }
        if (x <= c) {
            return (x - a) * (x - a) / ((b - a) * (c - a));
        }
        return 1.0 - (b - x) * (b - x) / ((b - a) * (b - c));
    }

    private static double normalPdf(double z) {
        return Math.exp(-0.5 * z * z) / Math.sqrt(2 * Math.PI);
    }

    private static double normalCdf(double x, double mean, double sd) {
        double z = (x - mean) / (sd * Math.sqrt(2));
        return 0.5 * (1.0 + erf(z));
    }

    /** Abramowitz & Stegun 7.1.26 erf approximation. */
    private static double erf(double x) {
        double sign = x < 0 ? -1 : 1;
        double ax = Math.abs(x);
        double t = 1.0 / (1.0 + 0.3275911 * ax);
        double y = 1.0 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592)
                * t * Math.exp(-ax * ax);
        return sign * y;
    }

    private static double binomialPmf(int n, double p, int k) {
        if (k < 0 || k > n) {
            return 0;
        }
        return Math.exp(logChoose(n, k) + k * Math.log(p) + (n - k) * Math.log(1 - p));
    }

    private static double poissonPmf(double lambda, int k) {
        if (k < 0) {
            return 0;
        }
        return Math.exp(-lambda + k * Math.log(lambda) - logFactorial(k));
    }

    private static double logChoose(int n, int k) {
        return logFactorial(n) - logFactorial(k) - logFactorial(n - k);
    }

    private static double logFactorial(int n) {
        double s = 0;
        for (int i = 2; i <= n; i++) {
            s += Math.log(i);
        }
        return s;
    }

    /** log Γ(z) via Lanczos (more stable than Γ then log). */
    private static double logGamma(double z) {
        double[] p = {
                676.5203681218851, -1259.1392167224028, 771.3234287776531,
                -176.6150291621406, 12.507343278686905, -0.13857109526572012,
                9.984369654078992e-6, 1.5056327351493116e-7
        };
        if (z < 0.5) {
            return Math.log(Math.PI) - Math.log(Math.abs(Math.sin(Math.PI * z))) - logGamma(1 - z);
        }
        z -= 1;
        double x = 0.9999999999998099;
        for (int i = 0; i < p.length; i++) {
            x += p[i] / (z + i + 1);
        }
        double t = z + p.length - 0.5;
        return 0.5 * Math.log(2 * Math.PI) + (z + 0.5) * Math.log(t) - t + Math.log(x);
    }

    private static double gammaOf(double z) {
        return Math.exp(logGamma(z));
    }

    /** Lower regularized gamma P(s,x) = γ(s,x)/Γ(s). */
    private static double regularizedGammaP(double s, double x) {
        if (x <= 0) {
            return 0;
        }
        if (x > s + 1) {
            return 1.0 - regularizedGammaQ(s, x);
        }
        double sum = 1.0 / s;
        double term = sum;
        for (int n = 1; n < 400; n++) {
            term *= x / (s + n);
            sum += term;
            if (Math.abs(term) < 1e-15 * Math.abs(sum)) {
                break;
            }
        }
        return clamp01(sum * Math.exp(-x + s * Math.log(x) - logGamma(s)));
    }

    /** Upper regularized gamma Q(s,x) via Numerical Recipes continued fraction. */
    private static double regularizedGammaQ(double s, double x) {
        if (x <= 0) {
            return 1;
        }
        if (x < s + 1) {
            return 1.0 - regularizedGammaP(s, x);
        }
        final double tiny = 1e-30;
        double b = x + 1 - s;
        double c = 1 / tiny;
        double d = 1 / b;
        double h = d;
        for (int i = 1; i < 300; i++) {
            double an = -i * (i - s);
            b += 2;
            d = an * d + b;
            if (Math.abs(d) < tiny) {
                d = tiny;
            }
            c = b + an / c;
            if (Math.abs(c) < tiny) {
                c = tiny;
            }
            d = 1 / d;
            double delta = d * c;
            h *= delta;
            if (Math.abs(delta - 1) < 1e-14) {
                break;
            }
        }
        return clamp01(Math.exp(-x + s * Math.log(x) - logGamma(s)) * h);
    }

    /** Regularized incomplete beta I_x(a,b) via continued fraction. */
    private static double regularizedIncompleteBeta(double a, double b, double x) {
        if (x <= 0) {
            return 0;
        }
        if (x >= 1) {
            return 1;
        }
        double lbeta = Math.log(gammaOf(a)) + Math.log(gammaOf(b)) - Math.log(gammaOf(a + b));
        double front = Math.exp(Math.log(x) * a + Math.log(1 - x) * b - lbeta) / a;
        if (x < (a + 1) / (a + b + 2)) {
            return clamp01(front * betaContFrac(a, b, x));
        }
        return clamp01(1.0 - Math.exp(Math.log(1 - x) * b + Math.log(x) * a - lbeta) / b * betaContFrac(b, a, 1 - x));
    }

    private static double betaContFrac(double a, double b, double x) {
        final int maxIter = 200;
        final double eps = 1e-14;
        double qab = a + b;
        double qap = a + 1;
        double qam = a - 1;
        double c = 1;
        double d = 1 - qab * x / qap;
        if (Math.abs(d) < 1e-30) {
            d = 1e-30;
        }
        d = 1 / d;
        double h = d;
        for (int m = 1; m <= maxIter; m++) {
            int m2 = 2 * m;
            double aa = m * (b - m) * x / ((qam + m2) * (a + m2));
            d = 1 + aa * d;
            if (Math.abs(d) < 1e-30) {
                d = 1e-30;
            }
            c = 1 + aa / c;
            if (Math.abs(c) < 1e-30) {
                c = 1e-30;
            }
            d = 1 / d;
            h *= d * c;
            aa = -(a + m) * (qab + m) * x / ((a + m2) * (qap + m2));
            d = 1 + aa * d;
            if (Math.abs(d) < 1e-30) {
                d = 1e-30;
            }
            c = 1 + aa / c;
            if (Math.abs(c) < 1e-30) {
                c = 1e-30;
            }
            d = 1 / d;
            double del = d * c;
            h *= del;
            if (Math.abs(del - 1) < eps) {
                break;
            }
        }
        return h;
    }

    private static double clamp01(double v) {
        if (v < 0) {
            return 0;
        }
        if (v > 1) {
            return 1;
        }
        return v;
    }
}
