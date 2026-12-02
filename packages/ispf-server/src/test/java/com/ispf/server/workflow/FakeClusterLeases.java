package com.ispf.server.workflow;

import com.ispf.server.spi.LeaderLock;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Shared lease table for several simulated replicas, with the same take-or-renew rule as
 * {@code PlatformLeaderLockService}: a lease is taken when it is free, expired, or already held by the caller.
 */
final class FakeClusterLeases {

    private final Map<String, Lease> leases = new HashMap<>();
    final AtomicLong nowMs = new AtomicLong();
    volatile boolean failing;

    LeaderLock replica(String instanceId) {
        return new LeaderLock() {
            @Override
            public boolean runIfLeader(String lockName, Duration ttl, Runnable task) {
                if (!tryAcquire(lockName, ttl)) {
                    return false;
                }
                task.run();
                return true;
            }

            @Override
            public boolean isHeld(String lockName) {
                synchronized (leases) {
                    Lease lease = leases.get(lockName);
                    return lease != null && lease.holder().equals(instanceId) && lease.expiresAtMs() > nowMs.get();
                }
            }

            @Override
            public boolean tryAcquire(String lockName, Duration ttl) {
                if (failing) {
                    throw new IllegalStateException("lease table unavailable");
                }
                synchronized (leases) {
                    Lease lease = leases.get(lockName);
                    if (lease != null && !lease.holder().equals(instanceId) && lease.expiresAtMs() > nowMs.get()) {
                        return false;
                    }
                    leases.put(lockName, new Lease(instanceId, nowMs.get() + ttl.toMillis()));
                    return true;
                }
            }

            @Override
            public void release(String lockName) {
                synchronized (leases) {
                    Lease lease = leases.get(lockName);
                    if (lease != null && lease.holder().equals(instanceId)) {
                        leases.remove(lockName);
                    }
                }
            }
        };
    }

    boolean isLeased(String lockName) {
        synchronized (leases) {
            Lease lease = leases.get(lockName);
            return lease != null && lease.expiresAtMs() > nowMs.get();
        }
    }

    private record Lease(String holder, long expiresAtMs) {
    }
}
