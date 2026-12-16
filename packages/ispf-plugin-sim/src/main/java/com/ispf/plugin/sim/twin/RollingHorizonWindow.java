package com.ispf.plugin.sim.twin;

/**
 * One scheduled slice of a rolling-horizon plan (offset + duration in model minutes).
 * <p>
 * In the E5 foundation these fields are schedule / seed metadata only —
 * {@link RollingHorizonRunner} does not truncate the DES run to {@code durationMinutes}.
 */
public record RollingHorizonWindow(long startOffsetMinutes, long durationMinutes) {

    public long endOffsetMinutes() {
        return startOffsetMinutes + durationMinutes;
    }
}
