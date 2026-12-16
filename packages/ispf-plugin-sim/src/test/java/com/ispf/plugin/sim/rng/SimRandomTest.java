package com.ispf.plugin.sim.rng;

import com.ispf.plugin.sim.distribution.Distributions;
import org.junit.jupiter.api.Test;

import java.util.random.RandomGenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class SimRandomTest {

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
