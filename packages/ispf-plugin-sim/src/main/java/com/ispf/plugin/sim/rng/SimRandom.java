package com.ispf.plugin.sim.rng;

import java.util.random.RandomGenerator;
import java.util.random.RandomGeneratorFactory;

/**
 * Master-seeded LXM streams. Each element id gets an independent generator derived
 * from the master seed (CRN-friendly across scenario variants that share element ids).
 */
public final class SimRandom {
    private final long masterSeed;
    private final RandomGeneratorFactory<RandomGenerator> factory;

    public SimRandom(long masterSeed) {
        this.masterSeed = masterSeed;
        this.factory = RandomGeneratorFactory.of("L64X128MixRandom");
    }

    public long masterSeed() {
        return masterSeed;
    }

    public RandomGenerator stream(String elementId) {
        long h = masterSeed;
        if (elementId != null) {
            for (int i = 0; i < elementId.length(); i++) {
                h = 31L * h + elementId.charAt(i);
            }
        }
        return factory.create(h);
    }

    public RandomGenerator master() {
        return factory.create(masterSeed);
    }
}
