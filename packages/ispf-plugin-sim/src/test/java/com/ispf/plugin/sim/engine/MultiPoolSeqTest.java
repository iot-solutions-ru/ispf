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
 * Multi-resource resume must not transplant FIFO seq from pool A into pool B.
 * Smoke: model with two unit pools finishes without deadlock under contention.
 */
class MultiPoolSeqTest {

    @Test
    void twoPoolServiceCompletesUnderContention() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "two-pool");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "200m", "tickResolutionMs", 60_000));
        doc.put("resources", List.of(
                Map.of("id", "crane", "capacity", 1),
                Map.of("id", "crew", "capacity", 1)
        ));
        List<Map<String, Object>> flow = new ArrayList<>();
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "src");
        src.put("block", "Source");
        src.put("agent", "Job");
        src.put("interarrival", 2);
        src.put("next", "task");
        flow.add(src);
        Map<String, Object> task = new LinkedHashMap<>();
        task.put("id", "task");
        task.put("block", "Service");
        task.put("seize", List.of("crane", "crew"));
        task.put("delay", 5);
        task.put("next", "sink");
        flow.add(task);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults r = new SimModelCompiler().compile(doc).run(11L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("departures", 0.0)).isGreaterThan(0.0);
        assertThat(r.kpi().getOrDefault("arrivals", 0.0)).isGreaterThan(0.0);
    }
}
