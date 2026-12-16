package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Horizon passport flush must not release pools / grant waiters after the horizon
 * (that would inflate {@code queueWait} observations and empty live/queue summaries).
 */
class HorizonFlushQueueStatsTest {

    @Test
    void flushDoesNotGrantWaitersOrClearHorizonQueueStats() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "horizon-flush-queue");
        doc.put("version", "1.0.0");
        // Three historical arrivals at t=0 into a single server with long delay →
        // one in service, two queued when horizon hits before END_SERVICE.
        doc.put("time", Map.of("unit", "min", "horizon", "5m", "tickResolutionMs", 60_000));
        doc.put("distributions", List.of(Map.of("id", "svc", "type", "constant", "value", 100.0)));
        doc.put("resources", List.of(Map.of("id", "servers", "capacity", 1)));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of(
                "id", "src",
                "block", "Source",
                "agent", "Job",
                "mode", "table",
                "arrivals", List.of(Map.of("t", 0), Map.of("t", 0), Map.of("t", 0)),
                "next", "svc"
        ));
        flow.add(Map.of("id", "svc", "block", "Service", "seize", List.of("servers"),
                "delay", "dist.svc", "next", "sink"));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);
        doc.put("outputs", Map.of("zoneTrace", false, "kpi", List.of("queueWait.mean", "queueWait.count")));

        SimResults r = new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));

        @SuppressWarnings("unchecked")
        Map<String, Number> live = (Map<String, Number>) r.entityStats().get("liveByType");
        assertThat(live.getOrDefault("Job", 0).intValue())
                .as("liveByType must reflect leftovers at horizon (flush does not erase summary)")
                .isEqualTo(3);

        Number queue = (Number) r.entityStats().get("resource.servers.queue");
        assertThat(queue.doubleValue())
                .as("resource queue length at horizon (2 waiters; 1 holding the server)")
                .isEqualTo(2.0);

        double waitCount = r.kpi().getOrDefault("queueWait.count", 0.0);
        assertThat(waitCount)
                .as("flush must not observeQueueWait via grantWaiters (only the seizing entity observes)")
                .isLessThanOrEqualTo(1.0);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> passports = (List<Map<String, Object>>) r.entityStats().get("entities");
        long flushed = passports.stream().filter(row -> "horizon_flush".equals(row.get("disposition"))).count();
        assertThat(flushed).as("all three Jobs get horizon_flush passports").isEqualTo(3);

        // Flush timed at model horizon (5 min), not last event tick.
        for (Map<String, Object> row : passports) {
            if ("horizon_flush".equals(row.get("disposition"))) {
                assertThat(((Number) row.get("departTick")).longValue())
                        .as("horizon_flush departTick is model horizon")
                        .isEqualTo(5L);
                assertThat(((Number) row.get("sojournMin")).doubleValue())
                        .as("sojournMin uses horizon tick")
                        .isEqualTo(5.0);
            }
        }
    }
}
