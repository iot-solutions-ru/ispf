package com.ispf.plugin.sim.distribution;

import java.util.random.RandomGenerator;

@FunctionalInterface
public interface Distribution {
    double sample(RandomGenerator rng);
}
