package com.ispf.plugin.sim.twin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Deterministic {@link LiveStateAdapter} for unit tests and lab demos.
 * Each {@link #pull()} advances an internal tick and emits object-tree variables
 * whose numeric values are a pure function of {@code seed} and tick index —
 * no I/O, no ERP.
 */
public final class SyntheticLiveStateAdapter implements LiveStateAdapter {

    public static final String ID = "synthetic";

    private final long seed;
    private final String objectPath;
    private final List<String> variableNames;
    private final AtomicInteger tick = new AtomicInteger(0);

    public SyntheticLiveStateAdapter(long seed, String objectPath, List<String> variableNames) {
        this.seed = seed;
        this.objectPath = Objects.requireNonNull(objectPath, "objectPath");
        if (objectPath.isBlank()) {
            throw new IllegalArgumentException("objectPath must be non-blank");
        }
        if (variableNames == null || variableNames.isEmpty()) {
            throw new IllegalArgumentException("variableNames required");
        }
        this.variableNames = List.copyOf(variableNames);
    }

    /** Yard-style default: one store level variable under {@code plant.yard}. */
    public static SyntheticLiveStateAdapter yardTons(long seed) {
        return new SyntheticLiveStateAdapter(seed, "plant.yard", List.of("tons"));
    }

    @Override
    public String id() {
        return ID;
    }

    public long seed() {
        return seed;
    }

    /** Zero-based index of the next pull (increments after each {@link #pull()}). */
    public int nextTick() {
        return tick.get();
    }

    @Override
    public LiveStateSnapshot pull() {
        int t = tick.getAndIncrement();
        List<Map<String, Object>> variables = new ArrayList<>(variableNames.size());
        for (int i = 0; i < variableNames.size(); i++) {
            String name = variableNames.get(i);
            double value = deterministicValue(seed, t, i);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("objectPath", objectPath);
            row.put("variableName", name);
            row.put("value", value);
            variables.add(row);
        }
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", LiveStateSnapshot.FORMAT_OBJECT_TREE);
        doc.put("capturedAt", "synthetic-t" + t);
        doc.put("variables", variables);
        return LiveStateSnapshot.fromDocument(doc);
    }

    /**
     * Pure value: {@code seed * 1e-3 + tick * 10 + varIndex + 100}.
     * Stable across JVMs for the same inputs.
     */
    public static double deterministicValue(long seed, int tick, int varIndex) {
        return seed * 1.0e-3 + tick * 10.0 + varIndex + 100.0;
    }
}
