package com.ispf.plugin.sim.sd;

import java.util.Objects;

/**
 * Fixed-step forward Euler integration for {@link SdModel}. Step size is fixed for the
 * whole run segment; smaller steps improve accuracy at the cost of CPU.
 *
 * <p>Steps are counted from the segment start ({@code t0 + i * step}) so floating-point
 * drift does not create an extra micro-step near {@code endTimeMinutes}. The final step
 * may be shorter than {@link #stepMinutes()}.
 */
public final class EulerIntegrator implements SdIntegrator {

    private final double stepMinutes;

    public EulerIntegrator(double stepMinutes) {
        if (!(stepMinutes > 0.0) || !Double.isFinite(stepMinutes)) {
            throw new IllegalArgumentException("stepMinutes must be positive and finite");
        }
        this.stepMinutes = stepMinutes;
    }

    @Override
    public double stepMinutes() {
        return stepMinutes;
    }

    /**
     * Integrate from current model time to {@code endTimeMinutes} inclusive of the segment
     * endpoint (last step may be shorter than {@link #stepMinutes()}).
     *
     * @return number of Euler steps taken (including a truncated final step when needed)
     */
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
            model.applyEulerStep(stepMinutes);
            model.setTimeMinutes(t0 + (i + 1) * stepMinutes);
            steps++;
        }
        double advanced = t0 + fullSteps * stepMinutes;
        double lastDt = endTimeMinutes - advanced;
        if (lastDt > 0.0) {
            model.applyEulerStep(lastDt);
            steps++;
        }
        model.setTimeMinutes(endTimeMinutes);
        return steps;
    }
}
