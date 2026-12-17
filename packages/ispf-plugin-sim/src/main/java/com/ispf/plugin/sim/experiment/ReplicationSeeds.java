package com.ispf.plugin.sim.experiment;

/**
 * Deterministic replication seeds shared by Monte Carlo and CRN paired runs.
 * Package-visible for unit tests.
 */
final class ReplicationSeeds {

    private ReplicationSeeds() {
    }

    static long seedForReplication(ExperimentSpec spec, int replicationIndex, long scenarioSalt) {
        return switch (spec.seedPolicy()) {
            case CRN -> mix64(spec.baseSeed(), replicationIndex);
            case INDEPENDENT -> mix64(mix64(spec.baseSeed(), replicationIndex), scenarioSalt);
        };
    }

    /** Stable salt for a parameter map (CRN ignores this; INDEPENDENT uses it). */
    static long scenarioSalt(java.util.Map<String, Double> params) {
        long h = 0x9E3779B97F4A7C15L;
        if (params != null) {
            for (var e : params.entrySet().stream().sorted(java.util.Map.Entry.comparingByKey()).toList()) {
                h = mix64(h, Double.doubleToLongBits(e.getValue()));
                for (int i = 0; i < e.getKey().length(); i++) {
                    h = 31L * h + e.getKey().charAt(i);
                }
            }
        }
        return h;
    }

    static long mix64(long a, long b) {
        long z = a + 0x9E3779B97F4A7C15L + (b << 6) + (b >>> 2);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}