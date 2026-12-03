package com.ispf.driver.ingress;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class ThreadPoolResizeTest {

    @Test
    void concurrentShrinkAndGrowDoesNotRejectTheMaximum() throws Exception {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                4, 8, 1, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64), new ThreadPoolExecutor.CallerRunsPolicy());
        try {
            AtomicReference<Throwable> failure = new AtomicReference<>();
            List<Thread> threads = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                int seed = i;
                Thread thread = new Thread(() -> {
                    try {
                        for (int step = 0; step < 4_000; step++) {
                            int workers = ((seed + step) & 1) == 0 ? 2 : 8;
                            ThreadPoolResize.apply(pool, workers, workers);
                        }
                    } catch (Throwable thrown) {
                        failure.compareAndSet(null, thrown);
                    }
                });
                threads.add(thread);
                thread.start();
            }
            for (Thread thread : threads) {
                thread.join(30_000);
                assertFalse(thread.isAlive(), "resize thread did not finish: " + thread.getName());
            }
            assertNull(failure.get());
        } finally {
            pool.shutdownNow();
        }
    }
}
