package com.ispf.plugin.sim.model;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.plugin.sim.sd.CompiledSystemDynamics;
import com.ispf.plugin.sim.sd.SdModel;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** E6 examples under examples/sim-sd must validate, compile to SdModel, and run. */
class SimSdCompileTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final SimModelValidator VALIDATOR = new SimModelValidator();

    @Test
    void hybridExampleCompilesAndRunsWithSdKpis() throws Exception {
        Map<String, Object> doc = load("examples/sim-sd/sim-model.json");
        assertThat(VALIDATOR.validate(doc)).isEmpty();

        CompiledSimModel model = new SimModelCompiler().compile(doc);
        assertThat(model.systemDynamics()).isNotNull();
        assertThat(model.systemDynamics().integratorKind())
                .isEqualTo(CompiledSystemDynamics.IntegratorKind.RK4);
        assertThat(model.systemDynamics().hasOnSinkCoupling()).isTrue();

        SdModel sd = model.newSdModel();
        assertThat(sd).isNotNull();
        assertThat(sd.hasStock("inventory")).isTrue();
        assertThat(sd.hasAux("pressure")).isTrue();

        SimResults results = model.run(42L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(results.eventsProcessed()).isGreaterThan(0);
        assertThat(results.kpi()).containsKeys("sd.inventory", "sd.backlog", "sd.timeMinutes");
        assertThat(results.kpi().get("sd.timeMinutes")).isCloseTo(120.0, within(1e-9));
        @SuppressWarnings("unchecked")
        Map<String, Double> stocks = (Map<String, Double>) results.entityStats().get("sd.stocks");
        assertThat(stocks).containsKeys("inventory", "backlog");
    }

    @Test
    void pureSdExampleIntegratesWithoutDesFlow() throws Exception {
        Map<String, Object> doc = load("examples/sim-sd/sim-model-pure.json");
        assertThat(VALIDATOR.validate(doc)).isEmpty();

        CompiledSimModel model = new SimModelCompiler().compile(doc);
        assertThat(model.blocks()).isEmpty();
        assertThat(model.systemDynamics()).isNotNull();

        SimResults results = model.run(7L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(results.eventsProcessed()).isZero();
        double p = results.kpi().get("sd.P");
        double expected = 5.0 * Math.exp(0.2 * 20.0);
        assertThat(p).isCloseTo(expected, within(0.05 * expected));
        assertThat(results.kpi().get("sd.timeMinutes")).isCloseTo(20.0, within(1e-9));
    }

    @Test
    void auxAndProportionalRateCompile() {
        Map<String, Object> flow = new java.util.LinkedHashMap<>();
        flow.put("id", "out");
        flow.put("source", "I");
        flow.put("target", null);
        flow.put("rate", Map.of("proportional", Map.of("aux", "drainK", "k", 1.0)));
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1",
                "id", "sd-aux-unit",
                "time", Map.of("unit", "min", "horizon", 5, "tickResolutionMs", 60_000),
                "systemDynamics", Map.of(
                        "stepMinutes", 0.1,
                        "integrator", "euler",
                        "stocks", List.of(Map.of("id", "I", "initial", 10)),
                        "aux", List.of(Map.of(
                                "id", "drainK",
                                "value", Map.of("const", 0.5))),
                        "flows", List.of(flow)
                )
        );
        assertThat(VALIDATOR.validate(doc)).isEmpty();
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults results = model.run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        // dI/dt = -0.5 → I(5) = 10 - 2.5 = 7.5 under Euler with constant rate from aux
        assertThat(results.kpi().get("sd.I")).isCloseTo(7.5, within(1e-6));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> load(String relative) throws Exception {
        Path path = Path.of("../../" + relative).toAbsolutePath().normalize();
        if (!Files.exists(path)) {
            path = Path.of(relative).toAbsolutePath().normalize();
        }
        assertThat(path).as(relative).exists();
        return MAPPER.readValue(Files.readString(path), Map.class);
    }
}
