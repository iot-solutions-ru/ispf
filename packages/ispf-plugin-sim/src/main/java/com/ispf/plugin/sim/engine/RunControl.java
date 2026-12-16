package com.ispf.plugin.sim.engine;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Interactive run controls for DES replications (pause / speed / inspect).
 * <p>
 * Pause is honored only <strong>between</strong> calendar events — never mid-handler.
 * Speed multiplier does not change simulation ticks or KPIs; when {@code != 1} the DES loop
 * may call {@link #paceWallClock(long)} for wall-clock pacing. At {@code speedMultiplier == 1}
 * and when pause is never active across an event boundary incorrectly,
 * {@link SimResults#resultsHash()} matches an uncontrolled run.
 */
public final class RunControl {

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition unpaused = lock.newCondition();
    private final AtomicBoolean paused = new AtomicBoolean(false);
    private volatile double speedMultiplier = 1.0;
    private volatile Integer inspectEntityId;
    private final AtomicReference<Map<String, Object>> liveInspect = new AtomicReference<>(Map.of());
    private final AtomicReference<Map<String, Object>> livePoses = new AtomicReference<>(Map.of());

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

    /** Latest inspect snapshot published by {@link Replication} between events. */
    public Map<String, Object> liveInspect() {
        return liveInspect.get();
    }

    public void publishInspect(Map<String, Object> snapshot) {
        liveInspect.set(snapshot == null || snapshot.isEmpty()
                ? Map.of()
                : Map.copyOf(new LinkedHashMap<>(snapshot)));
    }

    /** Latest entity pose map {@code {entities:[{id,x,y,...}], t}} for interactive 2D/3D. */
    public Map<String, Object> livePoses() {
        return livePoses.get();
    }

    public void publishPoses(Map<String, Object> poses) {
        livePoses.set(poses == null || poses.isEmpty()
                ? Map.of()
                : Map.copyOf(new LinkedHashMap<>(poses)));
    }

    public Map<String, Object> toStatusMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("paused", paused.get());
        m.put("speed", speedMultiplier);
        m.put("inspectEntityId", inspectEntityId);
        m.put("inspect", liveInspect.get());
        m.put("poses", livePoses.get());
        return m;
    }

    /**
     * Called by {@link Replication} at the start of each event-loop iteration.
     * Blocks while paused; returns immediately when not paused or when {@code cancelled} is set.
     * An interrupt while still paused and not cancelled is cleared and waiting continues —
     * otherwise Replication would resume and a sticky interrupt would break later awaits.
     */
    public void awaitBetweenEvents(AtomicBoolean cancelled) {
        if (!paused.get()) {
            return;
        }
        lock.lock();
        try {
            while (paused.get() && (cancelled == null || !cancelled.get())) {
                try {
                    unpaused.awaitNanos(TimeUnit.MILLISECONDS.toNanos(5));
                } catch (InterruptedException ex) {
                    if (!paused.get() || (cancelled != null && cancelled.get())) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    // Still paused and not cancelled: drop sticky interrupt and keep waiting.
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Wall-clock delay scaled by speed (no-op when multiplier is 1).
     * Used by interactive DES runs when the UI requests speed ≠ 1.
     */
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
