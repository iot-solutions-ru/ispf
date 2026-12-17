package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class NmtpTimingTest {

    @Test
    void timeOneDayHorizon() throws Exception {
        Path path = Path.of("../../examples/nmtp-sim/sim-model.json").toAbsolutePath().normalize();
        if (!Files.exists(path)) {
            path = Path.of("examples/nmtp-sim/sim-model.json").toAbsolutePath().normalize();
        }
        assertThat(path).exists();
        @SuppressWarnings("unchecked")
        Map<String, Object> doc = new ObjectMapper().readValue(Files.readString(path), Map.class);
        CompiledSimModel compiled = new SimModelCompiler().compile(doc);
        long t0 = System.nanoTime();
        SimResults r = compiled.run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        double s = (System.nanoTime() - t0) / 1e9;
        Object ents = r.entityStats().get("entities");
        int n = ents instanceof List<?> list ? list.size() : 0;
        System.out.printf(
                "ISPF Sim NMTP 1d: %.3fs events=%d departures=%.0f passports=%d nproc=%d%n",
                s,
                r.eventsProcessed(),
                r.kpi().getOrDefault("departures", 0.0),
                n,
                Runtime.getRuntime().availableProcessors()
        );
        assertThat(r.eventsProcessed()).isGreaterThan(10);
        assertThat(n).isGreaterThan(0);
    }
}
