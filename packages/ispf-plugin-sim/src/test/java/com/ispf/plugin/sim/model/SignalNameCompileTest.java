package com.ispf.plugin.sim.model;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SignalNameCompileTest {

    @Test
    void displayNameOnNonWaitBlocksIsNotASignalChannel() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "sig-scope");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "10m", "tickResolutionMs", 60_000));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "name", "should-not-be-signal", "next", "svc"),
                Map.of("id", "svc", "block", "Delay", "name", "also-not-signal", "delay", 1, "next", "sink"),
                Map.of("id", "sink", "block", "Sink", "name", "sink-display")
        ));
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        for (CompiledSimModel.BlockDef b : model.blocks()) {
            assertThat(b.signalName())
                    .as("block %s type=%s must not inherit display name as signal", b.id(), b.type())
                    .isNull();
        }
    }

    @Test
    void waitAndSignalUseSharedDefaultWhenUnnamed() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "sig-pair");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "10m", "tickResolutionMs", 60_000));
        doc.put("flow", List.of(
                Map.of("id", "w", "block", "Wait"),
                Map.of("id", "s", "block", "Signal")
        ));
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        assertThat(model.blocks().get(0).signalName()).isEqualTo("default");
        assertThat(model.blocks().get(1).signalName()).isEqualTo("default");
    }
}
