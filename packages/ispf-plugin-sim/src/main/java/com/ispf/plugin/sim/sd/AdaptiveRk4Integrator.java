package com.ispf.plugin.sim.sd;

import java.util.Map;
import java.util.Objects;

/**
 * Adaptive classical RK4 via step-doubling (Hairer/Nørsett/Wanner style local error estimate).
 * {@link #stepMinutes()} is the <em>initial / maximum</em> step; the integrator may take
 * smaller steps to meet relative/absolute tolerances. Last segment step is truncated to land
 * exactly on {@code endTimeMinutes} — the accepted step never exceeds the remaining interval.
 *
 * <p>Not a stiff/implicit solver — same autonomous stock ODE assumptions as {@link Rk4Integrator}.
 */
public final class AdaptiveRk4Integrator implements SdIntegrator {

    private static final double SAFETY = 0.9;
    private static final double MIN_SCALE = 0.2;
    private static final double MAX_SCALE = 5.0;
    /** RK4 local error order for step-doubling estimate. */
    private static final double ERROR_ORDER = 4.0;

    private final double maxStepMinutes;
    private final double minStepMinutes;
    private final double relTol;
    private final double absTol;

    public AdaptiveRk4Integrator(double maxStepMinutes) {
        this(maxStepMinutes, maxStepMinutes / 1024.0, 1e-6, 1e-9);
    }

    public AdaptiveRk4Integrator(double maxStepMinutes, double minStepMinutes, double relTol, double absTol) {
        if (!(maxStepMinutes > 0.0) || !Double.isFinite(maxStepMinutes)) {
            throw new IllegalArgumentException("maxStepMinutes must be positive and finite");
        }
        if (!(minStepMinutes > 0.0) || !Double.isFinite(minStepMinutes)) {
            throw new IllegalArgumentException("minStepMinutes must be positive and finite");
        }
        if (minStepMinutes > maxStepMinutes) {
            throw new IllegalArgumentException("minStepMinutes must be <= maxStepMinutes");
        }
        if (!(relTol > 0.0) || !Double.isFinite(relTol)) {
            throw new IllegalArgumentException("relTol must be positive and finite");
        }
        if (!(absTol >= 0.0) || !Double.isFinite(absTol)) {
            throw new IllegalArgumentException("absTol must be finite and >= 0");
        }
        this.maxStepMinutes = maxStepMinutes;
        this.minStepMinutes = minStepMinutes;
        this.relTol = relTol;
        this.absTol = absTol;
    }

    @Override
    public double stepMinutes() {
        return maxStepMinutes;
    }

    public double minStepMinutes() {
        return minStepMinutes;
    }

    public double relTol() {
        return relTol;
    }

    public double absTol() {
        return absTol;
    }

    @Override
    public int integrateTo(SdModel model, double endTimeMinutes) {
        Objects.requireNonNull(model, "model");
        if (!Double.isFinite(endTimeMinutes)) {
            throw new IllegalArgumentException("endTimeMinutes must be finite");
        }
        double t = model.timeMinutes();
        if (endTimeMinutes < t) {
            throw new IllegalArgumentException("endTimeMinutes must be >= current model time");
        }
        if (endTimeMinutes == t) {
            return 0;
        }
        double h = Math.min(maxStepMinutes, endTimeMinutes - t);
        int steps = 0;
        int guard = 0;
        final int maxAttempts = 1_000_000;
        while (t < endTimeMinutes) {
            if (++guard > maxAttempts) {
                throw new IllegalStateException("adaptive RK4 exceeded " + maxAttempts + " step attempts");
            }
            double remaining = endTimeMinutes - t;
            // Remaining always wins: never advance past endTimeMinutes (even when remaining < minStep).
            h = Math.min(h, maxStepMinutes);
            h = Math.max(h, Math.min(minStepMinutes, remaining));
            h = Math.min(h, remaining);

            boolean lastMicro = remaining <= minStepMinutes;
            Map<String, Double> y0 = model.stocksSnapshot();
            double t0 = t;

            if (lastMicro) {
                // Final step at or below minStep: fixed RK4, no doubling overhead.
                model.applyRk4Step(h);
                t = t0 + h;
                model.setTimeMinutes(t);
                steps++;
                continue;
            }

            // One full step of size h
            model.applyRk4Step(h);
            Map<String, Double> yFull = model.stocksSnapshot();

            // Two half steps from y0
            restore(model, y0);
            model.applyRk4Step(h * 0.5);
            model.applyRk4Step(h * 0.5);
            Map<String, Double> yHalf = model.stocksSnapshot();

            double err = maxNormError(yFull, yHalf, y0);
            double tolScale = err <= 0.0 ? MAX_SCALE : SAFETY * Math.pow(1.0 / err, 1.0 / (ERROR_ORDER + 1.0));
            tolScale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, tolScale));

            boolean accept = err <= 1.0 || h <= minStepMinutes * 1.0000001;
            if (accept) {
                // Keep the more accurate half-step result
                restore(model, yHalf);
                t = t0 + h;
                model.setTimeMinutes(t);
                steps++;
                h = Math.min(maxStepMinutes, h * tolScale);
            } else {
                restore(model, y0);
                model.setTimeMinutes(t0);
                double next = h * tolScale;
                if (next >= h) {
                    next = h * 0.5;
                }
                h = Math.max(Math.min(minStepMinutes, remaining), next);
            }
        }
        model.setTimeMinutes(endTimeMinutes);
        return steps;
    }

    private double maxNormError(
            Map<String, Double> yFull,
            Map<String, Double> yHalf,
            Map<String, Double> y0
    ) {
        double max = 0.0;
        for (String id : y0.keySet()) {
            double yf = yFull.get(id);
            double yh = yHalf.get(id);
            double diff = Math.abs(yh - yf);
            double scale = absTol + relTol * Math.max(Math.abs(y0.get(id)), Math.max(Math.abs(yf), Math.abs(yh)));
            if (scale <= 0.0) {
                scale = absTol > 0.0 ? absTol : 1e-12;
            }
            max = Math.max(max, diff / scale);
        }
        return max;
    }

    private static void restore(SdModel model, Map<String, Double> levels) {
        for (Map.Entry<String, Double> e : levels.entrySet()) {
            model.setLevel(e.getKey(), e.getValue());
        }
    }
}
