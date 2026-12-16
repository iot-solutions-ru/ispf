package com.ispf.plugin.sim.model;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.SimResults;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** E4 library templates under examples/sim-libraries (sim-model.json per folder) must compile and smoke-run. */
class SimLibraryTemplatesCompileTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(strings = {"rail", "road", "pto-crane", "warehouse-stack", "berth-ship", "pedestrian"})
    void templateCompilesAndRunsShortHorizon(String slug) throws Exception {
        Path path = resolve("examples/sim-libraries/" + slug + "/sim-model.json");
        assertThat(path).as("library template %s", slug).exists();
        @SuppressWarnings("unchecked")
        Map<String, Object> doc = MAPPER.readValue(Files.readString(path), Map.class);
        shortenHorizon(doc);
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults results = model.run(20261216L + slug.hashCode(), Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(results.eventsProcessed()).as("%s events", slug).isGreaterThan(0);
    }

    @SuppressWarnings("unchecked")
    private static void shortenHorizon(Map<String, Object> doc) {
        Object timeObj = doc.get("time");
        if (timeObj instanceof Map<?, ?> time) {
            ((Map<String, Object>) time).put("horizon", "2h");
        }
    }

    private static Path resolve(String relative) {
        Path path = Path.of("../../" + relative).toAbsolutePath().normalize();
        if (!Files.exists(path)) {
            path = Path.of(relative).toAbsolutePath().normalize();
        }
        return path;
    }
}