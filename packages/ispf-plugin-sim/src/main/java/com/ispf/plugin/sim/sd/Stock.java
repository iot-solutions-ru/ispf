package com.ispf.plugin.sim.sd;

import java.util.Objects;

/**
 * System-dynamics stock (level variable). Level is updated only by {@link EulerIntegrator}
 * or explicit {@link SdModel#setLevel} / hybrid bridge adjustments.
 */
public final class Stock {

    private final String id;
    private double level;

    public Stock(String id, double initialLevel) {
        this.id = Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("stock id must not be blank");
        }
        this.level = initialLevel;
    }

    public String id() {
        return id;
    }

    public double level() {
        return level;
    }

    void setLevel(double level) {
        this.level = level;
    }

    void add(double delta) {
        this.level += delta;
    }
}