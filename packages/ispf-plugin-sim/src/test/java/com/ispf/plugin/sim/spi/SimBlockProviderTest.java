package com.ispf.plugin.sim.spi;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.plugin.sim.model.SimModelCompiler;
import com.ispf.plugin.sim.model.SimModelValidator;
import com.ispf.plugin.sim.model.SimValidationError;
import com.ispf.plugin.sim.spi.demo.DemoLibraryMacroProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class SimBlockProviderTest {

    @Test
    void demoProviderIsDiscoverableViaServiceLoader() {
        List<SimBlockProvider> providers = SimBlockProviders.load();
        assertThat(providers).extracting(SimBlockProvider::id)
                .contains(DemoLibraryMacroProvider.PROVIDER_ID);
        SimBlockProvider demo = providers.stream()
                .filter(p -> DemoLibraryMacroProvider.PROVIDER_ID.equals(p.id()))
                .findFirst()
                .orElseThrow();
        assertThat(demo.supportedBlockTypes())
                .contains("LibRailShunt", "LibPtoCrane", "LibBerthShip", "LibNmtpExportSpine");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "LibRailShunt", "LibRoadGate", "LibPtoCrane", "LibWarehouseStack", "LibBerthShip",
            "LibPedestrianChoke", "LibNmtpExportSpine"
    })
    void macroExpandsCompilesAndDeparts(String macro) {
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1",
                "id", "macro-smoke-" + macro,
                "version", "0.1.0-e4",
                "time", Map.of(
                        "unit", "min",
                        "horizon", "LibBerthShip".equals(macro) || "LibNmtpExportSpine".equals(macro) ? "24h" : "4h",
                        "tickResolutionMs", "LibPedestrianChoke".equals(macro) ? 1000 : 60000
                ),
                "flow", List.of(Map.of("id", "frag", "block", macro, "compact", true)),
                "outputs", Map.of("kpi", List.of("arrivals", "departures"))
        );

        SimModelCompiler compiler = new SimModelCompiler();
        Map<String, Object> expanded = compiler.expandProviders(doc);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> flow = (List<Map<String, Object>>) expanded.get("flow");
        assertThat(flow).isNotEmpty();
        assertThat(flow).noneMatch(b -> macro.equals(String.valueOf(b.get("block"))));
        assertThat(flow).anyMatch(b -> "Sink".equals(String.valueOf(b.get("block"))));

        List<SimValidationError> errors = new SimModelValidator().validate(expanded);
        assertThat(errors).as("%s validation after expansion", macro).isEmpty();

        CompiledSimModel model = compiler.compile(doc);
        SimResults results = model.run(42L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(results.kpi().getOrDefault("departures", 0.0))
                .as("%s departures", macro)
                .isGreaterThan(0.0);
    }

    @Test
    void composedMacrosChainWithoutIntermediateSink() {
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1",
                "id", "macro-chain",
                "version", "0.1.0-e4",
                "time", Map.of("unit", "min", "horizon", "6h", "tickResolutionMs", 60000),
                "flow", List.of(
                        Map.of("id", "rail", "block", "LibRailShunt", "next", "pto"),
                        Map.of("id", "pto", "block", "LibPtoCrane", "seedSource", false)
                ),
                "outputs", Map.of("kpi", List.of("departures"))
        );
        SimModelCompiler compiler = new SimModelCompiler();
        Map<String, Object> expanded = compiler.expandProviders(doc);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> flow = (List<Map<String, Object>>) expanded.get("flow");
        long sinks = flow.stream().filter(b -> "Sink".equals(String.valueOf(b.get("block")))).count();
        assertThat(sinks).isEqualTo(1);
        assertThat(flow).anyMatch(b -> "pto".equals(String.valueOf(b.get("id"))));
        assertThat(new SimModelValidator().validate(expanded)).isEmpty();
        SimResults results = compiler.compile(doc).run(7L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(results.kpi().getOrDefault("departures", 0.0)).isGreaterThan(0.0);
    }

    @Test
    void nmtpSpineHonorsSeedSourceFalseForUpstreamChain() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "spine-chain");
        doc.put("version", "0.1.0-e4");
        doc.put("time", Map.of("unit", "min", "horizon", "8h", "tickResolutionMs", 60000));
        doc.put("flow", List.of(
                Map.of(
                        "id", "warmup",
                        "block", "Source",
                        "agent", "Wagon",
                        "interarrival", 30,
                        "next", "spine"
                ),
                Map.of(
                        "id", "spine",
                        "block", "LibNmtpExportSpine",
                        "seedSource", false,
                        "compact", true
                )
        ));
        doc.put("outputs", Map.of("kpi", List.of("departures")));
        SimModelCompiler compiler = new SimModelCompiler();
        Map<String, Object> expanded = compiler.expandProviders(doc);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> flow = (List<Map<String, Object>>) expanded.get("flow");
        assertThat(flow).anyMatch(b -> "spine".equals(String.valueOf(b.get("id"))));
        assertThat(flow).noneMatch(b -> "LibNmtpExportSpine".equals(String.valueOf(b.get("block"))));
        assertThat(new SimModelValidator().validate(expanded)).isEmpty();
        assertThat(compiler.compile(doc).run(11L, Map.of(), Map.of(), new AtomicBoolean(false))
                .kpi().getOrDefault("departures", 0.0)).isGreaterThan(0.0);
    }

    @Test
    void ensureParameterPreservesMapFormParameters() {
        Map<String, Object> doc = new LinkedHashMap<>();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("userKnob", 9);
        doc.put("parameters", params);
        SimBlockCompileContext ctx = new SimBlockCompileContext(doc);
        ctx.ensureParameter(Map.of("name", "shunterCount", "default", 2));
        @SuppressWarnings("unchecked")
        Map<String, Object> after = (Map<String, Object>) doc.get("parameters");
        assertThat(after).containsKey("userKnob");
        assertThat(after.get("userKnob")).isEqualTo(9);
        assertThat(after).containsKey("shunterCount");
    }
}
