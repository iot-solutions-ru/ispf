package com.ispf.plugin.sim.network;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class MoveToTest {

    @Test
    void moveToAndTransporterReachSink() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "move-demo");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "500m", "tickResolutionMs", 1000));
        doc.put("networks", Map.of("road", Map.of(
                "nodes", List.of(
                        Map.of("id", "A", "x", 0, "y", 0),
                        Map.of("id", "B", "x", 100, "y", 0),
                        Map.of("id", "C", "x", 200, "y", 0)
                ),
                "segments", List.of(
                        Map.of("id", "ab", "from", "A", "to", "B", "lengthM", 100, "speedMps", 10, "capacity", 2),
                        Map.of("id", "bc", "from", "B", "to", "C", "lengthM", 100, "speedMps", 10, "capacity", 2)
                )
        )));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Truck", "interarrival", 30, "next", "gate"));
        flow.add(Map.of("id", "gate", "block", "Delay", "delay", 1, "next", "haul"));
        flow.add(Map.of(
                "id", "haul",
                "block", "Transporter",
                "network", "road",
                "from", "A",
                "to", "C",
                "trailerCapacity", 3,
                "next", "sink"
        ));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults r = model.run(9L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("departures", 0.0)).isGreaterThan(0);
        assertThat(r.zoneTrace()).isNotEmpty();
    }
}
