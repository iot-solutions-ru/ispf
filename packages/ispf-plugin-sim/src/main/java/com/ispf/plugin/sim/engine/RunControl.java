package com.ispf.plugin.sim.engine;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Interactive run controls for DES replications (pause / speed / inspect).
 * <p>
 * Pause is honored only <strong>between</strong> calendar events — never mid-handler.
 * Speed multiplier does not change simulation ticks or KPIs; it is for UI wall-clock pacing only
 * ({@link InteractiveClock}). At {@code speedMultiplier == 1} and when pause is never active
 * across an event boundary incorrectly, {@link SimResults#resultsHash()} matches an uncontrolled run.
 */
public final class RunControl {

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition unpaused = lock.newCondition();
    private final AtomicBoolean paused = new AtomicBoolean(false);
    private volatile double speedMultiplier = 1.0;
    private volatile Integer inspectEntityId;

    public boolean isPaused() {
        return paused.get();
    }

    public void setPaused(boolean value) {
        paused.set(value);
        if (!value) {
            lock.lock();
            try {
                unpaused.signalAll();
            } finally {
                lock.unlock();
            }
        }
    }

    public double speedMultiplier() {
        return speedMultiplier;
    }

    public void setSpeedMultiplier(double speedMultiplier) {
        if (speedMultiplier <= 0 || Double.isNaN(speedMultiplier) || Double.isInfinite(speedMultiplier)) {
            throw new IllegalArgumentException("speedMultiplier must be finite and > 0");
        }
        this.speedMultiplier = speedMultiplier;
    }

    public Integer inspectEntityId() {
        return inspectEntityId;
    }

    public void setInspectEntityId(Integer inspectEntityId) {
        this.inspectEntityId = inspectEntityId;
    }

    /**
     * Called by {@link Replication} at the start of each event-loop iteration.
     */
    public void awaitBetweenEvents() {
        if (!paused.get()) {
            return;
        }
        lock.lock();
        try {
            while (paused.get()) {
                unpaused.awaitNanos(TimeUnit.MILLISECONDS.toNanos(5));
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            lock.unlock();
        }
    }

    /** Wall-clock delay scaled by speed (no-op when multiplier is 1). */
    public void paceWallClock(long baseDelayMs) {
        if (baseDelayMs <= 0 || speedMultiplier == 1.0) {
            return;
        }
        long scaled = (long) (baseDelayMs / speedMultiplier);
        if (scaled > 0) {
            try {
                Thread.sleep(scaled);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
    }
}