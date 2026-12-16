package com.ispf.plugin.sim.engine;

/**
 * Maps simulation tick time to wall clock for interactive viewers.
 * Does not drive the DES kernel.
 * <p>
 * Reserved for E3 interactive viewers; unused by the E2 DES event loop
 * (same honesty note as {@link RunControl#paceWallClock(long)}).
 */
public final class InteractiveClock {

    private final RunControl control;
    private long simTick;
    private long wallStartMs = System.currentTimeMillis();

    public InteractiveClock(RunControl control) {
        this.control = control != null ? control : new RunControl();
    }

    public void reset(long simTick) {
        this.simTick = simTick;
        this.wallStartMs = System.currentTimeMillis();
    }

    public void advanceTo(long simTick) {
        this.simTick = simTick;
    }

    public long simTick() {
        return simTick;
    }

    /**
     * Effective wall-ms per sim-tick at current speed multiplier (UI hint only).
     */
    public double wallMsPerSimTick(double baseMsPerTick) {
        return baseMsPerTick / control.speedMultiplier();
    }

    public RunControl control() {
        return control;
    }
}
