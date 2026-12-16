package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class CalendarGatingTest {

    @Test
    void closedSourceWindowCreatesNoEntitiesUntilOpen() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "cal-gate");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "40m", "tickResolutionMs", 60_000));
        // Open only from minute 20..40 within a 60m period.
        doc.put("calendars", Map.of(
                "shift", Map.of(
                        "periodMinutes", 60,
                        "windows", List.of(Map.of("start", "20m", "end", "40m"))
                )
        ));
        List<Map<String, Object>> flow = new ArrayList<>();
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "src");
        src.put("block", "Source");
        src.put("agent", "Job");
        src.put("interarrival", 5);
        src.put("calendar", "shift");
        src.put("next", "sink");
        flow.add(src);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults r = new SimModelCompiler().compile(doc).run(7L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("arrivals", 0.0)).isGreaterThan(0.0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> zone = (List<Map<String, Object>>) r.entityStats().get("zoneTrace");
        assertThat(zone).isNotEmpty();
        long firstCreate = zone.stream()
                .filter(row -> "create".equals(row.get("action")))
                .mapToLong(row -> ((Number) row.get("t")).longValue())
                .min()
                .orElse(-1L);
        // ticksPerMinute=1 ⇒ first create at/after open window start (20).
        assertThat(firstCreate).isGreaterThanOrEqualTo(20L);
    }
}
