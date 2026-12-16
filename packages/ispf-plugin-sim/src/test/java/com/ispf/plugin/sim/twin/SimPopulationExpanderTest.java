package com.ispf.plugin.sim.twin;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SimPopulationExpanderTest {

    @Test
    void expandsResourceCapacityFromMatchedUnits() {
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1",
                "resources", List.of(Map.of("id", "cranes", "capacity", 1)),
                "population", List.of(Map.of(
                        "resourceId", "cranes",
                        "from", Map.of(
                                "sourcePathPattern", "root.apps.nmtp.equipment.*",
                                "objectTypes", List.of("CUSTOM"),
                                "templateId", "nmtp-crane-v1"
                        ),
                        "capacityPerObject", 1
                ))
        );
        List<SimPopulationExpander.MatchedUnit> units = List.of(
                new SimPopulationExpander.MatchedUnit(
                        "root.apps.nmtp.equipment.c1", "CUSTOM", "nmtp-crane-v1", Map.of("source", "SYNTHETIC")),
                new SimPopulationExpander.MatchedUnit(
                        "root.apps.nmtp.equipment.c2", "CUSTOM", "nmtp-crane-v1", Map.of("source", "SYNTHETIC"))
        );
        Map<String, Object> expanded = SimPopulationExpander.expand(doc, units);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> resources = (List<Map<String, Object>>) expanded.get("resources");
        assertThat(resources.getFirst().get("capacity")).isEqualTo(2);
        assertThat(resources.getFirst().get("treeUnitCount")).isEqualTo(2);
    }

    @Test
    void stableUnitIdDefaultsToObjectPath() {
        SimPopulation.Spec spec = new SimPopulation.Spec(
                "cranes",
                null,
                Map.of("sourcePathPattern", "root.x.*"),
                "objectPath",
                Map.of(),
                1,
                null
        );
        assertThat(spec.idFrom()).isEqualTo("objectPath");
    }
}
