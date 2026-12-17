package com.ispf.plugin.sim.resource;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Capacity pool with priority waiters (higher {@code priority} first, then FIFO) and
 * all-or-nothing seize. On release, waiters are packed in that order: a request that
 * does not fit is skipped so a later smaller request can run (anti-HOL for multi-unit).
 */
public final class ResourcePool {
    private final String id;
    private final int capacity;
    private int available;
    private final PriorityQueue<Waiter> waiters = new PriorityQueue<>(
            Comparator.comparingInt((Waiter w) -> -w.priority).thenComparingLong(w -> w.seq)
    );
    private long nextWaiterSeq = 1L;
    private long busyTicksAccum;
    private long lastTick;
    private long baselineTick;
    private int seizedNow;

    public ResourcePool(String id, int capacity) {
        this.id = id;
        this.capacity = Math.max(0, capacity);
        this.available = this.capacity;
    }

    public String id() {
        return id;
    }

    public int capacity() {
        return capacity;
    }

    public int available() {
        return available;
    }

    public int queueLength() {
        return waiters.size();
    }

    public void advanceTime(long tick) {
        if (tick > lastTick) {
            busyTicksAccum += (long) seizedNow * (tick - lastTick);
            lastTick = tick;
        }
    }

    /**
     * Drop busy-time accumulators at the warmup boundary while keeping current occupancy.
     * Subsequent {@link #utilization(long)} is relative to {@code now}.
     */
    public void resetBusyBaseline(long now) {
        advanceTime(now);
        busyTicksAccum = 0;
        lastTick = now;
        baselineTick = now;
    }

    public void alignClock(long tick) {
        lastTick = tick;
        baselineTick = tick;
        busyTicksAccum = 0;
    }

    public double utilization(long now) {
        advanceTime(now);
        if (capacity <= 0) {
            return 0.0;
        }
        long horizon = Math.max(1L, now - baselineTick);
        return busyTicksAccum / (double) (capacity * horizon);
    }

    /** Seize immediately without enqueueing. False if insufficient capacity or queue non-empty. */
    public boolean trySeizeImmediate(int units) {
        if (units <= 0) {
            return true;
        }
        if (available >= units && waiters.isEmpty()) {
            available -= units;
            seizedNow += units;
            return true;
        }
        return false;
    }

    /** @return assigned FIFO seq, or {@code -1} if units ≤ 0 */
    public long enqueue(int units, int entityId) {
        return enqueue(units, entityId, 0);
    }

    /** @return assigned FIFO seq, or {@code -1} if units ≤ 0 */
    public long enqueue(int units, int entityId, int priority) {
        return enqueue(units, entityId, priority, -1L);
    }

    /**
     * Enqueue with optional preserved FIFO {@code seq}. Pass {@code seq >= 0} to keep place among
     * equal-priority waiters after a multi-resource requeue; otherwise a new seq is assigned.
     *
     * @return assigned FIFO seq, or {@code -1} if units ≤ 0
     */
    public long enqueue(int units, int entityId, int priority, long seq) {
        if (units <= 0) {
            return -1L;
        }
        long useSeq = seq >= 0 ? seq : nextWaiterSeq++;
        if (seq >= 0) {
            nextWaiterSeq = Math.max(nextWaiterSeq, seq + 1);
        }
        waiters.add(new Waiter(entityId, units, priority, useSeq));
        return useSeq;
    }

    /**
     * Immediate seize if capacity free and no queue; otherwise enqueue.
     *
     * @return true if seized immediately
     */
    public boolean trySeizeOrEnqueue(int units, int entityId) {
        return trySeizeOrEnqueue(units, entityId, 0);
    }

    public boolean trySeizeOrEnqueue(int units, int entityId, int priority) {
        if (trySeizeImmediate(units)) {
            return true;
        }
        enqueue(units, entityId, priority);
        return false;
    }

    /**
     * Release units and start waiters that now fit. Returns entity ids that obtained resources.
     * <p>
     * Discipline: sort by priority desc, then FIFO {@code seq}. Grant every waiter that fits in
     * that order (packing). A large head that does not fit does <em>not</em> block later waiters
     * that do fit — intentional anti-HOL for multi-unit requests. Within one priority, FIFO order
     * of consideration is preserved.
     */
    public List<Started> release(int units, long now) {
        return release(units, now, true);
    }

    /**
     * Release units; optionally pack waiters. Use {@code startWaiters=false} when a resource
     * calendar is closed so capacity returns without starting new work.
     */
    public List<Started> release(int units, long now, boolean startWaiters) {
        advanceTime(now);
        available = Math.min(capacity, available + units);
        seizedNow = Math.max(0, seizedNow - units);
        if (!startWaiters) {
            return List.of();
        }
        return grantWaiters(now);
    }

    /**
     * Pack waiters from current {@link #available} without releasing additional units
     * (e.g. when a shift calendar reopens).
     */
    public List<Started> grantWaiters(long now) {
        advanceTime(now);
        List<Started> started = new ArrayList<>();
        if (waiters.isEmpty()) {
            return started;
        }
        // poll() already yields priority desc, then FIFO seq — a second sort is redundant.
        List<Waiter> pending = new ArrayList<>(waiters.size());
        while (!waiters.isEmpty()) {
            pending.add(waiters.poll());
        }
        for (Waiter w : pending) {
            if (available >= w.units) {
                available -= w.units;
                seizedNow += w.units;
                started.add(new Started(w.entityId, w.units));
            } else {
                waiters.add(w);
            }
        }
        return started;
    }

    public List<Integer> waitingEntityIds() {
        List<Integer> ids = new ArrayList<>();
        for (Waiter w : waiters) {
            ids.add(w.entityId);
        }
        return ids;
    }

    public record Started(int entityId, int units) {
    }

    private record Waiter(int entityId, int units, int priority, long seq) {
    }
}
