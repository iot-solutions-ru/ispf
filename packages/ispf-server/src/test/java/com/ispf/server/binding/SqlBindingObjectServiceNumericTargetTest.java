package com.ispf.server.binding;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.Variable;
import com.ispf.server.datasource.DataSourceObjectService;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SqlBindingObjectServiceNumericTargetTest {

    private static final DataSchema STRING_SCHEMA = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final DataSchema DOUBLE_SCHEMA = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();
    private static final DataSchema INTEGER_SCHEMA = DataSchema.builder("integerValue")
            .field("value", FieldType.INTEGER)
            .build();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private SqlBindingObjectService sqlBindingObjectService;

    @Autowired
    private DataSourceObjectService dataSourceObjectService;

    @Test
    void stringTargetIsRejectedAndNumericOrMissingTargetsAreAccepted() throws Exception {
        String target = device("num-target");
        String dataSource = dataSource();
        objectManager.createVariable(target, "label", STRING_SCHEMA, true, true,
                DataRecord.single(STRING_SCHEMA, Map.of("value", "ok")), false, null);
        objectManager.createVariable(target, "level", DOUBLE_SCHEMA, true, true,
                DataRecord.single(DOUBLE_SCHEMA, Map.of("value", 1.0)), false, null);
        objectManager.createVariable(target, "count", INTEGER_SCHEMA, true, true,
                DataRecord.single(INTEGER_SCHEMA, Map.of("value", 1)), false, null);

        String rejectedId = "reject-" + suffix();
        mockMvc.perform(post("/api/v1/sql-bindings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(rejectedId, target, "label", dataSource)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(
                        "SQL binding writes numbers only; variable " + target + ".label has type STRING. "
                                + "Use a numeric status code, or write it from a function."));
        assertThat(objectManager.tree().findByPath(sqlBindingObjectService.pathForBindingId(rejectedId))).isEmpty();

        sqlBindingObjectService.upsert(binding("dbl-" + suffix(), target, "level", dataSource));
        sqlBindingObjectService.upsert(binding("int-" + suffix(), target, "count", dataSource));

        String createdId = "new-" + suffix();
        sqlBindingObjectService.upsert(binding(createdId, target, "fresh", dataSource));
        Variable created = objectManager.require(target).getVariable("fresh").orElseThrow();
        assertThat(created.schema().field("value").orElseThrow().type()).isEqualTo(FieldType.DOUBLE);
        assertThat(created.value().orElseThrow().firstRow()).containsEntry("value", 0.0);
    }

    @Test
    void systemWriteOfDoubleIntoWritableStringIsStoredAsText() {
        String target = device("str-write");
        objectManager.createVariable(target, "label", STRING_SCHEMA, true, true,
                DataRecord.single(STRING_SCHEMA, Map.of("value", "0")), false, null);

        objectManager.setSystemVariableValue(
                target,
                "label",
                DataRecord.single(DOUBLE_SCHEMA, Map.of("value", 42.0))
        );

        Variable variable = objectManager.require(target).getVariable("label").orElseThrow();
        assertThat(variable.schema().field("value").orElseThrow().type()).isEqualTo(FieldType.STRING);
        assertThat(variable.value().orElseThrow().schema().field("value").orElseThrow().type())
                .isEqualTo(FieldType.STRING);
        assertThat(variable.value().orElseThrow().firstRow()).containsEntry("value", "42.0");
    }

    @Test
    void systemWriteOfDoubleIntoReadOnlyStringReplacesTheValueRecord() {
        String target = device("str-ro");
        objectManager.createVariable(target, "label", STRING_SCHEMA, true, false,
                DataRecord.single(STRING_SCHEMA, Map.of("value", "0")), false, null);

        objectManager.setSystemVariableValue(
                target,
                "label",
                DataRecord.single(DOUBLE_SCHEMA, Map.of("value", 42.0))
        );

        Variable variable = objectManager.require(target).getVariable("label").orElseThrow();
        assertThat(variable.schema().field("value").orElseThrow().type()).isEqualTo(FieldType.STRING);
        assertThat(variable.value().orElseThrow().schema().field("value").orElseThrow().type())
                .isEqualTo(FieldType.DOUBLE);
        assertThat(variable.value().orElseThrow().firstRow()).containsEntry("value", 42.0);
    }

    private String device(String prefix) {
        String name = prefix + "-" + suffix();
        objectManager.create("root.platform.devices", name, ObjectType.DEVICE, name, "", null);
        return "root.platform.devices." + name;
    }

    private String dataSource() {
        String name = "num-ds-" + suffix();
        dataSourceObjectService.ensureDataSource(name, name, "app_" + name.replace('-', '_'), "");
        return dataSourceObjectService.pathForNodeName(name);
    }

    private static SqlBindingObjectService.BindingDefinition binding(
            String id,
            String target,
            String variable,
            String dataSource
    ) {
        return new SqlBindingObjectService.BindingDefinition(
                null,
                id,
                target,
                variable,
                dataSource,
                "SELECT 1 AS value",
                "value",
                "manual",
                30_000L,
                "",
                "",
                false,
                null
        );
    }

    private static String body(String id, String target, String variable, String dataSource) {
        return """
                {
                  "bindingId": "%s",
                  "targetObjectPath": "%s",
                  "variable": "%s",
                  "dataSourcePath": "%s",
                  "query": "SELECT 1 AS value",
                  "valueField": "value",
                  "refresh": "manual",
                  "enabled": false
                }
                """.formatted(id, target, variable, dataSource);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }
}
