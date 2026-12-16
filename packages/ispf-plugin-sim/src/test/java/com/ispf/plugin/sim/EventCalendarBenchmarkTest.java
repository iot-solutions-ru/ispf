package com.ispf.plugin.sim;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("benchmark")
class EventCalendarBenchmarkTest {

    @Test
    @Tag("benchmark")
    void reportCalendarThroughput() {
        EventCalendar cal = new EventCalendar();
        EventCalendar.Event ev = new EventCalendar.Event();
        int n = 2_000_000;
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            cal.schedule(i % 10_000L, EventKinds.ARRIVAL, i);
        }
        int polled = 0;
        while (cal.poll(ev)) {
            polled++;
        }
        long t1 = System.nanoTime();
        double seconds = (t1 - t0) / 1e9;
        double ops = (n + polled) / Math.max(1e-9, seconds);
        String cpu = "unknown";
        try (var lines = java.nio.file.Files.lines(java.nio.file.Path.of("/proc/cpuinfo"))) {
            cpu = lines.filter(l -> l.startsWith("model name"))
                    .map(l -> l.substring(l.indexOf(':') + 1).trim())
                    .findFirst()
                    .orElse(cpu);
        } catch (Exception ignored) {
        }
        System.out.printf(
                "ISPF Sim EventCalendar: %.0f schedule+poll ops/s (%d events) in %.3fs on %s (nproc=%d)%n",
                ops, n, seconds, cpu, Runtime.getRuntime().availableProcessors()
        );
        org.junit.jupiter.api.Assertions.assertEquals(n, polled);
    }
}
