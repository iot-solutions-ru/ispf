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
 * <p>
 * {@link #paceWallClock(long)} limitation: with the common interactive base delay of {@code 1L} ms,
 * {@code speed > 1} truncates {@code 1/speed} to {@code 0}, so acceleration is a no-op and only
 * slowdown ({@code speed < 1}) inserts wall delay. Model time / KPIs are unaffected either way.
 */
public final class RunControl {

    /** Minimum wall-clock gap between live pose/inspect publications. */
    public static final long LIVE_PUBLISH_MIN_INTERVAL_MS = 250L;
    /** Consider a control poll "recent" within this window (UI polls ~750ms). */
    public static final long LIVE_POLL_STALE_MS = 2_000L;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition unpaused = lock.newCondition();
    private final AtomicBoolean paused = new AtomicBoolean(false);
    private volatile double speedMultiplier = 1.0;
    private volatile Integer inspectEntityId;
    private final AtomicReference<Map<String, Object>> liveInspect = new AtomicReference<>(Map.of());
    private final AtomicReference<Map<String, Object>> livePoses = new AtomicReference<>(Map.of());
    private volatile long lastLivePublishWallMs;
    private volatile long lastControlPollWallMs;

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
        liveInspect.set(copyWithoutNullValues(snapshot));
    }

    /** Latest entity pose map {@code {entities:[{id,x,y,...}], t}} for interactive 2D/3D. */
    public Map<String, Object> livePoses() {
        return livePoses.get();
    }

    public void publishPoses(Map<String, Object> poses) {
        livePoses.set(copyWithoutNullValues(poses));
    }

    /**
     * Record that a client read {@link #toStatusMap()} (REST {@code GET .../control}).
     * Used so {@link Replication} can skip live pose work when nobody is polling.
     */
    public void markControlPolled() {
        lastControlPollWallMs = System.currentTimeMillis();
    }

    /**
     * Whether {@link Replication} should rebuild and publish live poses/inspect now.
     * Throttles to {@link #LIVE_PUBLISH_MIN_INTERVAL_MS} and skips when no recent control poll
     * (and no inspect target).
     */
    public boolean shouldPublishLive() {
        long now = System.currentTimeMillis();
        boolean interested = inspectEntityId != null
                || (lastControlPollWallMs > 0 && now - lastControlPollWallMs <= LIVE_POLL_STALE_MS);
        if (!interested) {
            return false;
        }
        if (lastLivePublishWallMs > 0 && now - lastLivePublishWallMs < LIVE_PUBLISH_MIN_INTERVAL_MS) {
            return false;
        }
        lastLivePublishWallMs = now;
        return true;
    }

    public Map<String, Object> toStatusMap() {
        markControlPolled();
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
     * <p>
     * With {@code baseDelayMs == 1}, any {@code speedMultiplier > 1} yields a truncated sleep of 0 —
     * only slowdown produces a visible wall delay. This does not alter simulation ticks or KPIs.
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

    /**
     * {@link Map#copyOf} rejects null values; live snapshots may omit optional fields
     * (e.g. {@code state} when the entity has no statechart). Drop null entries instead of NPE.
     */
    static Map<String, Object> copyWithoutNullValues(Map<String, Object> snapshot) {
        if (snapshot == null || snapshot.isEmpty()) {
            return Map.of();
        }
        LinkedHashMap<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : snapshot.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) {
                continue;
            }
            Object value = e.getValue();
            if (value instanceof Map<?, ?> nested) {
                LinkedHashMap<String, Object> nestedCopy = new LinkedHashMap<>();
                for (Map.Entry<?, ?> ne : nested.entrySet()) {
                    if (ne.getKey() != null && ne.getValue() != null) {
                        nestedCopy.put(String.valueOf(ne.getKey()), ne.getValue());
                    }
                }
                value = nestedCopy.isEmpty() ? Map.of() : Map.copyOf(nestedCopy);
            }
            copy.put(e.getKey(), value);
        }
        return copy.isEmpty() ? Map.of() : Map.copyOf(copy);
    }
}
