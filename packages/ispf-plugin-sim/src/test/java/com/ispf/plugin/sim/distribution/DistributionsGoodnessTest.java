package com.ispf.plugin.sim.distribution;

import com.ispf.plugin.sim.rng.SimRandom;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.random.RandomGenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Lightweight §3.4 distribution checks (mean/variance / chi-square bins).
 * Full KS battery against reference tables is partial for E1 — these gates catch broken samplers.
 */
class DistributionsGoodnessTest {

    @Test
    void continuousFamilyMeansAreSane() {
        SimRandom rng = new SimRandom(1L);
        assertMean(Distributions.fromSpec(Map.of("type", "uniform", "min", 0, "max", 10)), rng.stream("u"), 5.0, 0.3);
        assertMean(Distributions.fromSpec(Map.of("type", "exponential", "mean", 4)), rng.stream("e"), 4.0, 0.3);
        assertMean(Distributions.fromSpec(Map.of("type", "normal", "mean", 10, "sd", 1)), rng.stream("n"), 10.0, 0.15);
        assertMean(Distributions.fromSpec(Map.of("type", "triangular", "min", 0, "mode", 5, "max", 10)), rng.stream("t"), 5.0, 0.25);
        assertMean(Distributions.fromSpec(Map.of("type", "gamma", "shape", 2, "scale", 3)), rng.stream("g"), 6.0, 0.4);
        assertMean(Distributions.fromSpec(Map.of("type", "weibull", "shape", 1.5, "scale", 2)), rng.stream("w"), 1.8, 0.35);
    }

    @Test
    void discreteFamilyMeansAreSane() {
        SimRandom rng = new SimRandom(2L);
        assertMean(Distributions.fromSpec(Map.of("type", "bernoulli", "p", 0.3)), rng.stream("b"), 0.3, 0.05);
        assertMean(Distributions.fromSpec(Map.of("type", "binomial", "n", 10, "p", 0.5)), rng.stream("bi"), 5.0, 0.25);
        assertMean(Distributions.fromSpec(Map.of("type", "poisson", "lambda", 3)), rng.stream("p"), 3.0, 0.25);
    }

    @Test
    void uniformChiSquareBinsPass() {
        Distribution dist = Distributions.uniform(0, 1);
        RandomGenerator r = new SimRandom(9L).stream("chi");
        int bins = 10;
        int n = 5_000;
        int[] counts = new int[bins];
        for (int i = 0; i < n; i++) {
            double x = dist.sample(r);
            int b = Math.min(bins - 1, (int) Math.floor(x * bins));
            counts[b]++;
        }
        double expected = n / (double) bins;
        double chi2 = 0;
        for (int c : counts) {
            chi2 += (c - expected) * (c - expected) / expected;
        }
        // df=9, critical ~16.9 at 5%; allow slack for finite sample
        assertThat(chi2).isLessThan(25.0);
    }

    private static void assertMean(Distribution dist, RandomGenerator r, double expected, double tol) {
        int n = 8_000;
        double sum = 0;
        for (int i = 0; i < n; i++) {
            sum += dist.sample(r);
        }
        assertThat(sum / n).isCloseTo(expected, within(tol));
    }
}
