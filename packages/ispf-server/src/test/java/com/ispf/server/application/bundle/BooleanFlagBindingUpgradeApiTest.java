package com.ispf.server.application.bundle;

import com.ispf.core.model.FieldType;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * An installed mini-tec {@code running} or OGP {@code machineStop} is BOOLEAN.
 * The next bundle declares the same flags as INTEGER 0/1. The object template is applied
 * before SQL bindings, so the redeploy must not fail with "writes numbers only".
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BooleanFlagBindingUpgradeApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectManager objectManager;

    @Test
    void redeployChangesBooleanFlagsToIntegerBeforeTheBindingIsSaved() throws Exception {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String appId = "flagup" + id;
        String blueprint = "flag-v1-" + id;
        String plant = "flag-plant-" + id;
        String path = "root.platform.devices." + plant + ".unit";

        mockMvc.perform(post("/api/v1/applications/" + appId + "/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bundle(appId, "1.0.0", blueprint, plant, "BOOLEAN", "false", false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"));
        assertEquals(FieldType.BOOLEAN, valueType(path, "running"));
        assertEquals(FieldType.BOOLEAN, valueType(path, "machineStop"));

        mockMvc.perform(post("/api/v1/applications/" + appId + "/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bundle(appId, "1.1.0", blueprint, plant, "INTEGER", "0", true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"))
                .andExpect(content().string(not(containsString("writes numbers only"))));
        assertEquals(FieldType.INTEGER, valueType(path, "running"));
        assertEquals(FieldType.INTEGER, valueType(path, "machineStop"));
    }

    private FieldType valueType(String path, String variable) {
        return objectManager.require(path)
                .getVariable(variable)
                .orElseThrow()
                .schema()
                .field("value")
                .orElseThrow()
                .type();
    }

    private static String bundle(
            String appId,
            String version,
            String blueprint,
            String plant,
            String valueType,
            String defaultValue,
            boolean withBindings
    ) {
        String bindings = withBindings ? """
                ,
                  "bindings": [
                    {
                      "objectPath": "root.platform.devices.%s.unit",
                      "variable": "running",
                      "query": "SELECT CASE WHEN running THEN 1 ELSE 0 END AS value FROM flag_state",
                      "refresh": "on_schedule",
                      "refreshIntervalMs": 30000
                    },
                    {
                      "objectPath": "root.platform.devices.%s.unit",
                      "variable": "machineStop",
                      "query": "SELECT CASE WHEN machine_stop THEN 1 ELSE 0 END AS value FROM flag_state",
                      "refresh": "on_schedule",
                      "refreshIntervalMs": 30000
                    }
                  ]
                """.formatted(plant, plant) : "";
        return """
                {
                  "version": "%s",
                  "displayName": "%s",
                  "schemaName": "app_%s",
                  "blueprints": [{
                    "name": "%s",
                    "type": "INSTANCE",
                    "targetObjectType": "DEVICE",
                    "variables": [{
                      "name": "running",
                      "schema": {"name": "flag", "fields": [{"name": "value", "type": "%s"}]},
                      "readable": true,
                      "writable": false,
                      "defaultValue": {"schema": {"name": "flag", "fields": [{"name": "value", "type": "%s"}]}, "rows": [{"value": %s}]}
                    }, {
                      "name": "machineStop",
                      "schema": {"name": "flag", "fields": [{"name": "value", "type": "%s"}]},
                      "readable": true,
                      "writable": false,
                      "defaultValue": {"schema": {"name": "flag", "fields": [{"name": "value", "type": "%s"}]}, "rows": [{"value": %s}]}
                    }]
                  }],
                  "objects": [
                    {"parentPath": "root.platform.devices", "name": "%s", "type": "CUSTOM", "displayName": "Plant"},
                    {"parentPath": "root.platform.devices.%s", "name": "unit", "type": "DEVICE", "displayName": "Unit", "templateId": "%s"}
                  ]%s
                }
                """.formatted(
                version, appId, appId, blueprint,
                valueType, valueType, defaultValue,
                valueType, valueType, defaultValue,
                plant, plant, blueprint,
                bindings
        );
    }
}
