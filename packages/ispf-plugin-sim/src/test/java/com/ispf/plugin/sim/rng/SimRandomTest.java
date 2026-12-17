package com.ispf.plugin.sim.rng;

import com.ispf.plugin.sim.distribution.Distributions;
import org.junit.jupiter.api.Test;

import java.util.random.RandomGenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class SimRandomTest {

    @Test
    void deriveElementSeedIsStableUtf8Sha256Vector() {
        // Pinned vector: SHA-256(UTF-8("crane") || 0x00 || LE64(7)) → first 8 LE bytes as long.
        assertThat(SimRandom.deriveElementSeed(7L, "crane")).isEqualTo(4878458351003275424L);
        assertThat(SimRandom.deriveElementSeed(7L, "truck")).isEqualTo(-5769961164417705724L);
        // UTF-8 (not UTF-16 char fold): multi-byte stream names stay portable.
        assertThat(SimRandom.deriveElementSeed(1L, "ящик")).isEqualTo(6917639633358814000L);
    }

    @Test
    void streamIsCachedAndAdvances() {
        SimRandom rng = new SimRandom(42L);
        RandomGenerator a1 = rng.stream("source.A");
        double first = a1.nextDouble();
        double second = a1.nextDouble();
        assertThat(second).isNotEqualTo(first);

        RandomGenerator a2 = rng.stream("source.A");
        assertThat(a2).isSameAs(a1);
        double third = a2.nextDouble();
        assertThat(third).isNotEqualTo(second);
    }

    @Test
    void differentElementsAreIndependentButReproducible() {
        SimRandom r1 = new SimRandom(7L);
        SimRandom r2 = new SimRandom(7L);
        double a = r1.stream("crane").nextDouble();
        double b = r1.stream("truck").nextDouble();
        assertThat(a).isNotEqualTo(b);
        assertThat(r2.stream("crane").nextDouble()).isEqualTo(a);
        assertThat(r2.stream("truck").nextDouble()).isEqualTo(b);
    }

    /**
     * §5 stream-independence: Pearson correlation of paired U(0,1) samples from two
     * element streams across several master seeds must stay near zero (|r| &lt; 0.05
     * on n=5_000, and median |r| over 7 seeds &lt; 0.03).
     */
    @Test
    void elementStreamsAreStatisticallyIndependentAcrossSeeds() {
        int n = 5_000;
        double[] absR = new double[7];
        for (int s = 0; s < absR.length; s++) {
            SimRandom rng = new SimRandom(10_000L + s * 97L);
            var a = rng.stream("element.A");
            var b = rng.stream("element.B");
            double sumA = 0;
            double sumB = 0;
            double sumAB = 0;
            double sumA2 = 0;
            double sumB2 = 0;
            for (int i = 0; i < n; i++) {
                double x = a.nextDouble();
                double y = b.nextDouble();
                sumA += x;
                sumB += y;
                sumAB += x * y;
                sumA2 += x * x;
                sumB2 += y * y;
            }
            double meanA = sumA / n;
            double meanB = sumB / n;
            double cov = sumAB / n - meanA * meanB;
            double varA = sumA2 / n - meanA * meanA;
            double varB = sumB2 / n - meanB * meanB;
            double r = cov / Math.sqrt(Math.max(1e-18, varA * varB));
            absR[s] = Math.abs(r);
            assertThat(absR[s])
                    .as("seed=%d |corr(A,B)|=%.5f must be <0.05 for independent LXM streams", 10_000 + s * 97, absR[s])
                    .isLessThan(0.05);
        }
        java.util.Arrays.sort(absR);
        double median = absR[absR.length / 2];
        assertThat(median)
                .as("median |corr| over seeds=%s must be <0.03", java.util.Arrays.toString(absR))
                .isLessThan(0.03);
    }

    @Test
    void exponentialSamplesMatchConfiguredMeanAndVariance() {
        SimRandom rng = new SimRandom(12345L);
        var dist = Distributions.exponential(10.0);
        RandomGenerator stream = rng.stream("delay.unload");
        int n = 20_000;
        double sum = 0;
        double sumSq = 0;
        for (int i = 0; i < n; i++) {
            double x = dist.sample(stream);
            sum += x;
            sumSq += x * x;
        }
        double mean = sum / n;
        double var = sumSq / n - mean * mean;
        assertThat(mean).as("E[Exp(10)]≈10").isCloseTo(10.0, within(0.4));
        assertThat(var).as("Var[Exp(10)]≈100").isCloseTo(100.0, within(8.0));
    }

    @Test
    void crnKeepsSharedStreamsAlignedAcrossScenarioVariants() {
        // Two scenario variants share master seed and element ids for CRN.
        SimRandom base = new SimRandom(99L);
        SimRandom alt = new SimRandom(99L);
        double[] shared = new double[5];
        for (int i = 0; i < shared.length; i++) {
            shared[i] = Distributions.exponential(5).sample(base.stream("src.wagon"));
            assertThat(Distributions.exponential(5).sample(alt.stream("src.wagon"))).isEqualTo(shared[i]);
        }
        // Divergent element (only in alt) does not disturb the shared stream when sampled after.
        Distributions.uniform(0, 1).sample(alt.stream("src.onlyInAlt"));
        assertThat(Distributions.exponential(5).sample(base.stream("src.wagon")))
                .isEqualTo(Distributions.exponential(5).sample(alt.stream("src.wagon")));
    }
}
