package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class HistoricalSourceTest {

    @Test
    void allUnparseableRowsStillCountAsSkipped() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "hist-all-skip");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "50m", "tickResolutionMs", 60_000));
        List<Map<String, Object>> arrivals = new ArrayList<>();
        arrivals.add(Map.of("t", "10:30", "tons", 1));
        arrivals.add(Map.of("t", "bad", "tons", 2));
        List<Map<String, Object>> flow = new ArrayList<>();
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "src");
        src.put("block", "Source");
        src.put("agent", "Job");
        src.put("mode", "historical");
        src.put("arrivals", arrivals);
        src.put("next", "sink");
        flow.add(src);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults r = new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("arrivals", 0.0)).isEqualTo(0.0);
        assertThat(r.kpi().getOrDefault("historical.skipped", 0.0)).isEqualTo(2.0);
    }

    @Test
    void unparseableTimesAreCountedAsSkipped() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "hist-skip");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "100m", "tickResolutionMs", 60_000));
        List<Map<String, Object>> arrivals = new ArrayList<>();
        arrivals.add(Map.of("t", "10:30", "tons", 1)); // not supported → skipped
        arrivals.add(Map.of("t", 5, "tons", 2));
        List<Map<String, Object>> flow = new ArrayList<>();
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "src");
        src.put("block", "Source");
        src.put("agent", "Job");
        src.put("mode", "historical");
        src.put("arrivals", arrivals);
        src.put("next", "sink");
        flow.add(src);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults r = new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("arrivals", 0.0)).isEqualTo(1.0);
        assertThat(r.kpi().getOrDefault("historical.skipped", 0.0)).isEqualTo(1.0);
    }

    @Test
    void stringNumericTimesAreAccepted() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "hist-str");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "100m", "tickResolutionMs", 60_000));
        List<Map<String, Object>> arrivals = new ArrayList<>();
        arrivals.add(Map.of("t", "5", "tons", 10));
        arrivals.add(Map.of("minute", "15m", "tons", 20));
        arrivals.add(Map.of("time", "30", "tons", 30));
        List<Map<String, Object>> flow = new ArrayList<>();
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "src");
        src.put("block", "Source");
        src.put("agent", "Job");
        src.put("mode", "historical");
        src.put("arrivals", arrivals);
        src.put("next", "sink");
        flow.add(src);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults r = new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("arrivals", 0.0)).isEqualTo(3.0);
        assertThat(r.kpi().getOrDefault("departures", 0.0)).isEqualTo(3.0);
    }

    @Test
    void tableArrivalsCreateEntitiesAtAbsoluteTimesWithRowAttrs() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "hist-src");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "200m", "tickResolutionMs", 60_000));
        doc.put("agents", List.of(Map.of(
                "id", "Wagon",
                "defaults", Map.of("tons", 70.0, "kind", "gondola")
        )));
        List<Map<String, Object>> arrivals = new ArrayList<>();
        // Deliberately unsorted: attrs must follow original row index after time-sort.
        arrivals.add(Map.of("t", 90, "kind", "gondola"));
        arrivals.add(Map.of("t", 10, "tons", 65, "kind", "hopper"));
        arrivals.add(Map.of("t", 40, "tons", 80));
        List<Map<String, Object>> flow = new ArrayList<>();
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "src");
        src.put("block", "Source");
        src.put("agent", "Wagon");
        src.put("mode", "historical");
        src.put("arrivals", arrivals);
        src.put("zone", "rail");
        src.put("next", "sink");
        flow.add(src);
        flow.add(Map.of("id", "sink", "block", "Sink", "zone", "rail"));
        doc.put("flow", flow);

        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults r = model.run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("arrivals", 0.0)).isEqualTo(3.0);
        assertThat(r.kpi().getOrDefault("departures", 0.0)).isEqualTo(3.0);
        Object zt = r.entityStats().get("zoneTrace");
        assertThat(zt).isInstanceOf(List.class);
        assertThat((List<?>) zt).isNotEmpty();
        Object entities = r.entityStats().get("entities");
        assertThat(entities).isInstanceOf(List.class);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) entities;
        assertThat(rows).hasSize(3);
        // Row attrs override agent defaults where provided.
        assertThat(rows.getFirst().get("tons")).isIn(65, 65.0, "65");
    }

    @Test
    void customBlockSetsAttrsAndResourceTaskRuns() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "custom-rt");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "500m", "tickResolutionMs", 60_000));
        doc.put("resources", List.of(Map.of("id", "tractors", "capacity", 1)));
        doc.put("agents", List.of(Map.of("id", "PtoTractor", "defaults", Map.of("trailers", 0))));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "PtoTractor", "interarrival", 50, "next", "tag"));
        Map<String, Object> custom = new LinkedHashMap<>();
        custom.put("id", "tag");
        custom.put("block", "Custom");
        custom.put("set", Map.of("ptoMission", true));
        custom.put("onEnter", "true");
        custom.put("next", "task");
        flow.add(custom);
        Map<String, Object> task = new LinkedHashMap<>();
        task.put("id", "task");
        task.put("block", "ResourceTask");
        task.put("seize", List.of("tractors"));
        task.put("delay", 5);
        task.put("priority", "ptoMission == true ? 5 : 1");
        task.put("next", "sink");
        flow.add(task);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults r = model.run(7L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("departures", 0.0)).isGreaterThan(0.0);
        assertThat(r.entityStats().get("zoneTrace")).isInstanceOf(List.class);
    }
}
