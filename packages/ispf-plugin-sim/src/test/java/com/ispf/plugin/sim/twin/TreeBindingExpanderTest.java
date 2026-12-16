package com.ispf.plugin.sim.twin;

import com.ispf.plugin.sim.model.SimModelCompiler;
import com.ispf.plugin.sim.model.SimModelValidator;
import com.ispf.plugin.sim.model.SimValidationError;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TreeBindingExpanderTest {

    @Test
    void expandsResourceCapacityFromMatchedUnits() {
        Map<String, Object> doc = baseDoc();
        List<TreeBindingExpander.MatchedTwinUnit> units = List.of(
                new TreeBindingExpander.MatchedTwinUnit(
                        "root.platform.fleet.cranes.crane-001", "CUSTOM", Map.of("source", "SYNTHETIC")),
                new TreeBindingExpander.MatchedTwinUnit(
                        "root.platform.fleet.cranes.crane-002", "CUSTOM", Map.of("source", "SYNTHETIC")),
                new TreeBindingExpander.MatchedTwinUnit(
                        "root.platform.fleet.berths.berth-001", "CUSTOM", Map.of("source", "SYNTHETIC"))
        );

        Map<String, Object> expanded = TreeBindingExpander.expand(doc, units);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> resources = (List<Map<String, Object>>) expanded.get("resources");
        assertThat(resources.get(0).get("capacity")).isEqualTo(2);
        assertThat(resources.get(0).get("treeUnitCount")).isEqualTo(2);
        assertThat(resources.get(1).get("capacity")).isEqualTo(1);

        @SuppressWarnings("unchecked")
        Map<String, Object> outputs = (Map<String, Object>) expanded.get("outputs");
        @SuppressWarnings("unchecked")
        Map<String, Object> treeUnits = (Map<String, Object>) outputs.get("treeUnits");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> craneUnits = (List<Map<String, Object>>) treeUnits.get("cranes");
        assertThat(craneUnits).hasSize(2);
        assertThat(craneUnits.get(0).get("unitId")).isEqualTo("root.platform.fleet.cranes.crane-001");
    }

    @Test
    void validatorAcceptsTreeBindings() {
        Map<String, Object> doc = baseDoc();
        List<SimValidationError> errors = new SimModelValidator().validate(doc);
        assertThat(errors).isEmpty();
        // expanded document must still compile
        Map<String, Object> expanded = TreeBindingExpander.expand(doc, List.of(
                new TreeBindingExpander.MatchedTwinUnit(
                        "root.platform.fleet.cranes.crane-001", "CUSTOM", Map.of())
        ));
        assertThat(new SimModelCompiler().compile(expanded).id()).isEqualTo("tree-bind-demo");
    }

    @Test
    void validatorRejectsWriteBackWithoutTargets() {
        Map<String, Object> doc = baseDoc();
        Map<String, Object> tb = new LinkedHashMap<>();
        @SuppressWarnings("unchecked")
        Map<String, Object> original = (Map<String, Object>) doc.get("treeBindings");
        tb.putAll(original);
        tb.put("writeBack", Map.of("enabled", true));
        doc.put("treeBindings", tb);
        List<SimValidationError> errors = new SimModelValidator().validate(doc);
        assertThat(errors).anyMatch(e -> "TREE_BIND_EMPTY_WRITEBACK".equals(e.code()));
    }

    private static Map<String, Object> baseDoc() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "tree-bind-demo");
        doc.put("version", "0.0.1");
        doc.put("time", Map.of("unit", "min", "horizon", "30m", "warmup", "0m"));
        doc.put("distributions", Map.of("svc", Map.of("type", "constant", "value", 1)));
        doc.put("resources", List.of(
                Map.of("id", "cranes", "kind", "pool", "capacity", 0),
                Map.of("id", "berths", "kind", "pool", "capacity", 0)
        ));
        Map<String, Object> treeBindings = new LinkedHashMap<>();
        treeBindings.put("resources", List.of(
                Map.of(
                        "resourceId", "cranes",
                        "mode", "unitsFromTree",
                        "selector", Map.of(
                                "parentPath", "root.platform.fleet.cranes",
                                "objectType", "CUSTOM"
                        )
                ),
                Map.of(
                        "resourceId", "berths",
                        "mode", "unitsFromTree",
                        "selector", Map.of(
                                "parentPath", "root.platform.fleet.berths",
                                "objectType", "CUSTOM"
                        )
                )
        ));
        treeBindings.put("writeBack", Map.of("enabled", false));
        doc.put("treeBindings", treeBindings);
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "interarrival", 10, "next", "svc"),
                Map.of("id", "svc", "block", "Service", "seize", "cranes", "delay", "dist.svc", "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        doc.put("outputs", Map.of("kpi", List.of("departures", "util.cranes")));
        return doc;
    }
}
