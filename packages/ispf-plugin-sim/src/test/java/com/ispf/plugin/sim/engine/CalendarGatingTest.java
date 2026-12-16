package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import com.ispf.plugin.sim.resource.ShiftCalendar;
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

    @Test
    void nextOpenTickScansPeriodWindows() {
        ShiftCalendar cal = new ShiftCalendar("shifts-2x12", 24 * 60);
        cal.addWindow(0, 12 * 60);
        cal.addWindow(12 * 60, 24 * 60);
        assertThat(cal.nextOpenTick(100)).isEqualTo(100); // already open
        ShiftCalendar nightOnly = new ShiftCalendar("night", 24 * 60);
        nightOnly.addWindow(18 * 60, 24 * 60);
        assertThat(nightOnly.isOpen(10 * 60)).isFalse();
        assertThat(nightOnly.nextOpenTick(10 * 60)).isEqualTo(18 * 60);
        assertThat(nightOnly.nextOpenTick(20 * 60)).isEqualTo(20 * 60);
        // At period boundary (closed) → next period's window start
        assertThat(nightOnly.nextOpenTick(24 * 60)).isEqualTo(18 * 60 + 24 * 60);
    }

    @Test
    void resourceCalendarBlocksSeizeUntilOpen() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "res-cal");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "60m", "tickResolutionMs", 60_000));
        doc.put("calendars", Map.of(
                "shifts-2x12", Map.of(
                        "periodMinutes", 60,
                        "windows", List.of(Map.of("start", "30m", "end", "60m"))
                )
        ));
        doc.put("resources", List.of(Map.of(
                "id", "crane", "kind", "pool", "capacity", 1, "calendar", "shifts-2x12"
        )));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "constant", "value", 5),
                Map.of("id", "svc", "type", "constant", "value", 2)
        ));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Job", "interarrival", "dist.arr", "next", "svc"));
        flow.add(Map.of("id", "svc", "block", "Service", "seize", List.of("crane"), "delay", "dist.svc", "next", "sink"));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults r = new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("departures", 0.0)).isGreaterThan(0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> zone = (List<Map<String, Object>>) r.entityStats().get("zoneTrace");
        long firstSink = zone.stream()
                .filter(row -> "sink".equals(row.get("action")))
                .mapToLong(row -> ((Number) row.get("t")).longValue())
                .min()
                .orElse(-1L);
        assertThat(firstSink).isGreaterThanOrEqualTo(30L);
    }
}
