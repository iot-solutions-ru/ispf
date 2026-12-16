package com.ispf.plugin.sim.sd;

/**
 * Advances an {@link SdModel} from its current {@link SdModel#timeMinutes()} to an end time
 * with a fixed step size (last step may be truncated).
 */
public interface SdIntegrator {

    double stepMinutes();

    /**
     * Integrate from current model time to {@code endTimeMinutes}.
     *
     * @return number of steps taken (including a truncated final step when needed)
     */
    int integrateTo(SdModel model, double endTimeMinutes);
}
