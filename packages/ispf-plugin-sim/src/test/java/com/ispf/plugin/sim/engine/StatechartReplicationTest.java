package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class StatechartReplicationTest {

    @Test
    void statechartBindsToAgentAndStepsOnDeliverMessage() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "abm-bind");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "60m"));
        doc.put("statecharts", Map.of(
                "agentLife", Map.of(
                        "initial", "idle",
                        "states", Map.of("idle", Map.of(), "busy", Map.of(), "done", Map.of()),
                        "transitions", List.of(
                                Map.of("from", "idle", "to", "busy", "message", "start"),
                                Map.of("from", "busy", "to", "done", "message", "finish")
                        )
                )
        ));
        doc.put("agents", List.of(Map.of("id", "Worker", "statechart", "agentLife")));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of(
                "id", "src",
                "block", "Source",
                "agent", "Worker",
                "interarrival", 5,
                "next", "kick"
        ));
        Map<String, Object> kick = new LinkedHashMap<>();
        kick.put("id", "kick");
        kick.put("block", "Delay");
        kick.put("delay", 1);
        kick.put("deliverMessage", "start");
        kick.put("next", "wrap");
        flow.add(kick);
        Map<String, Object> wrap = new LinkedHashMap<>();
        wrap.put("id", "wrap");
        wrap.put("block", "Delay");
        wrap.put("delay", 1);
        wrap.put("deliverMessage", "finish");
        wrap.put("next", "sink");
        flow.add(wrap);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        CompiledSimModel model = new SimModelCompiler().compile(doc);
        assertThat(model.statecharts()).containsKey("agentLife");
        assertThat(model.agentStatecharts()).containsEntry("Worker", "agentLife");

        SimResults results = model.run(7L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(results.kpi().getOrDefault("arrivals", 0.0)).isGreaterThan(0);
        assertThat(results.kpi().getOrDefault("statechart.transitions", 0.0)).isGreaterThanOrEqualTo(2.0);
        assertThat(results.entityStats().get("entities")).isInstanceOf(List.class);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> passports = (List<Map<String, Object>>) results.entityStats().get("entities");
        assertThat(passports).isNotEmpty();
    }

    @Test
    void holdRecheckDoesNotRedeliverStatechartMessage() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "hold-redeliver");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "30m"));
        doc.put("calendars", Map.of(
                "late", Map.of("openMinute", 10, "closeMinute", 60)
        ));
        doc.put("statecharts", Map.of(
                "life", Map.of(
                        "initial", "idle",
                        "states", Map.of("idle", Map.of(), "armed", Map.of(), "done", Map.of()),
                        "transitions", List.of(
                                Map.of("from", "idle", "to", "armed", "message", "arm"),
                                Map.of("from", "armed", "to", "done", "message", "arm")
                        )
                )
        ));
        doc.put("agents", List.of(Map.of("id", "Worker", "statechart", "life")));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of(
                "id", "src",
                "block", "Source",
                "agent", "Worker",
                "interarrival", 100,
                "next", "gate"
        ));
        Map<String, Object> gate = new LinkedHashMap<>();
        gate.put("id", "gate");
        gate.put("block", "Hold");
        gate.put("calendar", "late");
        gate.put("deliverMessage", "arm");
        gate.put("next", "sink");
        flow.add(gate);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults results = model.run(5L, Map.of(), Map.of(), new AtomicBoolean(false));
        // First true enter delivers "arm" once (idle→armed). HOLD_CHECK rechecks must not deliver again
        // (armed→done), so transitions stay at 1 per entity that reached the Hold.
        double transitions = results.kpi().getOrDefault("statechart.transitions", 0.0);
        double arrivals = results.kpi().getOrDefault("arrivals", 0.0);
        assertThat(arrivals).isGreaterThan(0);
        assertThat(transitions).isEqualTo(arrivals);
    }

    @Test
    void moveToEmitsPoseTraceAndAnimationFrames() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "pose-demo");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "200m", "tickResolutionMs", 1000));
        doc.put("outputs", Map.of("poseTrace", true));
        doc.put("networks", Map.of("road", Map.of(
                "nodes", List.of(
                        Map.of("id", "A", "x", 0, "y", 0),
                        Map.of("id", "B", "x", 50, "y", 0)
                ),
                "segments", List.of(
                        Map.of("id", "ab", "from", "A", "to", "B", "lengthM", 50, "speedMps", 10, "capacity", 1)
                )
        )));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Truck", "interarrival", 100, "next", "haul"));
        flow.add(Map.of(
                "id", "haul",
                "block", "MoveTo",
                "network", "road",
                "from", "A",
                "to", "B",
                "next", "sink"
        ));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults results = model.run(3L, Map.of(), Map.of(), new AtomicBoolean(false));
        Object pose = results.entityStats().get("poseTrace");
        assertThat(pose).isInstanceOf(List.class);
        assertThat((List<?>) pose).isNotEmpty();
        Object frames = results.entityStats().get("animationFrames");
        assertThat(frames).isInstanceOf(List.class);
        assertThat((List<?>) frames).isNotEmpty();
    }
}
