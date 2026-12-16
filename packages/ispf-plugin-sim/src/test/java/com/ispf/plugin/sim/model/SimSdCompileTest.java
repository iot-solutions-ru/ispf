package com.ispf.plugin.sim.model;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.plugin.sim.sd.CompiledSystemDynamics;
import com.ispf.plugin.sim.sd.SdModel;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
        Map<String, Object> flow = new LinkedHashMap<>();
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

    @Test
    void sinkCouplingChangesStockByDisposedCountTimesDelta() {
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "orders");
        src.put("block", "Source");
        src.put("agent", "Order");
        src.put("interarrival", "dist.ia");
        src.put("next", "done");
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1",
                "id", "sd-sink-coupling",
                "time", Map.of("unit", "min", "horizon", 50, "tickResolutionMs", 60_000),
                "distributions", List.of(Map.of("id", "ia", "type", "constant", "value", 10)),
                "systemDynamics", Map.of(
                        "stepMinutes", 1.0,
                        "integrator", "euler",
                        "stocks", List.of(Map.of("id", "inventory", "initial", 100)),
                        "flows", List.of(),
                        "desCoupling", Map.of("onSink", Map.of("inventory", -2.0))
                ),
                "flow", List.of(src, Map.of("id", "done", "block", "Sink"))
        );
        assertThat(VALIDATOR.validate(doc)).isEmpty();
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        SimResults results = model.run(1L, Map.of(), Map.of(), new AtomicBoolean(false));

        @SuppressWarnings("unchecked")
        Map<String, Integer> disposed = (Map<String, Integer>) results.entityStats().get("disposedByType");
        int sunk = disposed.values().stream().mapToInt(Integer::intValue).sum();
        assertThat(sunk).isGreaterThan(0);
        assertThat(results.kpi().get("sd.inventory"))
                .as("inventory drops by 2 per Sink disposal; continuous flows are empty")
                .isCloseTo(100.0 - 2.0 * sunk, within(1e-9));
    }

    @Test
    void runParamAffectsCelFormula() {
        Map<String, Object> rateFlow = new LinkedHashMap<>();
        rateFlow.put("id", "out");
        rateFlow.put("source", "I");
        rateFlow.put("target", null);
        rateFlow.put("rate", Map.of("cel", "payload.drainRate"));
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1",
                "id", "sd-run-param",
                "time", Map.of("unit", "min", "horizon", 10, "tickResolutionMs", 60_000),
                "parameters", List.of(Map.of("name", "drainRate", "type", "double", "default", 1.0)),
                "systemDynamics", Map.of(
                        "stepMinutes", 0.5,
                        "integrator", "euler",
                        "stocks", List.of(Map.of("id", "I", "initial", 100)),
                        "flows", List.of(rateFlow)
                )
        );
        assertThat(VALIDATOR.validate(doc)).isEmpty();
        CompiledSimModel model = new SimModelCompiler().compile(doc);

        SimResults defaults = model.run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(defaults.kpi().get("sd.I")).isCloseTo(90.0, within(1e-6));

        SimResults faster = model.run(1L, Map.of("drainRate", 2.0), Map.of(), new AtomicBoolean(false));
        assertThat(faster.kpi().get("sd.I")).isCloseTo(80.0, within(1e-6));

        // No-arg blueprint factory must keep document defaults (Bugbot / review nit).
        assertThat(model.systemDynamics().newModel().params().get("drainRate")).isEqualTo(1.0);
        SdModel withOverride = model.newSdModel(Map.of("drainRate", 3.0));
        assertThat(withOverride.params().get("drainRate")).isEqualTo(3.0);
    }

    @Test
    void missingAuxValueIsSingleValidationError() {
        Map<String, Object> aux = new LinkedHashMap<>();
        aux.put("id", "a");
        List<SimValidationError> errors = VALIDATOR.validate(sdDoc(Map.of(
                "stocks", List.of(Map.of("id", "I", "initial", 1)),
                "aux", List.of(aux),
                "flows", List.of()
        )));
        assertThat(errors).extracting(SimValidationError::code)
                .containsOnly("SD_MISSING_AUX_VALUE");
    }

    @Test
    void validateRejectsUnknownFormulaRefsBadConstOnSinkAndAuxCycle() {
        List<SimValidationError> unknownStock = VALIDATOR.validate(sdDoc(Map.of(
                "stocks", List.of(Map.of("id", "I", "initial", 1)),
                "flows", List.of(Map.of(
                        "id", "out",
                        "source", "I",
                        "rate", Map.of("proportional", Map.of("stock", "ghost", "k", 1))))
        )));
        assertThat(unknownStock).extracting(SimValidationError::code).contains("SD_UNKNOWN_STOCK_REF");

        List<SimValidationError> unknownAux = VALIDATOR.validate(sdDoc(Map.of(
                "stocks", List.of(Map.of("id", "I", "initial", 1)),
                "aux", List.of(Map.of("id", "a", "value", Map.of("proportional", Map.of("aux", "missing", "k", 1)))),
                "flows", List.of()
        )));
        assertThat(unknownAux).extracting(SimValidationError::code).contains("SD_UNKNOWN_AUX_REF");

        List<SimValidationError> badConst = VALIDATOR.validate(sdDoc(Map.of(
                "stocks", List.of(Map.of("id", "I", "initial", 1)),
                "flows", List.of(Map.of(
                        "id", "out",
                        "source", "I",
                        "rate", Map.of("const", "abc")))
        )));
        assertThat(badConst).extracting(SimValidationError::code).contains("SD_BAD_CONST");

        List<SimValidationError> badOnSink = VALIDATOR.validate(sdDoc(Map.of(
                "stocks", List.of(Map.of("id", "I", "initial", 1)),
                "flows", List.of(),
                "desCoupling", Map.of("onSink", Map.of("ghost", 1, "I", "nope"))
        )));
        assertThat(badOnSink).extracting(SimValidationError::code).contains("SD_UNKNOWN_ONSINK", "SD_BAD_ONSINK");

        // Omitted stepMinutes defaults to 0.05 in compiler — min step must still be <= that default.
        List<SimValidationError> badAdaptiveMin = VALIDATOR.validate(sdDoc(Map.of(
                "stocks", List.of(Map.of("id", "I", "initial", 1)),
                "flows", List.of(),
                "integrator", "adaptive-rk4",
                "adaptiveMinStepMinutes", 0.1
        )));
        assertThat(badAdaptiveMin).extracting(SimValidationError::code).contains("SD_BAD_ADAPTIVE_MIN_STEP");

        List<Map<String, Object>> cyclicAux = new ArrayList<>();
        cyclicAux.add(Map.of("id", "a", "value", Map.of("proportional", Map.of("aux", "b", "k", 1))));
        cyclicAux.add(Map.of("id", "b", "value", Map.of("proportional", Map.of("aux", "a", "k", 1))));
        List<SimValidationError> auxCycle = VALIDATOR.validate(sdDoc(Map.of(
                "stocks", List.of(Map.of("id", "I", "initial", 1)),
                "aux", cyclicAux,
                "flows", List.of()
        )));
        assertThat(auxCycle).extracting(SimValidationError::code).contains("SD_AUX_ORDER", "SD_AUX_CYCLE");
    }

    private static Map<String, Object> sdDoc(Map<String, Object> systemDynamics) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "sd-validate-neg");
        doc.put("time", Map.of("unit", "min", "horizon", 1, "tickResolutionMs", 60_000));
        doc.put("systemDynamics", systemDynamics);
        return doc;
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
