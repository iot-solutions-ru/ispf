package com.ispf.plugin.sim.twin;

/**
 * One scheduled slice of a rolling-horizon plan (offset + duration in model minutes).
 * <p>
 * {@link RollingHorizonRunner} uses {@code durationMinutes} as the DES horizon override for that
 * window. {@code startOffsetMinutes} is schedule / seed metadata only (model time still restarts
 * at 0 each window).
 */
public record RollingHorizonWindow(long startOffsetMinutes, long durationMinutes) {

    public long endOffsetMinutes() {
        return startOffsetMinutes + durationMinutes;
    }
}
