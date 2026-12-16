package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class TransporterTrailerCapTest {

    @Test
    void transporterBatchesToTrailerCapacityBeforeMove() {
        int trailerCap = 3;
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "trailer-cap");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "2000m", "tickResolutionMs", 1_000));
        doc.put("networks", Map.of("road", Map.of(
                "nodes", List.of(
                        Map.of("id", "A", "x", 0, "y", 0),
                        Map.of("id", "B", "x", 100, "y", 0)
                ),
                "segments", List.of(
                        Map.of("id", "ab", "from", "A", "to", "B", "lengthM", 100, "speedMps", 10, "capacity", 4)
                )
        )));
        // Fast arrivals so the trailer batch fills quickly.
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "constant", "value", 1.0)
        ));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Truck", "interarrival", "dist.arr", "next", "haul"));
        flow.add(Map.of(
                "id", "haul",
                "block", "Transporter",
                "network", "road",
                "from", "A",
                "to", "B",
                "trailerCapacity", trailerCap,
                "next", "sink"
        ));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults r = model.run(3L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("arrivals", 0.0)).isGreaterThanOrEqualTo(trailerCap);
        // Only lead entities depart (batch of trailerCap → 1 departure).
        double arrivals = r.kpi().getOrDefault("arrivals", 0.0);
        double departures = r.kpi().getOrDefault("departures", 0.0);
        assertThat(departures).isGreaterThan(0);
        assertThat(departures * trailerCap).isLessThanOrEqualTo(arrivals + trailerCap);

        @SuppressWarnings("unchecked")
        Map<String, Integer> createdByType = (Map<String, Integer>) r.entityStats().get("createdByType");
        @SuppressWarnings("unchecked")
        Map<String, Integer> disposedByType = (Map<String, Integer>) r.entityStats().get("disposedByType");
        @SuppressWarnings("unchecked")
        Map<String, Integer> liveByType = (Map<String, Integer>) r.entityStats().get("liveByType");
        int created = createdByType.getOrDefault("Truck", 0);
        int disposed = disposedByType.getOrDefault("Truck", 0);
        int live = liveByType != null ? liveByType.getOrDefault("Truck", 0) : 0;
        // Incomplete trailer batch may remain live at horizon (< capacity).
        assertThat(disposed + live).isEqualTo(created);
        assertThat(live).isLessThan(trailerCap);
        // Departures ≈ floor(arrivals / trailerCap) for a long enough horizon with constant IA.
        assertThat(Math.abs(departures - Math.floor(arrivals / trailerCap))).isLessThanOrEqualTo(2.0);
    }

    @Test
    void transporterBatchSumsTonsOntoLead() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "trailer-tons");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "500m", "tickResolutionMs", 1_000));
        doc.put("networks", Map.of("road", Map.of(
                "nodes", List.of(Map.of("id", "A", "x", 0, "y", 0), Map.of("id", "B", "x", 50, "y", 0)),
                "segments", List.of(
                        Map.of("id", "ab", "from", "A", "to", "B", "lengthM", 50, "speedMps", 25, "capacity", 4)
                )
        )));
        doc.put("agents", Map.of("Truck", Map.of("defaults", Map.of("tons", 10))));
        doc.put("distributions", List.of(Map.of("id", "arr", "type", "constant", "value", 1.0)));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Truck", "interarrival", "dist.arr", "next", "haul"));
        flow.add(Map.of(
                "id", "haul",
                "block", "Transporter",
                "network", "road",
                "from", "A",
                "to", "B",
                "trailerCapacity", 3,
                "next", "sink"
        ));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults r = new SimModelCompiler().compile(doc).run(9L, Map.of(), Map.of(), new AtomicBoolean(false));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entities = (List<Map<String, Object>>) r.entityStats().get("entities");
        assertThat(entities).isNotEmpty();
        boolean sawSummed = entities.stream().anyMatch(row -> {
            Object tons = row.get("tons");
            return tons instanceof Number n && n.doubleValue() >= 30.0 - 1e-9;
        });
        assertThat(sawSummed).as("lead passport should carry summed tons (~30 for 3×10)").isTrue();
    }

    @Test
    void transporterBatchReleasesFollowerSeizeBeforeDispose() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "trailer-release");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "200m", "tickResolutionMs", 1_000));
        doc.put("resources", List.of(Map.of("id", "slots", "capacity", 3)));
        doc.put("networks", Map.of("road", Map.of(
                "nodes", List.of(Map.of("id", "A", "x", 0, "y", 0), Map.of("id", "B", "x", 40, "y", 0)),
                "segments", List.of(
                        Map.of("id", "ab", "from", "A", "to", "B", "lengthM", 40, "speedMps", 20, "capacity", 4)
                )
        )));
        doc.put("distributions", List.of(Map.of("id", "arr", "type", "constant", "value", 1.0)));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Truck", "interarrival", "dist.arr", "next", "seize"));
        flow.add(Map.of("id", "seize", "block", "Seize", "seize", List.of("slots"), "next", "haul"));
        flow.add(Map.of(
                "id", "haul",
                "block", "Transporter",
                "network", "road",
                "from", "A",
                "to", "B",
                "trailerCapacity", 3,
                "next", "sink"
        ));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults r = new SimModelCompiler().compile(doc).run(4L, Map.of(), Map.of(), new AtomicBoolean(false));
        // If followers leaked slots, util would stick near 1 and departures stall; require progress.
        assertThat(r.kpi().getOrDefault("departures", 0.0)).isGreaterThan(0);
        double util = r.kpi().getOrDefault("util.slots", 1.0);
        assertThat(util).as("slots must be released when followers are absorbed").isLessThan(1.0);
    }

    @Test
    void trailerAttrAboveCapacityIsClamped() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "trailer-clamp");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "500m", "tickResolutionMs", 1_000));
        doc.put("networks", Map.of("road", Map.of(
                "nodes", List.of(Map.of("id", "A", "x", 0, "y", 0), Map.of("id", "B", "x", 50, "y", 0)),
                "segments", List.of(
                        Map.of("id", "ab", "from", "A", "to", "B", "lengthM", 50, "speedMps", 25, "capacity", 2)
                )
        )));
        doc.put("agents", Map.of("Truck", Map.of("defaults", Map.of("trailers", 9))));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Truck", "interarrival", 5, "next", "haul"));
        flow.add(Map.of(
                "id", "haul",
                "block", "Transporter",
                "network", "road",
                "from", "A",
                "to", "B",
                "trailerCapacity", 2,
                "next", "sink"
        ));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        // Even with trailers=9 default, batching still requires 2 physical entities; run must complete.
        SimResults r = new SimModelCompiler().compile(doc).run(5L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("departures", 0.0)).isGreaterThan(0);
        // No agent tons → lead must not get tons=0 (Store would then treat the batch as weightless).
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entities = (List<Map<String, Object>>) r.entityStats().get("entities");
        assertThat(entities).isNotEmpty();
        assertThat(entities.stream().noneMatch(row ->
                row.get("tons") instanceof Number n && n.doubleValue() == 0.0
        )).as("absent cargo must stay absent, not become 0").isTrue();
    }
}
