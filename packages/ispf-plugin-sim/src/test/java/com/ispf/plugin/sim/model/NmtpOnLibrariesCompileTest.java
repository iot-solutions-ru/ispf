package com.ispf.plugin.sim.model;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.SimResults;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** Slim E4 composition under examples/nmtp-sim/nmtp-on-libraries. */
class NmtpOnLibrariesCompileTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void slimModelExpandsCompilesAndDeparts() throws Exception {
        Path path = resolve("examples/nmtp-sim/nmtp-on-libraries/sim-model.json");
        assertThat(path).exists();
        @SuppressWarnings("unchecked")
        Map<String, Object> doc = MAPPER.readValue(Files.readString(path), Map.class);

        SimModelCompiler compiler = new SimModelCompiler();
        Map<String, Object> expanded = compiler.expandProviders(doc);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> flow = (List<Map<String, Object>>) expanded.get("flow");
        assertThat(flow).as("authored macros expand to DES blocks").hasSizeGreaterThan(5);
        assertThat(flow).noneMatch(b -> String.valueOf(b.get("block")).startsWith("Lib"));
        assertThat(new SimModelValidator().validate(expanded)).isEmpty();

        // Honesty anchor vs full NMTP (42) — slim expanded size stays well below.
        assertThat(flow.size()).as("expanded slim size").isLessThan(42);
        assertThat(flow.size()).as("expanded slim size vs six-library sum").isLessThanOrEqualTo(37);

        CompiledSimModel model = compiler.compile(doc);
        SimResults results = model.run(20261216L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(results.kpi().getOrDefault("departures", 0.0)).isGreaterThan(0.0);
    }

    private static Path resolve(String relative) {
        Path path = Path.of("../../" + relative).toAbsolutePath().normalize();
        if (!Files.exists(path)) {
            path = Path.of(relative).toAbsolutePath().normalize();
        }
        return path;
    }
}
