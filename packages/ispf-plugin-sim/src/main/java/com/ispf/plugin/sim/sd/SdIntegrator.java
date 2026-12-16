package com.ispf.plugin.sim.sd;

/**
 * Advances an {@link SdModel} from its current {@link SdModel#timeMinutes()} to an end time.
 * Fixed-step integrators use a constant step (last step may be truncated); adaptive
 * integrators treat {@link #stepMinutes()} as the initial / maximum step.
 */
public interface SdIntegrator {

    /** Fixed step, or initial/max step for adaptive integrators. */
    double stepMinutes();

    /**
     * Integrate from current model time to {@code endTimeMinutes}.
     *
     * @return number of steps taken (including a truncated final step when needed)
     */
    int integrateTo(SdModel model, double endTimeMinutes);
}
