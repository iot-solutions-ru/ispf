package com.ispf.plugin.sim.rng;

import java.util.HashMap;
import java.util.Map;
import java.util.random.RandomGenerator;
import java.util.random.RandomGeneratorFactory;

/**
 * Master-seeded LXM streams. Each element id gets an independent generator derived
 * from the master seed (CRN-friendly across scenario variants that share element ids).
 * Streams are cached so successive samples advance the same sequence.
 */
public final class SimRandom {
    private final long masterSeed;
    private final RandomGeneratorFactory<RandomGenerator> factory;
    private final Map<String, RandomGenerator> streams = new HashMap<>();

    public SimRandom(long masterSeed) {
        this.masterSeed = masterSeed;
        this.factory = RandomGeneratorFactory.of("L64X128MixRandom");
    }

    public long masterSeed() {
        return masterSeed;
    }

    public RandomGenerator stream(String elementId) {
        String key = elementId != null ? elementId : "";
        return streams.computeIfAbsent(key, id -> factory.create(elementSeed(id)));
    }

    public RandomGenerator master() {
        return stream("__master__");
    }

    private long elementSeed(String elementId) {
        long h = masterSeed;
        for (int i = 0; i < elementId.length(); i++) {
            h = 31L * h + elementId.charAt(i);
        }
        return h;
    }
}
