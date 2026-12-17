package com.ispf.plugin.sim.twin;

/**
 * One scheduled slice of a rolling-horizon plan (offset + duration in model minutes).
 * <p>
 * {@link RollingHorizonRunner} uses {@code durationMinutes} as the DES horizon override and
 * {@code startOffsetMinutes} as the model-time origin so calendars stay aligned across windows.
 */
public record RollingHorizonWindow(long startOffsetMinutes, long durationMinutes) {

    public long endOffsetMinutes() {
        return startOffsetMinutes + durationMinutes;
    }
}
