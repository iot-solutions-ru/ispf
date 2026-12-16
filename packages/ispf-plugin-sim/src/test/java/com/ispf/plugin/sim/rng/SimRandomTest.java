package com.ispf.plugin.sim.rng;

import org.junit.jupiter.api.Test;

import java.util.random.RandomGenerator;

import static org.assertj.core.api.Assertions.assertThat;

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
}
