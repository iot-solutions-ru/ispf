package com.ispf.plugin.sim.rng;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;
import java.util.random.RandomGenerator;
import java.util.random.RandomGeneratorFactory;

/**
 * Master-seeded LXM streams. Each element id gets an independent generator derived
 * from the master seed (CRN-friendly across scenario variants that share element ids).
 * Streams are cached so successive samples advance the same sequence.
 * <p>
 * Stream seed derivation (ADR-0082): {@code SHA-256(UTF-8(streamName) || 0x00 || LE64(masterSeed))},
 * first 8 digest bytes as a little-endian {@code long}. Platform-independent (UTF-8 + SHA-256),
 * stable across JVMs, and stronger than a multiplicative string fold.
 * </p>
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
        return streams.computeIfAbsent(key, id -> factory.create(deriveElementSeed(masterSeed, id)));
    }

    public RandomGenerator master() {
        return stream("__master__");
    }

    /**
     * Derives a 64-bit stream seed from the master seed and stream name.
     * Exposed for unit tests and documentation vectors (ADR-0082).
     */
    public static long deriveElementSeed(long masterSeed, String streamName) {
        String name = streamName != null ? streamName : "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(name.getBytes(StandardCharsets.UTF_8));
            md.update((byte) 0);
            byte[] leMaster = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(masterSeed).array();
            md.update(leMaster);
            byte[] digest = md.digest();
            long out = 0L;
            for (int i = 0; i < 8; i++) {
                out |= ((long) digest[i] & 0xffL) << (8 * i);
            }
            return out;
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 required for SimRandom stream derivation", ex);
        }
    }
}
