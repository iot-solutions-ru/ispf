package com.ispf.plugin.sim.sd;

import java.util.Objects;

/**
 * Fixed-step classical Runge–Kutta (RK4) integration for {@link SdModel}. Same segment
 * contract as {@link EulerIntegrator}: steps counted from {@code t0 + i * step}, truncated
 * last step to land exactly on {@code endTimeMinutes}.
 */
public final class Rk4Integrator implements SdIntegrator {

    private final double stepMinutes;

    public Rk4Integrator(double stepMinutes) {
        if (!(stepMinutes > 0.0) || !Double.isFinite(stepMinutes)) {
            throw new IllegalArgumentException("stepMinutes must be positive and finite");
        }
        this.stepMinutes = stepMinutes;
    }

    @Override
    public double stepMinutes() {
        return stepMinutes;
    }

    @Override
    public int integrateTo(SdModel model, double endTimeMinutes) {
        Objects.requireNonNull(model, "model");
        if (!Double.isFinite(endTimeMinutes)) {
            throw new IllegalArgumentException("endTimeMinutes must be finite");
        }
        double t0 = model.timeMinutes();
        if (endTimeMinutes < t0) {
            throw new IllegalArgumentException("endTimeMinutes must be >= current model time");
        }
        if (endTimeMinutes == t0) {
            return 0;
        }
        double span = endTimeMinutes - t0;
        int fullSteps = (int) (span / stepMinutes);
        int steps = 0;
        for (int i = 0; i < fullSteps; i++) {
            model.applyRk4Step(stepMinutes);
            model.setTimeMinutes(t0 + (i + 1) * stepMinutes);
            steps++;
        }
        double advanced = t0 + fullSteps * stepMinutes;
        double lastDt = endTimeMinutes - advanced;
        if (lastDt > 0.0) {
            model.applyRk4Step(lastDt);
            steps++;
        }
        model.setTimeMinutes(endTimeMinutes);
        return steps;
    }
}
