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
                        "root.apps.nmtp.crew.a.u1", "CUSTOM", "loader-a", Map.of(), 0),
                new SimPopulationExpander.MatchedUnit(
                        "root.apps.nmtp.crew.b.u1", "CUSTOM", "loader-b", Map.of(), 1),
                new SimPopulationExpander.MatchedUnit(
                        "root.apps.nmtp.crew.b.u2", "CUSTOM", "loader-b", Map.of(), 1)
        );
        Map<String, Object> expanded = SimPopulationExpander.expand(doc, units);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> resources = (List<Map<String, Object>>) expanded.get("resources");
        assertThat(resources.getFirst().get("capacity")).isEqualTo(3);
        assertThat(resources.getFirst().get("treeUnitCount")).isEqualTo(3);
    }

    @Test
    void samePathAcrossSpecsCountsOnceTowardCapacity() {
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1",
                "resources", List.of(Map.of("id", "pool", "capacity", 1)),
                "population", List.of(
                        Map.of("resourceId", "pool",
                                "from", Map.of("sourcePathPattern", "root.apps.*", "objectTypes", List.of("CUSTOM")),
                                "capacityPerObject", 1),
                        Map.of("resourceId", "pool",
                                "from", Map.of("sourcePathPattern", "root.apps.*", "objectTypes", List.of("CUSTOM")),
                                "capacityPerObject", 1)
                )
        );
        // Same object returned by two unscoped specs — capacity must not double.
        List<SimPopulationExpander.MatchedUnit> units = List.of(
                new SimPopulationExpander.MatchedUnit(
                        "root.apps.unit.u1", "CUSTOM", "t1", Map.of(), 0),
                new SimPopulationExpander.MatchedUnit(
                        "root.apps.unit.u1", "CUSTOM", "t1", Map.of(), 1)
        );
        Map<String, Object> expanded = SimPopulationExpander.expand(doc, units);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> resources = (List<Map<String, Object>>) expanded.get("resources");
        assertThat(resources.getFirst().get("capacity")).isEqualTo(1);
        assertThat(resources.getFirst().get("treeUnitCount")).isEqualTo(1);
    }

    @Test
    void unitsBelongOnlyToTaggedSpecIndex() {
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1",
                "resources", List.of(Map.of("id", "a", "capacity", 0), Map.of("id", "b", "capacity", 0)),
                "population", List.of(
                        Map.of("resourceId", "a",
                                "from", Map.of("sourcePathPattern", "root.u.*", "filter", "kind=a"),
                                "capacityPerObject", 1),
                        Map.of("resourceId", "b",
                                "from", Map.of("sourcePathPattern", "root.u.*", "filter", "kind=b"),
                                "capacityPerObject", 1)
                )
        );
        // Without specIndex tagging, soft-filter would assign both units to both resources.
        List<SimPopulationExpander.MatchedUnit> units = List.of(
                new SimPopulationExpander.MatchedUnit("root.u.a1", "CUSTOM", "", Map.of(), 0),
                new SimPopulationExpander.MatchedUnit("root.u.b1", "CUSTOM", "", Map.of(), 1)
        );
        Map<String, Object> expanded = SimPopulationExpander.expand(doc, units);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> resources = (List<Map<String, Object>>) expanded.get("resources");
        assertThat(resources.get(0).get("capacity")).isEqualTo(1);
        assertThat(resources.get(1).get("capacity")).isEqualTo(1);
    }
}
