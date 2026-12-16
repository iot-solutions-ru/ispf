package com.ispf.plugin.sim.sd;

import java.util.Objects;
import java.util.function.ToDoubleFunction;

/**
 * Algebraic auxiliary variable: recomputed from stocks (and optionally other aux evaluated
 * earlier in declaration order). SdAux has no memory — not integrated.
 */
public final class SdAux {

    private final String id;
    private final ToDoubleFunction<SdModel> formula;

    public SdAux(String id, ToDoubleFunction<SdModel> formula) {
        this.id = Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("aux id must not be blank");
        }
        this.formula = Objects.requireNonNull(formula, "formula");
    }

    public String id() {
        return id;
    }

    public double valueAt(SdModel model) {
        double v = formula.applyAsDouble(model);
        if (!Double.isFinite(v)) {
            throw new IllegalStateException("non-finite aux '" + id + "'");
        }
        return v;
    }
}
