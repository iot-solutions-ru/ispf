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
}
