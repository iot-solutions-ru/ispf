package com.ispf.plugin.sim.model;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.plugin.sim.sd.CompiledSystemDynamics;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class SimSdAbmCouplingTest {

    private static final SimModelValidator VALIDATOR = new SimModelValidator();

    @Test
    void stateTransitionCouplingAppliesDeltaPerTransition() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "sd-abm-coupling");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "40m", "tickResolutionMs", 60_000));
        doc.put("statecharts", Map.of(
                "life", Map.of(
                        "initial", "idle",
                        "states", Map.of("idle", Map.of(), "busy", Map.of(), "done", Map.of()),
                        "transitions", List.of(
                                Map.of("from", "idle", "to", "busy", "message", "start"),
                                Map.of("from", "busy", "to", "done", "message", "finish")
                        )
                )
        ));
        doc.put("agents", List.of(Map.of("id", "Worker", "statechart", "life")));
        doc.put("systemDynamics", Map.of(
                "stepMinutes", 1.0,
                "integrator", "euler",
                "stocks", List.of(Map.of("id", "tokens", "initial", 100)),
                "flows", List.of(),
                "desCoupling", Map.of("onStateTransition", Map.of("tokens", -1.0))
        ));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of(
                "id", "src",
                "block", "Source",
                "agent", "Worker",
                "interarrival", 20,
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

        assertThat(VALIDATOR.validate(doc)).isEmpty();
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        assertThat(model.systemDynamics().hasOnStateTransitionCoupling()).isTrue();
        assertThat(model.systemDynamics().onStateTransitionDeltas()).containsEntry("tokens", -1.0);
        assertThat(model.systemDynamics().integratorKind())
                .isEqualTo(CompiledSystemDynamics.IntegratorKind.EULER);

        SimResults results = model.run(3L, Map.of(), Map.of(), new AtomicBoolean(false));
        double transitions = results.kpi().getOrDefault("statechart.transitions", 0.0);
        assertThat(transitions).isGreaterThanOrEqualTo(2.0);
        assertThat(results.kpi().get("sd.tokens"))
                .as("each statechart transition subtracts 1 from tokens; no continuous flows")
                .isCloseTo(100.0 - transitions, within(1e-9));
    }
}
