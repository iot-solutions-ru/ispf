package com.ispf.server.query;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.query.oq.ObjectQueryResult;
import com.ispf.server.query.oq.ObjectQuerySpec;
import com.ispf.server.query.oq.ObjectQuerySpecParser;
import com.ispf.server.security.acl.VariableAclRequestContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class ObjectQueryServiceTest {

    @Autowired
    private ObjectQueryService objectQueryService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ObjectManager objectManager;

    private String aclObjectPath;
    private final List<String> createdPaths = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (String path : createdPaths) {
            if (objectManager.tree().findByPath(path).isPresent()) {
                objectManager.delete(path);
            }
        }
        createdPaths.clear();
        if (aclObjectPath != null && objectManager.tree().findByPath(aclObjectPath).isPresent()) {
            objectManager.delete(aclObjectPath);
        }
        aclObjectPath = null;
    }

    @Test
    @Transactional(readOnly = true)
    void variablesSourceListsVariableNames() {
        ObjectQuerySpecParser parser = new ObjectQuerySpecParser(objectMapper);
        ObjectQuerySpec spec = parser.parse("""
                {
                  "from": {
                    "sourcePathPattern": "root.platform.devices.demo-sensor-01",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "path", "source": "path", "alias": "row"},
                    {"name": "vars", "source": "variables", "alias": "row"}
                  ]
                }
                """);
        ObjectQueryResult result = objectQueryService.execute(spec, "root.platform");
        assertThat(result.rowCount()).isEqualTo(1);
        assertThat(result.rows().getFirst().get("vars")).isInstanceOf(List.class);
        assertThat((List<?>) result.rows().getFirst().get("vars")).isNotEmpty();
    }

    @Test
    @Transactional(readOnly = true)
    void parentJoinAddsParentPath() {
        ObjectQuerySpecParser parser = new ObjectQuerySpecParser(objectMapper);
        ObjectQuerySpec spec = parser.parse("""
                {
                  "from": {
                    "sourcePathPattern": "root.platform.devices.*",
                    "objectTypes": ["DEVICE"]
                  },
                  "joins": [
                    {"alias": "parent", "type": "left", "on": {"kind": "parent"}}
                  ],
                  "fields": [
                    {"name": "path", "source": "path", "alias": "row"},
                    {"name": "parentPath", "source": "path", "alias": "parent"}
                  ],
                  "limit": 5
                }
                """);
        ObjectQueryResult result = objectQueryService.execute(spec, "root.platform");
        assertThat(result.rowCount()).isGreaterThan(0);
        assertThat(result.rows()).allSatisfy(row -> {
            String path = String.valueOf(row.get("path"));
            String parentPath = String.valueOf(row.get("parentPath"));
            assertThat(parentPath).isEqualTo(path.substring(0, path.lastIndexOf('.')));
        });
    }

    @Test
    @Transactional(readOnly = true)
    void legacyTreeScanMatchesDevices() {
        ObjectQuerySpecParser parser = new ObjectQuerySpecParser(objectMapper);
        ObjectQuerySpec spec = parser.parse("""
                {
                  "from": {
                    "sourcePathPattern": "root.platform.devices.*",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "path", "source": "path", "alias": "row"},
                    {"name": "type", "source": "type", "alias": "row"}
                  ]
                }
                """);

        ObjectQueryResult result = objectQueryService.execute(spec, "root.platform.queries.test");

        assertThat(result.rowCount()).isGreaterThan(0);
        assertThat(result.rows()).allSatisfy(row -> {
            assertThat(row.get("type")).isEqualTo(ObjectType.DEVICE.name());
            assertThat((String) row.get("path")).startsWith("root.platform.devices.");
        });
    }

    @Test
    void groupByAggregatesDeviceCount() {
        ObjectQuerySpecParser parser = new ObjectQuerySpecParser(objectMapper);
        ObjectQuerySpec spec = parser.parse("""
                {
                  "from": {
                    "sourcePathPattern": "root.platform.devices.*",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "type", "source": "type", "alias": "row"}
                  ],
                  "groupBy": ["type"],
                  "aggregates": [
                    {"name": "deviceCount", "fn": "count"}
                  ]
                }
                """);
        ObjectQueryResult result = objectQueryService.execute(spec, "root.platform");
        assertThat(result.rowCount()).isEqualTo(1);
        assertThat(result.rows().getFirst().get("type")).isEqualTo(ObjectType.DEVICE.name());
        assertThat(result.rows().getFirst().get("deviceCount")).isInstanceOf(Integer.class);
        assertThat((Integer) result.rows().getFirst().get("deviceCount")).isGreaterThan(0);
    }

    @Test
    void havingAfterGroupByFiltersByAggregate() {
        String suffix = Long.toString(System.nanoTime());
        createLabeledDevice("oq-hgb-" + suffix + "-a1", "A");
        createLabeledDevice("oq-hgb-" + suffix + "-a2", "A");
        createLabeledDevice("oq-hgb-" + suffix + "-b1", "B");
        ObjectQuerySpec spec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "root.platform.devices.oq-hgb-%s-*",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "batch", "ref": "{row}/label/value", "alias": "row"}
                  ],
                  "groupBy": ["batch"],
                  "aggregates": [{"name": "rowCount", "fn": "count"}],
                  "having": "input.rowCount > 1.0"
                }
                """.formatted(suffix));
        ObjectQueryResult result = objectQueryService.execute(spec, "root.platform");
        assertThat(result.rowCount()).isEqualTo(1);
        assertThat(result.rows().getFirst())
                .containsEntry("batch", "A")
                .containsEntry("rowCount", 2);
    }

    @Test
    void groupByWithoutAggregatesUsesImplicitRowCount() {
        String suffix = Long.toString(System.nanoTime());
        createLabeledDevice("oq-gb-ia-" + suffix + "-a1", "A");
        createLabeledDevice("oq-gb-ia-" + suffix + "-a2", "A");
        createLabeledDevice("oq-gb-ia-" + suffix + "-b1", "B");
        ObjectQuerySpec spec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "root.platform.devices.oq-gb-ia-%s-*",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "batch", "ref": "{row}/label/value", "alias": "row"}
                  ],
                  "groupBy": ["batch"]
                }
                """.formatted(suffix));
        ObjectQueryResult result = objectQueryService.execute(spec, "root.platform");
        assertThat(result.rowCount()).isEqualTo(2);
        assertThat(result.rows())
                .anySatisfy(row -> assertThat(row)
                        .containsEntry("batch", "A")
                        .containsEntry("rowCount", 2))
                .anySatisfy(row -> assertThat(row)
                        .containsEntry("batch", "B")
                        .containsEntry("rowCount", 1));
    }

    @Test
    @Transactional(readOnly = true)
    void havingFalseFiltersRows() {
        ObjectQuerySpec spec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "root.platform.devices.*",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "path", "source": "path", "alias": "row"}
                  ],
                  "having": "false",
                  "limit": 5
                }
                """);
        ObjectQueryResult result = objectQueryService.execute(spec, "root.platform.queries.test");
        assertThat(result.rowCount()).isZero();
    }

    @Test
    @Transactional(readOnly = true)
    void havingTrueKeepsRows() {
        ObjectQuerySpec spec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "root.platform.devices.*",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "path", "source": "path", "alias": "row"}
                  ],
                  "having": "true",
                  "limit": 5
                }
                """);
        ObjectQueryResult result = objectQueryService.execute(spec, "root.platform.queries.test");
        assertThat(result.rowCount()).isGreaterThan(0);
    }

    @Test
    @Transactional(readOnly = true)
    void havingRejectsNonBooleanResult() {
        ObjectQuerySpec spec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "root.platform.devices.*",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "path", "source": "path", "alias": "row"},
                    {"name": "type", "source": "type", "alias": "row"}
                  ],
                  "having": "type",
                  "limit": 5
                }
                """);
        assertThatThrownBy(() -> objectQueryService.execute(spec, "root.platform.queries.test"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("HAVING expression must yield boolean")
                .hasMessageContaining("type");
    }

    @Test
    @Transactional(readOnly = true)
    void havingRejectsNonBooleanResultUnderMemberAcl() {
        ObjectQuerySpec spec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "root.platform.devices.*",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "path", "source": "path", "alias": "row"},
                    {"name": "type", "source": "type", "alias": "row"}
                  ],
                  "having": "type",
                  "limit": 5
                }
                """);
        var operator = UsernamePasswordAuthenticationToken.authenticated("operator", "n/a", List.of());
        assertThatThrownBy(() -> VariableAclRequestContext.callAsMember(
                operator,
                () -> objectQueryService.execute(spec, "root.platform.queries.test")
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("HAVING expression must yield boolean")
                .hasMessageContaining("type");
    }

    @Test
    void havingSkipsRowWhenMemberCannotReadReferencedVariable() {
        String name = "oq-having-acl-" + System.nanoTime();
        aclObjectPath = "root.platform.devices." + name;
        objectManager.create("root.platform.devices", name, ObjectType.DEVICE, "having acl", "", null);
        DataSchema schema = DataSchema.builder("secret").field("value", FieldType.DOUBLE).build();
        objectManager.createVariable(
                aclObjectPath,
                "secret",
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of("value", 8675309.0)),
                true,
                null,
                List.of("developer"),
                List.of()
        );
        ObjectQuerySpec spec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "%s",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "path", "source": "path", "alias": "row"},
                    {"name": "secret", "ref": "{row}/secret/value"}
                  ],
                  "having": "input.secret == 8675309.0"
                }
                """.formatted(aclObjectPath));
        var operator = UsernamePasswordAuthenticationToken.authenticated("operator", "n/a", List.of());

        ObjectQueryResult memberResult = VariableAclRequestContext.callAsMember(
                operator,
                () -> objectQueryService.execute(spec, "root.platform")
        );
        assertThat(memberResult.rows()).isEmpty();
        assertThat(objectQueryService.execute(spec, "root.platform").rows()).hasSize(1);
    }

    @Test
    void orderByRejectsMixedTypesInColumn() {
        String suffix = Long.toString(System.nanoTime());
        String pathA = "root.platform.devices.oq-sort-a-" + suffix;
        String pathB = "root.platform.devices.oq-sort-b-" + suffix;
        objectManager.create("root.platform.devices", "oq-sort-a-" + suffix, ObjectType.DEVICE, "A", "", null);
        objectManager.create("root.platform.devices", "oq-sort-b-" + suffix, ObjectType.DEVICE, "B", "", null);
        createdPaths.add(pathA);
        createdPaths.add(pathB);

        DataSchema numeric = DataSchema.builder("sortKey").field("value", FieldType.DOUBLE).build();
        DataSchema text = DataSchema.builder("sortKey").field("value", FieldType.STRING).build();
        objectManager.createVariable(
                pathA,
                "sortKey",
                numeric,
                true,
                true,
                DataRecord.single(numeric, Map.of("value", 10.0)),
                false,
                null,
                List.of(),
                List.of()
        );
        objectManager.createVariable(
                pathB,
                "sortKey",
                text,
                true,
                true,
                DataRecord.single(text, Map.of("value", "2")),
                false,
                null,
                List.of(),
                List.of()
        );

        ObjectQuerySpec spec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "root.platform.devices.oq-sort-*-%s",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "path", "source": "path", "alias": "row"},
                    {"name": "sortKey", "ref": "{row}/sortKey/value"}
                  ],
                  "orderBy": [{"field": "sortKey", "dir": "asc"}]
                }
                """.formatted(suffix));

        assertThatThrownBy(() -> objectQueryService.execute(spec, "root.platform.queries.test"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Cannot order by field 'sortKey'")
                .hasMessageContaining("incompatible types");
    }

    @Test
    void orderBySortsSameTypeNumbers() {
        String suffix = Long.toString(System.nanoTime());
        String pathLow = "root.platform.devices.oq-num-low-" + suffix;
        String pathHigh = "root.platform.devices.oq-num-high-" + suffix;
        objectManager.create("root.platform.devices", "oq-num-low-" + suffix, ObjectType.DEVICE, "low", "", null);
        objectManager.create("root.platform.devices", "oq-num-high-" + suffix, ObjectType.DEVICE, "high", "", null);
        createdPaths.add(pathLow);
        createdPaths.add(pathHigh);

        DataSchema numeric = DataSchema.builder("rank").field("value", FieldType.DOUBLE).build();
        objectManager.createVariable(
                pathLow,
                "rank",
                numeric,
                true,
                true,
                DataRecord.single(numeric, Map.of("value", 2.0)),
                false,
                null,
                List.of(),
                List.of()
        );
        objectManager.createVariable(
                pathHigh,
                "rank",
                numeric,
                true,
                true,
                DataRecord.single(numeric, Map.of("value", 10.0)),
                false,
                null,
                List.of(),
                List.of()
        );

        ObjectQuerySpec spec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "root.platform.devices.oq-num-*-%s",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "path", "source": "path", "alias": "row"},
                    {"name": "rank", "ref": "{row}/rank/value"}
                  ],
                  "orderBy": [{"field": "rank", "dir": "asc"}]
                }
                """.formatted(suffix));

        ObjectQueryResult result = objectQueryService.execute(spec, "root.platform.queries.test");
        assertThat(result.rowCount()).isEqualTo(2);
        assertThat(result.rows().get(0).get("path")).isEqualTo(pathLow);
        assertThat(result.rows().get(1).get("path")).isEqualTo(pathHigh);
    }

    @Test
    void memberQueryOmitsRestrictedLiveAndHistorianColumns() {
        String name = "oq-acl-" + System.nanoTime();
        aclObjectPath = "root.platform.devices." + name;
        objectManager.create(
                "root.platform.devices",
                name,
                ObjectType.DEVICE,
                "OQ ACL test",
                "",
                null
        );
        DataSchema schema = DataSchema.builder("secret")
                .field("value", FieldType.DOUBLE)
                .build();
        objectManager.createVariable(
                aclObjectPath,
                "secret",
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of("value", 8675309.0)),
                true,
                null,
                List.of("developer"),
                List.of()
        );
        ObjectQuerySpec spec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "%s",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "path", "source": "path", "alias": "row"},
                    {"name": "vars", "source": "variables", "alias": "row"},
                    {"name": "sourceSecret", "source": "secret", "alias": "row"},
                    {"name": "refSecret", "ref": "{row}/secret/value"},
                    {"name": "expressionSecret", "expression": "self.secret.value"},
                    {
                      "name": "historianSecret",
                      "ref": "{row}/secret",
                      "historian": {"fn": "latest", "window": "15m"}
                    }
                  ]
                }
                """.formatted(aclObjectPath));
        var operator = UsernamePasswordAuthenticationToken.authenticated(
                "operator",
                "n/a",
                List.of()
        );

        ObjectQueryResult memberResult = VariableAclRequestContext.callAsMember(
                operator,
                () -> objectQueryService.execute(spec, "root.platform")
        );

        assertThat(memberResult.rowCount()).isEqualTo(1);
        assertThat(memberResult.rows().getFirst())
                .containsEntry("path", aclObjectPath)
                .doesNotContainKeys(
                        "sourceSecret",
                        "refSecret",
                        "expressionSecret",
                        "historianSecret"
                );
        assertThat(String.valueOf(memberResult.rows().getFirst().get("vars")))
                .doesNotContain("secret");

        ObjectQueryResult systemResult = objectQueryService.execute(spec, "root.platform");
        assertThat(systemResult.rows().getFirst())
                .containsKeys("sourceSecret", "refSecret", "expressionSecret", "historianSecret");
        assertThat(systemResult.rows().getFirst().toString()).contains("8675309");

        ObjectQuerySpec expandSpec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "%s",
                    "objectTypes": ["DEVICE"],
                    "expand": {"variable": "secret"}
                  },
                  "fields": [
                    {"name": "secretValue", "ref": "{row}/value"}
                  ]
                }
                """.formatted(aclObjectPath));
        ObjectQueryResult memberExpand = VariableAclRequestContext.callAsMember(
                operator,
                () -> objectQueryService.execute(expandSpec, "root.platform")
        );
        assertThat(memberExpand.rows()).isEmpty();
        assertThat(objectQueryService.execute(expandSpec, "root.platform").rows())
                .singleElement()
                .satisfies(row -> assertThat(row).containsEntry("secretValue", 8675309.0));

        ObjectQuerySpec filterSpec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "%s",
                    "objectTypes": ["DEVICE"],
                    "filter": "self.secret.value == 8675309.0"
                  },
                  "fields": [
                    {"name": "path", "source": "path", "alias": "row"}
                  ]
                }
                """.formatted(aclObjectPath));
        ObjectQueryResult memberFilter = VariableAclRequestContext.callAsMember(
                operator,
                () -> objectQueryService.execute(filterSpec, "root.platform")
        );
        assertThat(memberFilter.rows()).isEmpty();
        assertThat(objectQueryService.execute(filterSpec, "root.platform").rows()).hasSize(1);
    }

    @Test
    void aggregateSkipsBlankCells() {
        String prefix = "oq-agg-blank-" + System.nanoTime();
        createAmountDevice(prefix + "-n10", 10.0);
        createAmountDevice(prefix + "-empty", null);
        createAmountDevice(prefix + "-n20", 20.0);
        ObjectQuerySpec spec = amountSpec("root.platform.devices." + prefix + "-*");

        assertThat(objectQueryService.execute(spec, "root.platform").rowCount()).isEqualTo(3);
        assertThat(objectQueryService.executeAggregate(spec, "sum", "amount", "root.platform"))
                .isEqualTo(30.0);
        assertThat(objectQueryService.executeAggregate(spec, "avg", "amount", "root.platform"))
                .isEqualTo(15.0);
        assertThat(objectQueryService.executeAggregate(spec, "min", "amount", "root.platform"))
                .isEqualTo(10.0);
        assertThat(objectQueryService.executeAggregate(spec, "max", "amount", "root.platform"))
                .isEqualTo(20.0);
    }

    @Test
    void aggregateKeepsNumericZero() {
        String prefix = "oq-agg-zero-" + System.nanoTime();
        createAmountDevice(prefix + "-n10", 10.0);
        createAmountDevice(prefix + "-zero", 0.0);
        createAmountDevice(prefix + "-n20", 20.0);
        ObjectQuerySpec spec = amountSpec("root.platform.devices." + prefix + "-*");

        assertThat(objectQueryService.executeAggregate(spec, "sum", "amount", "root.platform"))
                .isEqualTo(30.0);
        assertThat(objectQueryService.executeAggregate(spec, "avg", "amount", "root.platform"))
                .isEqualTo(10.0);
        assertThat(objectQueryService.executeAggregate(spec, "min", "amount", "root.platform"))
                .isEqualTo(0.0);
        assertThat(objectQueryService.executeAggregate(spec, "max", "amount", "root.platform"))
                .isEqualTo(20.0);
    }

    @Test
    void aggregateRejectsNonNumber() {
        String prefix = "oq-agg-text-" + System.nanoTime();
        createLabeledDevice(prefix + "-bad", "n/a");
        ObjectQuerySpec spec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "%s",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "label", "ref": "{row}/label/value"}
                  ]
                }
                """.formatted("root.platform.devices." + prefix + "-*"));

        assertThatThrownBy(() -> objectQueryService.executeAggregate(spec, "sum", "label", "root.platform"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not a number")
                .hasMessageContaining("n/a");
    }

    @Test
    void aggregateMinMaxAvgFailWhenNoNumericValues() {
        String prefix = "oq-agg-none-" + System.nanoTime();
        createAmountDevice(prefix + "-empty", null);
        ObjectQuerySpec spec = amountSpec("root.platform.devices." + prefix + "-*");

        assertThat(objectQueryService.executeAggregate(spec, "sum", "amount", "root.platform"))
                .isEqualTo(0.0);
        assertThatThrownBy(() -> objectQueryService.executeAggregate(spec, "avg", "amount", "root.platform"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no numeric values");
        assertThatThrownBy(() -> objectQueryService.executeAggregate(spec, "min", "amount", "root.platform"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no numeric values");
        assertThatThrownBy(() -> objectQueryService.executeAggregate(spec, "max", "amount", "root.platform"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no numeric values");
    }

    @Test
    void scalarAggregateUsesFullMatchSetNotPage() {
        String prefix = "oq-agg-page-" + System.nanoTime();
        createAmountDevice(prefix + "-1", 1.0);
        createAmountDevice(prefix + "-2", 2.0);
        createAmountDevice(prefix + "-3", 3.0);
        createAmountDevice(prefix + "-4", 4.0);
        createAmountDevice(prefix + "-5", 5.0);
        ObjectQuerySpec spec = new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "%s",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "amount", "ref": "{row}/amount/value"}
                  ],
                  "limit": 2
                }
                """.formatted("root.platform.devices." + prefix + "-*"));

        ObjectQueryResult table = objectQueryService.execute(spec, "root.platform");
        assertThat(table.rows()).hasSize(2);
        assertThat(table.rowCount()).isEqualTo(5);
        assertThat(table.rowsTruncated()).isTrue();

        assertThat(objectQueryService.executeAggregate(spec, "count", null, "root.platform")).isEqualTo(5);
        assertThat(objectQueryService.executeAggregate(spec, "sum", "amount", "root.platform")).isEqualTo(15.0);
    }

    private ObjectQuerySpec amountSpec(String pattern) {
        return new ObjectQuerySpecParser(objectMapper).parse("""
                {
                  "from": {
                    "sourcePathPattern": "%s",
                    "objectTypes": ["DEVICE"]
                  },
                  "fields": [
                    {"name": "amount", "ref": "{row}/amount/value"}
                  ]
                }
                """.formatted(pattern));
    }

    private void createAmountDevice(String name, Double amount) {
        String path = createDevice(name);
        if (amount == null) {
            return;
        }
        DataSchema schema = DataSchema.builder("amount")
                .field("value", FieldType.DOUBLE)
                .build();
        objectManager.createVariable(
                path,
                "amount",
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of("value", amount)),
                true,
                null,
                List.of(),
                List.of()
        );
    }

    private void createLabeledDevice(String name, String label) {
        String path = createDevice(name);
        DataSchema schema = DataSchema.builder("label")
                .field("value", FieldType.STRING)
                .build();
        objectManager.createVariable(
                path,
                "label",
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of("value", label)),
                true,
                null,
                List.of(),
                List.of()
        );
    }

    private String createDevice(String name) {
        String path = "root.platform.devices." + name;
        objectManager.create(
                "root.platform.devices",
                name,
                ObjectType.DEVICE,
                name,
                "",
                null
        );
        createdPaths.add(path);
        return path;
    }
}
