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

/**
 * E4 composition under examples/nmtp-sim/nmtp-on-libraries.
 * Asserts real macro expansion stays within −40% of full NMTP (42 → ≤25).
 */
class NmtpOnLibrariesCompileTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** Full customer-scale NMTP flow size (examples/nmtp-sim/sim-model.json). */
    private static final int FULL_NMTP_FLOW = 42;
    /** −40% budget: expanded DES blocks must be ≤ 0.6 × baseline. */
    private static final int MAX_EXPANDED = (int) Math.floor(FULL_NMTP_FLOW * 0.6);

    @Test
    void composedModelExpandsWithinFortyPercentBudgetAndDeparts() throws Exception {
        Path path = resolve("examples/nmtp-sim/nmtp-on-libraries/sim-model.json");
        assertThat(path).exists();
        @SuppressWarnings("unchecked")
        Map<String, Object> doc = MAPPER.readValue(Files.readString(path), Map.class);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> authored = (List<Map<String, Object>>) doc.get("flow");
        assertThat(authored).as("authored macros").hasSizeGreaterThanOrEqualTo(3);
        assertThat(authored).anyMatch(b -> "LibNmtpExportSpine".equals(String.valueOf(b.get("block"))));

        SimModelCompiler compiler = new SimModelCompiler();
        Map<String, Object> expanded = compiler.expandProviders(doc);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> flow = (List<Map<String, Object>>) expanded.get("flow");
        assertThat(flow).as("authored macros expand to DES blocks").hasSizeGreaterThan(authored.size());
        assertThat(flow).noneMatch(b -> String.valueOf(b.get("block")).startsWith("Lib"));
        assertThat(new SimModelValidator().validate(expanded)).isEmpty();

        int expandedSize = flow.size();
        // Honesty: measured size must satisfy −40% vs full NMTP (42), i.e. ≤ 25.
        assertThat(expandedSize)
                .as("expanded=%d must be ≤ 0.6×%d=%d (measured ratio=%.3f)",
                        expandedSize, FULL_NMTP_FLOW, MAX_EXPANDED,
                        expandedSize / (double) FULL_NMTP_FLOW)
                .isLessThanOrEqualTo(MAX_EXPANDED);
        // Pin the known measured count so STATUS.md cannot drift silently.
        assertThat(expandedSize).as("measured expanded element count").isEqualTo(23);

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
