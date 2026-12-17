package com.ispf.plugin.sim.twin;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LiveStateMapperTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void mapsObjectTreeVariablesToParamsAndInit() {
        Map<String, Object> snapshot = Map.of(
                "format", LiveStateSnapshot.FORMAT_OBJECT_TREE,
                "variables", List.of(
                        Map.of("objectPath", "root.twin.plant", "variableName", "craneCount", "value", 4),
                        Map.of("objectPath", "root.twin.yard", "variableName", "tons", "value", 120.5)
                )
        );
        Map<String, Object> mapping = Map.of(
                "parameters", List.of(Map.of(
                        "toParam", "craneCount",
                        "from", Map.of("kind", "variable", "objectPath", "root.twin.plant", "variableName", "craneCount")
                )),
                "initStores", List.of(Map.of(
                        "storeId", "yard",
                        "from", Map.of("kind", "variable", "objectPath", "root.twin.yard", "variableName", "tons")
                ))
        );
        LiveStateConnector connector = LiveStateConnector.fromMappingDocument(mapping);
        LiveStateMapper.LiveStateRunInputs inputs = connector.connect(snapshot);

        assertThat(inputs.params()).containsEntry("craneCount", 4.0);
        assertThat(inputs.initState()).containsEntry("yard", 120.5);

        LiveStateMapper mapper = connector.mapper();
        assertThat(mapper.initMapRows(LiveStateSnapshot.fromDocument(snapshot)))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.get("target")).isEqualTo("yard.tons");
                    assertThat(row.get("value")).isEqualTo(120.5);
                });
    }

    @Test
    void mapsTableSnapshotRowToInitAndFeedsReplication() throws Exception {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("format", LiveStateSnapshot.FORMAT_TABLE);
        snapshot.put("table", "lf_line_performance");
        snapshot.put("rows", List.of(
                Map.of("line_code", "L1", "plan_m2", 1000, "fact_m2", 880)
        ));
        Map<String, Object> mapping = Map.of(
                "initStores", List.of(Map.of(
                        "storeId", "yard",
                        "from", Map.of(
                                "kind", "table",
                                "table", "lf_line_performance",
                                "matchColumn", "line_code",
                                "matchValue", "L1",
                                "valueColumn", "fact_m2"
                        )
                ))
        );
        LiveStateMapper.LiveStateRunInputs inputs = LiveStateConnector.fromMappingDocument(mapping)
                .connect(snapshot);
        assertThat(inputs.initState()).containsEntry("yard", 880.0);

        Map<String, Object> doc = MAPPER.readValue("""
                {
                  "format": "sim-model-v1",
                  "id": "live-init",
                  "version": "0.0.1",
                  "time": { "unit": "min", "horizon": "30m", "warmup": "0m" },
                  "resources": [ { "id": "cranes", "capacity": 1 } ],
                  "distributions": [
                    { "id": "arr", "type": "exponential", "mean": 100 },
                    { "id": "svc", "type": "exponential", "mean": 1 }
                  ],
                  "init": { "map": [ { "target": "yard.tons", "value": 1 } ] },
                  "flow": [
                    { "id": "src", "block": "Source", "agent": "Truck", "interarrival": "dist.arr", "next": "store" },
                    { "id": "store", "block": "Store", "storeId": "yard", "capacityTons": 5000, "next": "svc" },
                    { "id": "svc", "block": "Service", "seize": "cranes", "delay": "dist.svc", "next": "sink" },
                    { "id": "sink", "block": "Sink" }
                  ],
                  "outputs": { "kpi": ["departures"] }
                }
                """, new tools.jackson.core.type.TypeReference<>() {
        });
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        var result = model.run(7L, Map.of(), inputs.initState(), null);
        assertThat(((Number) result.entityStats().get("store.yard.tons")).doubleValue()).isGreaterThanOrEqualTo(880.0);
    }

    @Test
    void rejectsBlankMappingFields() {
        Map<String, Object> from = new HashMap<>();
        from.put("kind", "variable");
        from.put("objectPath", null);
        from.put("variableName", "x");
        Map<String, Object> mapping = Map.of(
                "parameters", List.of(Map.of("toParam", "p", "from", from))
        );
        assertThatThrownBy(() -> LiveStateMapper.fromDocument(mapping))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("objectPath");

        assertThatThrownBy(() -> LiveStateMapper.fromDocument(Map.of(
                "parameters", List.of(Map.of(
                        "toParam", "",
                        "from", Map.of("kind", "variable", "objectPath", "a", "variableName", "b")
                ))
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("toParam");

        assertThatThrownBy(() -> LiveStateMapper.fromDocument(Map.of(
                "initStores", List.of(Map.of(
                        "storeId", "yard",
                        "from", Map.of(
                                "kind", "table",
                                "table", "",
                                "matchColumn", "c",
                                "matchValue", "v",
                                "valueColumn", "x"
                        )
                ))
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("table");
    }

    @Test
    void rejectsUnknownSnapshotFormat() {
        assertThatThrownBy(() -> LiveStateSnapshot.fromDocument(Map.of("format", "mystery-v9")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsupported live-state format");
    }

    @Test
    void completenessReportsBoundAndMissingBindings() {
        Map<String, Object> snapshot = Map.of(
                "format", LiveStateSnapshot.FORMAT_OBJECT_TREE,
                "variables", List.of(
                        Map.of("objectPath", "root.twin.plant", "variableName", "craneCount", "value", 2)
                )
        );
        LiveStateMapper mapper = LiveStateMapper.fromDocument(Map.of(
                "parameters", List.of(
                        Map.of(
                                "toParam", "craneCount",
                                "from", Map.of("kind", "variable", "objectPath", "root.twin.plant", "variableName", "craneCount")
                        ),
                        Map.of(
                                "toParam", "missingParam",
                                "from", Map.of("kind", "variable", "objectPath", "root.twin.plant", "variableName", "nope")
                        )
                ),
                "initStores", List.of(Map.of(
                        "storeId", "yard",
                        "from", Map.of("kind", "variable", "objectPath", "root.twin.yard", "variableName", "tons")
                ))
        ));
        LiveStateMapper.CompletenessReport report = mapper.completeness(LiveStateSnapshot.fromDocument(snapshot));
        assertThat(report.totalBindings()).isEqualTo(3);
        assertThat(report.bound()).containsExactly("param:craneCount");
        assertThat(report.missing()).containsExactly("param:missingParam", "store:yard");
        assertThat(report.coveragePct()).isEqualTo(100.0 / 3.0);
        assertThat(report.toMap()).containsKeys("coveragePct", "missing", "bound", "totalBindings");
    }

    @Test
    void initMapTargetSuffixIsConfigurable() {
        Map<String, Object> snapshot = Map.of(
                "format", LiveStateSnapshot.FORMAT_OBJECT_TREE,
                "variables", List.of(
                        Map.of("objectPath", "root.twin.yard", "variableName", "level", "value", 42)
                )
        );
        LiveStateMapper mapper = LiveStateMapper.fromDocument(Map.of(
                "initTargetSuffix", "level",
                "initStores", List.of(Map.of(
                        "storeId", "yard",
                        "from", Map.of("kind", "variable", "objectPath", "root.twin.yard", "variableName", "level")
                ))
        ));
        assertThat(mapper.initTargetSuffix()).isEqualTo(".level");
        assertThat(mapper.initMapRows(LiveStateSnapshot.fromDocument(snapshot)))
                .singleElement()
                .satisfies(row -> assertThat(row.get("target")).isEqualTo("yard.level"));

        LiveStateMapper perBinding = LiveStateMapper.fromDocument(Map.of(
                "initStores", List.of(Map.of(
                        "storeId", "silo",
                        "targetSuffix", "m3",
                        "from", Map.of("kind", "variable", "objectPath", "root.twin.yard", "variableName", "level")
                ))
        ));
        assertThat(perBinding.initMapRows(LiveStateSnapshot.fromDocument(snapshot)))
                .singleElement()
                .satisfies(row -> assertThat(row.get("target")).isEqualTo("silo.m3"));
    }
}
