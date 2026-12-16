package com.ispf.plugin.sim.twin;

/**
 * One scheduled slice of a rolling-horizon digital-twin run (offset + duration in model time units).
 */
public record RollingHorizonWindow(long startOffsetMinutes, long durationMinutes) {

    public long endOffsetMinutes() {
        return startOffsetMinutes + durationMinutes;
    }
}