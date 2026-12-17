package com.ispf.plugin.sim.sd;

import java.util.Objects;

/**
 * System-dynamics stock (level variable). Level is updated only by {@link SdIntegrator}
 * implementations ({@link EulerIntegrator}, {@link Rk4Integrator}, {@link AdaptiveRk4Integrator})
 * or explicit {@link SdModel#setLevel} / hybrid bridge adjustments.
 *
 * <p>Levels are not clamped to non-negative values: a large Euler step or an oversized
 * outflow can drive a stock below zero. Callers that need a floor must clamp after the
 * step or choose a smaller step size. Initial level, {@link #setLevel}, and additive
 * updates reject non-finite values ({@code NaN}/∞).
 */
public final class Stock {

    private final String id;
    private double level;

    public Stock(String id, double initialLevel) {
        this.id = Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("stock id must not be blank");
        }
        this.level = requireFinite(initialLevel, "initialLevel");
    }

    public String id() {
        return id;
    }

    public double level() {
        return level;
    }

    void setLevel(double level) {
        this.level = requireFinite(level, "level");
    }

    void add(double delta) {
        this.level = requireFinite(this.level + requireFinite(delta, "delta"), "level");
    }

    private static double requireFinite(double value, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite");
        }
        return value;
    }
}
