package com.ispf.plugin.sim.model;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.SimResults;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class NmtpModelCompileTest {

    @Test
    void compilesAndRunsNmtpExample() throws Exception {
        Path path = Path.of("../../examples/nmtp-sim/sim-model.json").toAbsolutePath().normalize();
        if (!Files.exists(path)) {
            path = Path.of("examples/nmtp-sim/sim-model.json").toAbsolutePath().normalize();
        }
        assertThat(path).as("NMTP example model").exists();
        @SuppressWarnings("unchecked")
        Map<String, Object> doc = new ObjectMapper().readValue(Files.readString(path), Map.class);
        // shorten horizon for unit test
        @SuppressWarnings("unchecked")
        Map<String, Object> time = (Map<String, Object>) doc.get("time");
        time.put("horizon", "4h");
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults results = model.run(11L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(results.eventsProcessed()).isGreaterThan(10);
        assertThat(results.kpi().getOrDefault("arrivals", 0.0)).isGreaterThan(0);
    }
}
