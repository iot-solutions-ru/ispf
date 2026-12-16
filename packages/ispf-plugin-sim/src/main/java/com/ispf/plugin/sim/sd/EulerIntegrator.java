package com.ispf.plugin.sim.sd;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Fixed-step forward Euler integration for {@link SdModel}. Step size is fixed for the
 * whole run segment; smaller steps improve accuracy at the cost of CPU.
 */
public final class EulerIntegrator {

    private final double stepMinutes;

    public EulerIntegrator(double stepMinutes) {
        if (!(stepMinutes > 0.0) || !Double.isFinite(stepMinutes)) {
            throw new IllegalArgumentException("stepMinutes must be positive and finite");
        }
        this.stepMinutes = stepMinutes;
    }

    public double stepMinutes() {
        return stepMinutes;
    }

    /**
     * Integrate from current model time to {@code endTimeMinutes} inclusive of the segment
     * endpoint (last step may be shorter than {@link #stepMinutes()}).
     */
    public void integrateTo(SdModel model, double endTimeMinutes) {
        Objects.requireNonNull(model, "model");
        if (!Double.isFinite(endTimeMinutes)) {
            throw new IllegalArgumentException("endTimeMinutes must be finite");
        }
        double t = model.timeMinutes();
        if (endTimeMinutes < t) {
            throw new IllegalArgumentException("endTimeMinutes must be >= current model time");
        }
        List<String> stockIds = new ArrayList<>(model.stocksSnapshot().keySet());
        while (t < endTimeMinutes - 1e-15) {
            double dt = Math.min(stepMinutes, endTimeMinutes - t);
            double[] derivatives = new double[stockIds.size()];
            for (int i = 0; i < stockIds.size(); i++) {
                derivatives[i] = model.netRate(stockIds.get(i));
            }
            for (int i = 0; i < stockIds.size(); i++) {
                model.addLevel(stockIds.get(i), derivatives[i] * dt);
            }
            t += dt;
            model.setTimeMinutes(t);
        }
        model.setTimeMinutes(endTimeMinutes);
    }
}