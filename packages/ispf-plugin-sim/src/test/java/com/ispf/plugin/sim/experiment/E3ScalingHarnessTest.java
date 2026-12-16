package com.ispf.plugin.sim.experiment;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.Replication;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Opt-in E3 scaling harness ({@code ISPF_E3_SCALING=1} + {@code -PincludeTags=benchmark}).
 * See {@code tools/sim/e3-scaling-harness.sh}. Prints sequential vs parallel wall times —
 * <strong>no SLA claim</strong>. Excluded from default test runs via {@code @Tag("benchmark")}.
 */
@Tag("benchmark")
class E3ScalingHarnessTest {

    @Test
    @Tag("benchmark")
    @EnabledIfEnvironmentVariable(named = "ISPF_E3_SCALING", matches = "1")
    void printMcSpeedupForThreadCounts() throws Exception {
        int reps = parseInt(System.getenv("ISPF_E3_SCALING_REPS"), 24);
        long seed = parseLong(System.getenv("ISPF_E3_SCALING_SEED"), 42L);
        int[] threads = parseThreads(System.getenv("ISPF_E3_SCALING_THREADS"), new int[]{1, 2, 4});

        CompiledSimModel model = new SimModelCompiler().compile(mm1Doc());
        AtomicBoolean cancel = new AtomicBoolean(false);

        long tSeq0 = System.nanoTime();
        runSequential(model, reps, seed, cancel);
        double seqMs = (System.nanoTime() - tSeq0) / 1e6;
        System.out.printf("sequential reps=%d wallMs=%.1f speedup=1.00%n", reps, seqMs);

        for (int n : threads) {
            ExecutorService pool = ExperimentParallelism.newPool(n);
            try {
                long t0 = System.nanoTime();
                runParallel(model, reps, seed, cancel, pool);
                double ms = (System.nanoTime() - t0) / 1e6;
                double speedup = seqMs / Math.max(ms, 1e-9);
                System.out.printf(
                        "parallel threads=%d reps=%d wallMs=%.1f speedup=%.2f (vs sequential; no SLA)%n",
                        n, reps, ms, speedup);
            } finally {
                pool.shutdownNow();
            }
        }
    }

    private static void runSequential(CompiledSimModel model, int reps, long seed, AtomicBoolean cancel) {
        Replication replication = new Replication(model);
        for (int i = 0; i < reps; i++) {
            long s = seed + i * 1_000_003L;
            SimResults ignored = replication.run(s, Map.of(), Map.of(), cancel);
            if (ignored.eventsProcessed() < 0) {
                throw new IllegalStateException("unexpected");
            }
        }
    }

    private static void runParallel(
            CompiledSimModel model,
            int reps,
            long seed,
            AtomicBoolean cancel,
            ExecutorService pool
    ) throws Exception {
        List<Future<?>> futures = new ArrayList<>(reps);
        for (int i = 0; i < reps; i++) {
            final int index = i;
            futures.add(pool.submit(() -> {
                Replication replication = new Replication(model);
                replication.run(seed + index * 1_000_003L, Map.of(), Map.of(), cancel);
            }));
        }
        for (Future<?> f : futures) {
            f.get();
        }
    }

    private static Map<String, Object> mm1Doc() {
        return Map.of(
                "format", "sim-model-v1",
                "id", "e3-scale-mm1",
                "version", "0.0.1",
                "time", Map.of("unit", "min", "horizon", "120m", "warmup", "0m"),
                "resources", List.of(Map.of("id", "s", "capacity", 1)),
                "distributions", List.of(
                        Map.of("id", "arr", "type", "exponential", "mean", 1.0),
                        Map.of("id", "svc", "type", "exponential", "mean", 0.8)
                ),
                "flow", List.of(
                        Map.of("id", "src", "block", "Source", "agent", "C", "interarrival", "dist.arr", "next", "svc"),
                        Map.of("id", "svc", "block", "Service", "seize", "s", "delay", "dist.svc", "next", "sink"),
                        Map.of("id", "sink", "block", "Sink")
                ),
                "outputs", Map.of("kpi", List.of("departures", "sojourn.mean"))
        );
    }

    private static int parseInt(String raw, int def) {
        if (raw == null || raw.isBlank()) {
            return def;
        }
        return Integer.parseInt(raw.trim());
    }

    private static long parseLong(String raw, long def) {
        if (raw == null || raw.isBlank()) {
            return def;
        }
        return Long.parseLong(raw.trim());
    }

    private static int[] parseThreads(String raw, int[] def) {
        if (raw == null || raw.isBlank()) {
            return def;
        }
        String[] parts = raw.trim().split("[\\s,]+");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = Integer.parseInt(parts[i]);
        }
        return out;
    }
}
