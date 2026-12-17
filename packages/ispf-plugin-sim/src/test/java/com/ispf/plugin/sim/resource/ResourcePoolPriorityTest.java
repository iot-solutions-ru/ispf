package com.ispf.plugin.sim.resource;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Priority queue semantics: higher priority first, FIFO within the same priority.
 * Packing: a head waiter that does not fit does not forever starve a later waiter
 * that does fit (anti-HOL for multi-unit requests).
 */
class ResourcePoolPriorityTest {

    @Test
    void samePriorityIsFifo() {
        ResourcePool pool = new ResourcePool("p", 1);
        assertThat(pool.trySeizeImmediate(1)).isTrue();
        pool.enqueue(1, 10, 0);
        pool.enqueue(1, 11, 0);
        pool.enqueue(1, 12, 0);
        List<ResourcePool.Started> started = pool.release(1, 1L);
        assertThat(started).hasSize(1);
        assertThat(started.getFirst().entityId()).isEqualTo(10);
        assertThat(pool.waitingEntityIds()).containsExactly(11, 12);
    }

    @Test
    void higherPriorityServedBeforeLower() {
        ResourcePool pool = new ResourcePool("p", 1);
        assertThat(pool.trySeizeImmediate(1)).isTrue();
        pool.enqueue(1, 1, 0);
        pool.enqueue(1, 2, 10);
        pool.enqueue(1, 3, 5);
        List<ResourcePool.Started> started = pool.release(1, 1L);
        assertThat(started).hasSize(1);
        assertThat(started.getFirst().entityId()).isEqualTo(2);
        assertThat(pool.waitingEntityIds()).containsExactlyInAnyOrder(1, 3);
    }

    @Test
    void largeHeadDoesNotStarveSmallerLaterWaiter() {
        ResourcePool pool = new ResourcePool("p", 2);
        assertThat(pool.trySeizeImmediate(2)).isTrue();
        pool.enqueue(2, 100, 0); // needs full capacity
        pool.enqueue(1, 101, 0); // can run on one unit
        // Release only one unit: head needs 2 → skip; grant entity 101.
        List<ResourcePool.Started> started = pool.release(1, 5L);
        assertThat(started).extracting(ResourcePool.Started::entityId).containsExactly(101);
        assertThat(pool.waitingEntityIds()).containsExactly(100);
        assertThat(pool.available()).isEqualTo(0);
    }

    @Test
    void equalPriorityFifoPreservedWhenPacking() {
        ResourcePool pool = new ResourcePool("p", 3);
        assertThat(pool.trySeizeImmediate(3)).isTrue();
        pool.enqueue(2, 1, 0);
        pool.enqueue(2, 2, 0);
        pool.enqueue(1, 3, 0);
        // Free 2 units: first waiter (1) fits; second needs 2 but only 0 left after; third skipped.
        List<ResourcePool.Started> started = pool.release(2, 1L);
        assertThat(started).extracting(ResourcePool.Started::entityId).containsExactly(1);
        assertThat(pool.waitingEntityIds()).containsExactly(2, 3);
    }

    @Test
    void requeueWithPreservedSeqKeepsFifoAmongEquals() {
        ResourcePool pool = new ResourcePool("p", 1);
        assertThat(pool.trySeizeImmediate(1)).isTrue();
        long seqEarly = pool.enqueue(1, 10, 0);
        pool.enqueue(1, 11, 0);
        // Simulate multi-resource bounce: entity 10 re-enqueued with same seq before 11 runs.
        pool.release(1, 1L); // grants 10
        // Put 10 back with preserved seq while 11 still waiting — after another release, 10 wins again.
        pool.enqueue(1, 12, 0);
        long kept = pool.enqueue(1, 10, 0, seqEarly);
        assertThat(kept).isEqualTo(seqEarly);
        List<ResourcePool.Started> started = pool.release(1, 2L);
        assertThat(started.getFirst().entityId()).isEqualTo(10);
    }

    @Test
    void foreignPoolSeqMustNotJumpAheadOfLocalWaiters() {
        ResourcePool a = new ResourcePool("a", 1);
        ResourcePool b = new ResourcePool("b", 1);
        assertThat(a.trySeizeImmediate(1)).isTrue();
        assertThat(b.trySeizeImmediate(1)).isTrue();
        long seqFromA = a.enqueue(1, 1, 0); // high seq if A has been busy
        // Force A's counter ahead so a naive cross-pool reuse would jump the queue on B.
        for (int i = 0; i < 5; i++) {
            a.enqueue(1, 100 + i, 0);
        }
        long foreign = a.enqueue(1, 99, 0);
        assertThat(foreign).isGreaterThan(seqFromA);
        b.enqueue(1, 2, 0); // already waiting on B
        // Correct behavior: do not pass A's seq into B (simulates resumeAfterGranted same-pool check).
        long onB = b.enqueue(1, 1, 0, -1L);
        List<ResourcePool.Started> started = b.release(1, 1L);
        assertThat(started.getFirst().entityId()).isEqualTo(2);
        assertThat(onB).isGreaterThan(0);
        assertThat(b.waitingEntityIds()).containsExactly(1);
    }
}
