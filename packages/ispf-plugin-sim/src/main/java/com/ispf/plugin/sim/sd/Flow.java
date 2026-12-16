package com.ispf.plugin.sim.sd;

import java.util.Objects;
import java.util.function.ToDoubleFunction;

/**
 * Directed flow between stocks (or source/sink). Positive rate removes from {@link #sourceId()}
 * and adds to {@link #targetId()} per unit model time. A {@code null} source is an exogenous
 * inflow; a {@code null} target is a sink.
 */
public final class Flow {

    private final String id;
    private final String sourceId;
    private final String targetId;
    private final ToDoubleFunction<SdModel> rate;

    public Flow(
            String id,
            String sourceId,
            String targetId,
            ToDoubleFunction<SdModel> rate) {
        this.id = Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("flow id must not be blank");
        }
        if (sourceId == null && targetId == null) {
            throw new IllegalArgumentException("flow must connect at least one stock");
        }
        this.sourceId = sourceId;
        this.targetId = targetId;
        this.rate = Objects.requireNonNull(rate, "rate");
    }

    public String id() {
        return id;
    }

    /** Stock id drained by this flow, or {@code null} for exogenous inflow. */
    public String sourceId() {
        return sourceId;
    }

    /** Stock id filled by this flow, or {@code null} for sink outflow. */
    public String targetId() {
        return targetId;
    }

    public double rateAt(SdModel model) {
        double r = rate.applyAsDouble(model);
        if (!Double.isFinite(r)) {
            throw new IllegalStateException("non-finite rate on flow '" + id + "'");
        }
        return r;
    }

    public static Flow constant(String id, String sourceId, String targetId, double constantRate) {
        return new Flow(id, sourceId, targetId, model -> constantRate);
    }
}
