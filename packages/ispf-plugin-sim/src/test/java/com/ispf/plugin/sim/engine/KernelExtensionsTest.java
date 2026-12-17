package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import com.ispf.plugin.sim.resource.ResourcePool;
import com.ispf.plugin.sim.twin.RollingHorizonPlan;
import com.ispf.plugin.sim.twin.RollingHorizonRunner;
import com.ispf.plugin.sim.twin.RollingHorizonWindow;
import com.ispf.plugin.sim.twin.WarmStartState;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class KernelExtensionsTest {

    private final SimModelCompiler compiler = new SimModelCompiler();

    @Test
    void zeroCapacityUtilizationIsZero() {
        ResourcePool pool = new ResourcePool("cranes", 0);
        assertThat(pool.utilization(100)).isZero();
        Map<String, Object> doc = base("zero-cap", "30m");
        doc.put("resources", List.of(Map.of("id", "cranes", "capacity", 0)));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "agent", "Job", "interarrival", 1, "next", "svc"),
                Map.of("id", "svc", "block", "Service", "seize", List.of("cranes"), "delay", 1, "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        SimResults results = run(doc, 1);
        assertThat(results.kpi().get("util.cranes")).isEqualTo(0.0);
        assertThat(Double.isFinite(results.kpi().get("util.cranes"))).isTrue();
    }

    @Test
    void namedUnitsAreAssignedAndReportMotorHours() {
        Map<String, Object> doc = base("named", "40m");
        doc.put("resources", List.of(Map.of(
                "id", "cranes",
                "capacity", 1,
                "units", List.of(
                        Map.of("id", "c1", "model", "M-1", "type", "crane", "x", 1, "y", 2,
                                "crew", "crew-a", "attachmentCapacity", 2, "attachments", List.of("hook")),
                        Map.of("id", "c2", "model", "M-2", "type", "crane", "crew", "crew-b")
                )
        )));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "agent", "Job", "interarrival", 5, "next", "svc"),
                Map.of("id", "svc", "block", "Service", "seize", List.of("cranes"), "delay", 2, "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        SimResults results = run(doc, 2);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> units = (List<Map<String, Object>>) results.entityStats().get("resourceUnits");
        assertThat(units).extracting(row -> row.get("id")).contains("c1");
        assertThat(units.stream().filter(row -> "c1".equals(row.get("id")))
                .mapToDouble(row -> ((Number) row.get("motorHours")).doubleValue()).sum()).isGreaterThan(0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> passports = (List<Map<String, Object>>) results.entityStats().get("entities");
        assertThat(passports.stream().anyMatch(row -> String.valueOf(row.get("unitIds")).contains("c1"))).isTrue();
    }

    @Test
    void holdWakesAtCalendarOpenInsteadOfPolling() {
        Map<String, Object> doc = base("hold-wake", "80m");
        doc.put("calendars", Map.of("gate", Map.of(
                "periodMinutes", 1440,
                "windows", List.of(Map.of("start", "40m", "end", "80m"))
        )));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "agent", "Job", "mode", "historical",
                        "arrivals", List.of(Map.of("t", 1)), "next", "hold"),
                Map.of("id", "hold", "block", "Hold", "calendar", "gate", "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        SimResults results = run(doc, 1);
        assertThat(results.kpi().get("departures")).isGreaterThan(0);
        assertThat(results.eventsProcessed()).isLessThan(30);
    }

    @Test
    void storeWaiterWakesWhenCapacityFrees() {
        Map<String, Object> doc = base("store-wake", "2m");
        doc.put("time", Map.of("unit", "min", "horizon", "0.5m", "tickResolutionMs", 1_000));
        doc.put("agents", Map.of(
                "Cargo", Map.of("defaults", Map.of("tons", 10)),
                "Picker", Map.of("defaults", Map.of("tons", 10))
        ));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "in", "block", "Source", "agent", "Cargo", "mode", "historical",
                "arrivals", List.of(Map.of("t", 0), Map.of("t", 0.05)), "next", "put"));
        flow.add(Map.of("id", "put", "block", "Store", "storeId", "bin", "capacityTons", 10, "next", "sink"));
        flow.add(Map.of("id", "out", "block", "Source", "agent", "Picker", "mode", "historical",
                "arrivals", List.of(Map.of("t", 0.1)), "next", "take"));
        flow.add(Map.of("id", "take", "block", "Retrieve", "storeId", "bin", "next", "sink"));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);
        SimResults results = run(doc, 1);
        assertThat(results.kpi().get("departures")).isGreaterThanOrEqualTo(3);
    }

    @Test
    void busySegmentWakesOnLeave() {
        Map<String, Object> doc = base("seg", "1m");
        doc.put("time", Map.of("unit", "min", "horizon", "1m", "tickResolutionMs", 1_000));
        doc.put("networks", Map.of("road", Map.of(
                "nodes", List.of(Map.of("id", "A", "x", 0, "y", 0), Map.of("id", "B", "x", 40, "y", 0)),
                "segments", List.of(Map.of("id", "ab", "from", "A", "to", "B", "lengthM", 40, "speedMps", 10, "capacity", 1))
        )));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "agent", "Job", "mode", "historical",
                        "arrivals", List.of(Map.of("t", 0), Map.of("t", 0.02)), "next", "move"),
                Map.of("id", "move", "block", "MoveTo", "network", "road", "from", "A", "to", "B", "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        SimResults results = run(doc, 1);
        assertThat(results.kpi().get("departures")).isGreaterThanOrEqualTo(2);
        @SuppressWarnings("unchecked")
        Map<String, Object> observations = (Map<String, Object>) results.statistics().get("observations");
        @SuppressWarnings("unchecked")
        Map<String, Object> sojourn = (Map<String, Object>) observations.get("sojourn");
        assertThat(((Number) sojourn.get("max")).doubleValue()).isLessThan(0.2);
    }

    @Test
    void transporterTimeoutFlushesPartialBatchAndKeepsMembers() {
        Map<String, Object> doc = base("batch-timeout", "40m");
        doc.put("networks", Map.of("road", Map.of(
                "nodes", List.of(Map.of("id", "A", "x", 0, "y", 0), Map.of("id", "B", "x", 10, "y", 0)),
                "segments", List.of(Map.of("id", "ab", "from", "A", "to", "B", "lengthM", 10, "speedMps", 10, "capacity", 4))
        )));
        doc.put("agents", Map.of("Job", Map.of("defaults", Map.of("tons", 4))));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "agent", "Job", "mode", "historical",
                        "arrivals", List.of(Map.of("t", 0)), "next", "haul"),
                Map.of("id", "haul", "block", "Transporter", "network", "road", "from", "A", "to", "B",
                        "trailerCapacity", 3, "batchTimeoutMinutes", 5, "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        SimResults results = run(doc, 1);
        assertThat(results.kpi().get("departures")).isGreaterThan(0);
    }

    @Test
    void weatherZoneGatesOnlyThatZone() {
        Map<String, Object> doc = base("wx", "130m");
        doc.put("weather", Map.of(
                "stepMinutes", 60,
                "zones", Map.of(
                        "berth", Map.of(
                                "states", List.of("storm", "clear"),
                                "start", "storm",
                                "transition", List.of(List.of(0, 1), List.of(0, 1))
                        ),
                        "yard", Map.of(
                                "states", List.of("clear", "storm"),
                                "start", "clear",
                                "transition", List.of(List.of(1, 0), List.of(1, 0))
                        )
                )
        ));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "agent", "Job", "mode", "historical",
                        "arrivals", List.of(Map.of("t", 1)), "next", "hold"),
                Map.of("id", "hold", "block", "Hold", "weather", "clear", "weatherZone", "berth", "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        SimResults results = run(doc, 1);
        assertThat(results.kpi().get("departures")).isGreaterThan(0);
        @SuppressWarnings("unchecked")
        Map<String, String> zones = (Map<String, String>) results.entityStats().get("weather.zones");
        assertThat(zones.get("berth")).isEqualTo("clear");
        assertThat(zones.get("yard")).isEqualTo("clear");
    }

    @Test
    void repeatCalendarHonoursCountParameter() {
        Map<String, Object> doc = base("repeat", "1440m");
        doc.put("parameters", List.of(Map.of("name", "windows", "default", 4)));
        doc.put("calendars", Map.of("shunt", Map.of(
                "periodMinutes", 1440,
                "repeat", Map.of("count", "param.windows", "length", "120m")
        )));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "agent", "Job", "interarrival", 30, "calendar", "shunt", "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        SimResults open = compiler.compile(doc).run(1L, Map.of("windows", 6.0), Map.of(), new AtomicBoolean());
        SimResults tight = compiler.compile(doc).run(1L, Map.of("windows", 1.0), Map.of(), new AtomicBoolean());
        assertThat(open.kpi().get("departures")).isGreaterThan(tight.kpi().get("departures"));
    }

    @Test
    void rollingWindowCarriesInProcessEntityOnAlignedClock() {
        Map<String, Object> doc = base("carry", "200m");
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "agent", "Job", "mode", "historical",
                        "arrivals", List.of(Map.of("t", 0)), "next", "wait"),
                Map.of("id", "wait", "block", "Delay", "delay", 100, "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        CompiledSimModel model = compiler.compile(doc);
        RollingHorizonPlan plan = new RollingHorizonPlan(3L, 1L, List.of(
                new RollingHorizonWindow(0, 10),
                new RollingHorizonWindow(10, 120)
        ));
        List<RollingHorizonRunner.WindowRunResult> runs =
                new RollingHorizonRunner(model, true).run(plan, null, new AtomicBoolean());
        assertThat(runs.get(0).results().kpi().getOrDefault("departures", 0.0)).isEqualTo(0.0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> carried =
                (List<Map<String, Object>>) runs.get(0).results().entityStats().get("inProcess");
        assertThat(carried).isNotEmpty();
        assertThat(((Number) carried.getFirst().get("remainingMinutes")).doubleValue()).isCloseTo(90.0, within(5.0));
        assertThat(runs.get(1).results().kpi().getOrDefault("departures", 0.0)).isGreaterThan(0);
        WarmStartState state = WarmStartState.fromResults(runs.get(0).results());
        assertThat(state.initState()).containsKey("inProcess");
    }

    @Test
    void celDelayUsesEntityTonsAndParam() {
        Map<String, Object> doc = base("cel-delay", "2000m");
        doc.put("parameters", List.of(Map.of("name", "rate_port", "default", 130)));
        doc.put("agents", Map.of("Ship", Map.of("defaults", Map.of("tons", 1300))));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "agent", "Ship", "mode", "historical",
                        "arrivals", List.of(Map.of("t", 0, "tons", 1300)), "next", "wait"),
                Map.of("id", "wait", "block", "Delay", "delay", "tons / rate_port * 60.0", "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        SimResults results = run(doc, 1);
        @SuppressWarnings("unchecked")
        Map<String, Object> observations = (Map<String, Object>) results.statistics().get("observations");
        @SuppressWarnings("unchecked")
        Map<String, Object> sojourn = (Map<String, Object>) observations.get("sojourn");
        assertThat(((Number) sojourn.get("mean")).doubleValue()).isGreaterThan(100);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> base(String id, String horizon) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", id);
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", horizon, "tickResolutionMs", 60_000));
        return doc;
    }

    private SimResults run(Map<String, Object> doc, long seed) {
        return compiler.compile(doc).run(seed, Map.of(), Map.of(), new AtomicBoolean());
    }
}
