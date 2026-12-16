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

    @Test
    void emptyMatchKeepsExistingCapacityAndWarns() {
        Map<String, Object> doc = new java.util.LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("resources", List.of(Map.of("id", "cranes", "capacity", 7)));
        doc.put("population", List.of(Map.of(
                "resourceId", "cranes",
                "from", Map.of(
                        "sourcePathPattern", "root.apps.nmtp.equipment.*",
                        "objectTypes", List.of("CUSTOM"),
                        "templateId", "nmtp-crane-v1"
                ),
                "capacityPerObject", 1
        )));
        Map<String, Object> expanded = SimPopulationExpander.expand(doc, List.of());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> resources = (List<Map<String, Object>>) expanded.get("resources");
        assertThat(resources.getFirst().get("capacity")).isEqualTo(7);
        @SuppressWarnings("unchecked")
        Map<String, Object> outputs = (Map<String, Object>) expanded.get("outputs");
        assertThat(outputs.get("populationWarnings")).asList().isNotEmpty();
    }

    @Test
    void sumsMultipleSpecsForSameResource() {
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1",
                "resources", List.of(Map.of("id", "loaders", "capacity", 1)),
                "population", List.of(
                        Map.of(
                                "resourceId", "loaders",
                                "from", Map.of(
                                        "sourcePathPattern", "root.apps.nmtp.crew.a.*",
                                        "templateId", "loader-a"
                                ),
                                "capacityPerObject", 1
                        ),
                        Map.of(
                                "resourceId", "loaders",
                                "from", Map.of(
                                        "sourcePathPattern", "root.apps.nmtp.crew.b.*",
                                        "templateId", "loader-b"
                                ),
                                "capacityPerObject", 1
                        )
                )
        );
        List<SimPopulationExpander.MatchedUnit> units = List.of(
                new SimPopulationExpander.MatchedUnit(
                        "root.apps.nmtp.crew.a.u1", "CUSTOM", "loader-a", Map.of()),
                new SimPopulationExpander.MatchedUnit(
                        "root.apps.nmtp.crew.b.u1", "CUSTOM", "loader-b", Map.of()),
                new SimPopulationExpander.MatchedUnit(
                        "root.apps.nmtp.crew.b.u2", "CUSTOM", "loader-b", Map.of())
        );
        Map<String, Object> expanded = SimPopulationExpander.expand(doc, units);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> resources = (List<Map<String, Object>>) expanded.get("resources");
        assertThat(resources.getFirst().get("capacity")).isEqualTo(3);
        assertThat(resources.getFirst().get("treeUnitCount")).isEqualTo(3);
    }
}
