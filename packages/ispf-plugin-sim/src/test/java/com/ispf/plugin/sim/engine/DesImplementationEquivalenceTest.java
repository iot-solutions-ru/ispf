package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * <strong>Implementation equivalence only — not cross-engine validation.</strong>
 * <p>
 * Same master seed + same model must reproduce {@code resultsHash} inside ISPF
 * (in-process CRN / passport pin). This does <em>not</em> claim that SimPy, Salabim,
 * or JaamSim share ISPF's LXM streams. Cross-engine acceptance lives in
 * {@link DesCrossCheckTest} with <em>independent</em> RNGs and distinct seeds.
 * </p>
 */
class DesImplementationEquivalenceTest {

    @Test
    void sameSeedSameModelReproducesResultsHashInsideIspf() {
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1",
                "id", "equiv-mm1",
                "version", "0.0.1",
                "time", Map.of("unit", "min", "horizon", "500m", "warmup", "50m"),
                "resources", List.of(Map.of("id", "server", "capacity", 1)),
                "distributions", List.of(
                        Map.of("id", "arr", "type", "exponential", "mean", 2.0),
                        Map.of("id", "svc", "type", "exponential", "mean", 1.0)
                ),
                "flow", List.of(
                        Map.of("id", "src", "block", "Source", "interarrival", "dist.arr", "next", "svc"),
                        Map.of("id", "svc", "block", "Service", "seize", "server", "delay", "dist.svc", "next", "sink"),
                        Map.of("id", "sink", "block", "Sink")
                ),
                "outputs", Map.of("kpi", List.of("sojourn.mean", "departures"))
        );
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        long seed = 20261216L;
        SimResults a = model.run(seed, Map.of(), Map.of(), new AtomicBoolean(false));
        SimResults b = model.run(seed, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(b.resultsHash()).isEqualTo(a.resultsHash());
        assertThat(b.eventsProcessed()).isEqualTo(a.eventsProcessed());
    }
}
