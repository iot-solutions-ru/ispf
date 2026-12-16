package com.ispf.plugin.sim.distribution;

import com.ispf.plugin.sim.rng.SimRandom;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.random.RandomGenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class DistributionsTest {

    @Test
    void exponentialMeanRoughlyMatches() {
        Distribution d = Distributions.fromSpec(Map.of("type", "exponential", "mean", 2.0));
        RandomGenerator rng = new SimRandom(1L).stream("exp");
        double sum = 0;
        int n = 20_000;
        for (int i = 0; i < n; i++) {
            sum += d.sample(rng);
        }
        assertThat(sum / n).isCloseTo(2.0, within(0.15));
    }

    @Test
    void independentStreamsDoNotCollapse() {
        SimRandom sim = new SimRandom(123L);
        RandomGenerator a = sim.stream("A");
        RandomGenerator b = sim.stream("B");
        assertThat(a.nextDouble()).isNotEqualTo(b.nextDouble());
    }
}
