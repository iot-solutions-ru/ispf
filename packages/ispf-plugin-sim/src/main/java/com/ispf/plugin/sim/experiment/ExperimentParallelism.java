package com.ispf.plugin.sim.experiment;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Dedicated bounded pool for in-JVM experiment replication fan-out.
 *
 * <p>Replaces {@link java.util.concurrent.ForkJoinPool#commonPool()} so simulation work does not
 * contend with unrelated ForkJoin tasks and parallelism stays capped for the process.</p>
 */
public final class ExperimentParallelism {

    /** Cap threads even on large hosts — single-node in-JVM fan-out only. */
    public static final int MAX_PARALLELISM = 32;

    private static final int PARALLELISM = Math.max(
            2,
            Math.min(MAX_PARALLELISM, Runtime.getRuntime().availableProcessors())
    );

    private static final AtomicInteger THREAD_SEQ = new AtomicInteger();

    private static final ThreadFactory THREAD_FACTORY = runnable -> {
        Thread t = new Thread(runnable, "sim-experiment-" + THREAD_SEQ.incrementAndGet());
        t.setDaemon(true);
        return t;
    };

    /**
     * Fixed-size pool with an unbounded work queue: callers already bound total replications via
     * experiment caps; the bound here is <em>concurrency</em>, not queue depth.
     */
    private static final ExecutorService POOL = new ThreadPoolExecutor(
            PARALLELISM,
            PARALLELISM,
            60L,
            TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(),
            THREAD_FACTORY,
            new ThreadPoolExecutor.CallerRunsPolicy()
    );

    private ExperimentParallelism() {
    }

    public static ExecutorService pool() {
        return POOL;
    }

    public static int parallelism() {
        return PARALLELISM;
    }

    /**
     * Creates a <em>private</em> fixed pool for harness / lab timing (caller must shut down).
     * Does not replace the process-wide {@link #pool()}. Threads capped at {@link #MAX_PARALLELISM}.
     */
    public static ExecutorService newPool(int threads) {
        int n = Math.max(1, Math.min(MAX_PARALLELISM, threads));
        return new ThreadPoolExecutor(
                n,
                n,
                30L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                runnable -> {
                    Thread t = new Thread(runnable, "sim-experiment-harness-" + THREAD_SEQ.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
    }
}
