package com.ispf.server.tenant;

import com.ispf.core.binding.BindingActivators;
import com.ispf.core.binding.BindingRule;
import com.ispf.core.binding.BindingTarget;
import com.ispf.core.binding.BindingVariableRef;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.EventLevel;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.alert.AlarmShelf;
import com.ispf.server.alert.AlarmShelfService;
import com.ispf.server.alert.AlertRule;
import com.ispf.server.alert.AlertRuleService;
import com.ispf.server.automation.AutomationTreeService;
import com.ispf.server.history.VariableHistoryService;
import com.ispf.server.object.BindingDependencyIndex;
import com.ispf.server.object.BindingRuleEngine;
import com.ispf.server.object.BindingRulesService;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end regression suite proving core {@link ObjectTreeTenantContext} / {@link com.ispf.core.object.ObjectTree}
 * tenant tree isolation across HTTP endpoints, object queries, alerts, correlators, alarm shelves,
 * variable history, bindings, and background/unscoped evaluators.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "ispf.security.rbac-enabled=true",
        "ispf.security.token-auth-enabled=true"
})
class TenantCoreIsolationE2ETest {

    private static final DataSchema DOUBLE_VALUE = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();
    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final DataSchema EVENT_PAYLOAD = DataSchema.builder("overheatPayload")
            .field("value", FieldType.STRING)
            .build();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectManager objectManager;
    @Autowired
    private AlertRuleService alertRuleService;
    @Autowired
    private AutomationTreeService automationTreeService;
    @Autowired
    private AlarmShelfService alarmShelfService;
    @Autowired
    private BindingRulesService bindingRulesService;
    @Autowired
    private BindingDependencyIndex bindingDependencyIndex;
    @Autowired
    private BindingRuleEngine bindingRuleEngine;
    @Autowired
    private VariableHistoryService variableHistoryService;

    @Test
    void enforcesCoreIsolationAcrossHttpAndBackgroundEngines() throws Exception {
        String suffix = Long.toHexString(System.nanoTime()).substring(0, 6);
        String alpha = "alpha" + suffix;
        String beta = "beta" + suffix;
        String alphaAdmin = alpha + "-admin";
        String betaAdmin = beta + "-admin";

        String globalAdminToken = login("admin", "admin");
        createTenant(globalAdminToken, alpha, "Alpha Corp", "alpha-secret");
        createTenant(globalAdminToken, beta, "Beta Corp", "beta-secret");

        String globalSensorPath = createDeviceWithTempAndEvent(
                "root.platform.devices",
                "global-only-" + suffix,
                77.7
        );
        String alphaAdminToken = login(alphaAdmin, "alpha-secret");
        String betaAdminToken = login(betaAdmin, "beta-secret");

        String alphaSensorCanonical = ObjectTreeTenantContext.callWithTenant(alpha, () ->
                createDeviceWithTempAndEvent("root.platform.devices", "sensor-a", 25.0));
        String betaSensorCanonical = ObjectTreeTenantContext.callWithTenant(beta, () ->
                createDeviceWithTempAndEvent("root.platform.devices", "sensor-b", 99.9));

        PlatformObject betaSensorNode = objectManager.require(betaSensorCanonical);
        PlatformObject globalSensorNode = objectManager.require(globalSensorPath);

        // 1. Core ObjectTree isolation: by-id, by-path, prefix, childrenOf("root"), traversal
        ObjectTreeTenantContext.runWithTenant(alpha, () -> {
            assertThat(objectManager.tree().findById(betaSensorNode.id())).isEmpty();
            assertThat(objectManager.tree().findById(globalSensorNode.id())).isEmpty();
            assertThat(objectManager.tree().findByPath(betaSensorCanonical)).isEmpty();
            assertThat(objectManager.tree().findByPath(globalSensorPath)).isEmpty();
            assertThat(objectManager.tree().findByPath("root.tenant." + beta)).isEmpty();
            assertThat(objectManager.tree().findByPath("root.platform.devices..sensor-a")).isEmpty();
            assertThat(objectManager.tree().findByPath("root.platform.devices/sensor-a")).isEmpty();
            assertThat(objectManager.tree().findByPathPrefix("root.tenant." + beta)).isEmpty();
            assertThat(objectManager.tree().childrenOf("root"))
                    .extracting(PlatformObject::path)
                    .containsExactly("root.tenant." + alpha + ".platform");
            assertThat(objectManager.tree().all())
                    .extracting(PlatformObject::path)
                    .noneMatch(p -> p.contains("tenant." + beta) || p.equals(globalSensorPath));
        });

        // 2. End-to-end HTTP alert-rule creation: cross-tenant and global-only targetObjectPath fail with 404 (not found)
        mockMvc.perform(post("/api/v1/alert-rules")
                        .header("Authorization", "Bearer " + alphaAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "cross-tenant-beta-%s",
                                  "objectPath": "%s",
                                  "watchVariable": "temperature",
                                  "conditionExpr": "self.temperature[\\"value\\"] > 50.0",
                                  "eventName": "overheat",
                                  "enabled": true,
                                  "edgeTrigger": false
                                }
                                """.formatted(suffix, betaSensorCanonical)))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/alert-rules")
                        .header("Authorization", "Bearer " + alphaAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "cross-global-%s",
                                  "objectPath": "%s",
                                  "watchVariable": "temperature",
                                  "conditionExpr": "self.temperature[\\"value\\"] > 50.0",
                                  "eventName": "overheat",
                                  "enabled": true,
                                  "edgeTrigger": false
                                }
                                """.formatted(suffix, globalSensorPath)))
                .andExpect(status().isNotFound());

        // Legitimate virtual-root alert rule for Alpha succeeds and binds to Alpha's canonical device.
        mockMvc.perform(post("/api/v1/alert-rules")
                        .header("Authorization", "Bearer " + alphaAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "alpha-temp-high-%s",
                                  "objectPath": "root.platform.devices.sensor-a",
                                  "watchVariable": "temperature",
                                  "conditionExpr": "self.temperature[\\"value\\"] > 80.0",
                                  "eventName": "alphaHighTemp",
                                  "enabled": true,
                                  "edgeTrigger": false
                                }
                                """.formatted(suffix)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.objectPath").value(alphaSensorCanonical));

        // 3. End-to-end HTTP correlator creation: cross-tenant target is 404, same as alert rules, and never creates a correlator
        mockMvc.perform(post("/api/v1/correlators")
                        .header("Authorization", "Bearer " + alphaAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "cross-corr-%s",
                                  "objectPath": "%s",
                                  "patternType": "COUNT",
                                  "eventName": "overheat",
                                  "windowSeconds": 60,
                                  "minOccurrences": 1,
                                  "cooldownSeconds": 0,
                                  "sequenceGapSeconds": 0,
                                  "actionType": "FIRE_EVENT",
                                  "actionTarget": "overheat",
                                  "enabled": true
                                }
                                """.formatted(suffix, betaSensorCanonical)))
                .andExpect(status().isNotFound());

        // 4. End-to-end HTTP search cannot leak Beta or global objects to Alpha
        mockMvc.perform(get("/api/v1/objects/search")
                        .header("Authorization", "Bearer " + alphaAdminToken)
                        .param("q", "sensor-b"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchCount").value(0));

        mockMvc.perform(get("/api/v1/objects/search")
                        .header("Authorization", "Bearer " + alphaAdminToken)
                        .param("q", "global-only-" + suffix))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchCount").value(0));

        mockMvc.perform(get("/api/v1/objects/search")
                        .header("Authorization", "Bearer " + alphaAdminToken)
                        .param("q", "sensor-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.objects[*].path", hasItem("root.platform.devices.sensor-a")))
                .andExpect(jsonPath("$.objects[*].path", not(hasItem(alphaSensorCanonical))));

        // 5. Alarm shelf isolation: Beta's shelf is invisible to Alpha and unshelve returns 404
        AlarmShelf betaShelf = ObjectTreeTenantContext.callWithTenant(beta, () ->
                alarmShelfService.shelve(new AlarmShelfService.ShelveAlarmRequest(
                        "root.platform.devices.sensor-b",
                        "overheat",
                        null,
                        15,
                        "Beta maintenance"
                )));

        mockMvc.perform(get("/api/v1/alarm-shelves")
                        .header("Authorization", "Bearer " + alphaAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", not(hasItem(betaShelf.id()))));

        mockMvc.perform(delete("/api/v1/alarm-shelves/" + betaShelf.id())
                        .header("Authorization", "Bearer " + alphaAdminToken))
                .andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString(beta))));

        // 6. Background/unscoped AlertRule evaluation confines rule to owner's tenant partition
        AlertRule forgedBetaAlert = ObjectTreeTenantContext.callWithTenant(alpha, () ->
                alertRuleService.create(new AlertRuleService.CreateAlertRuleRequest(
                        "forged-beta-ref-" + suffix,
                        "root.platform.devices.sensor-a",
                        "temperature",
                        "self.temperature[\"value\"] > 50.0",
                        "forgedRaised",
                        null,
                        true,
                        false,
                        0,
                        false,
                        "HIGH",
                        false,
                        null,
                        null,
                        null,
                        null,
                        0,
                        0,
                        null,
                        null
                )));
        // Simulate forged/legacy persisted targetObjectPath pointing into Beta (runs while unscoped in background).
        objectManager.setVariableValue(
                forgedBetaAlert.id(),
                "targetObjectPath",
                DataRecord.single(STRING_VALUE, Map.of("value", betaSensorCanonical))
        );
        AlertRule tamperedRule = alertRuleService.get(forgedBetaAlert.id());
        assertThat(ObjectTreeTenantContext.current().isUnscoped()).isTrue();
        alertRuleService.evaluateRule(tamperedRule);
        assertThat(alertRuleService.get(forgedBetaAlert.id()).lastConditionMet()).isNotEqualTo(Boolean.TRUE);

        // Positive check: Alpha's legitimate alert rule evaluates and triggers when Alpha's sensor rises.
        objectManager.setVariableValue(
                alphaSensorCanonical,
                "temperature",
                DataRecord.single(DOUBLE_VALUE, Map.of("value", 95.0))
        );
        AlertRule alphaValidRule = automationTreeService.listAlertRules().stream()
                .filter(rule -> rule.name().equals("alpha-temp-high-" + suffix))
                .findFirst()
                .orElseThrow();
        alertRuleService.evaluateRule(alphaValidRule);
        assertThat(alertRuleService.get(alphaValidRule.id()).lastConditionMet()).isTrue();

        // 7. Background BindingRuleEngine & VariableHistory isolation
        ObjectTreeTenantContext.runWithTenant(alpha, () -> {
            objectManager.createVariable(
                    "root.platform.devices.sensor-a",
                    "copiedTemp",
                    DOUBLE_VALUE,
                    true,
                    false,
                    DataRecord.single(DOUBLE_VALUE, Map.of("value", -1.0)),
                    false,
                    null
            );
            BindingRule crossTenantRule = new BindingRule(
                    "cross-ref-rule",
                    "copiedTemp",
                    true,
                    0,
                    new BindingActivators(false, List.of(new BindingVariableRef(betaSensorCanonical, "temperature")), null, 0),
                    "",
                    "read(\"" + betaSensorCanonical + "/temperature\")",
                    new BindingTarget("copiedTemp", "value")
            );
            assertThatThrownBy(() -> bindingRulesService.saveRules("root.platform.devices.sensor-a", List.of(crossTenantRule)))
                    .isInstanceOf(RuntimeException.class);
        });

        // Even if a cross-tenant ref rule is saved directly into metadata, background evaluation cannot read Beta.
        BindingRule forcedRule = new BindingRule(
                "forced-cross-ref",
                "copiedTemp",
                true,
                0,
                new BindingActivators(false, List.of(new BindingVariableRef(alphaSensorCanonical, "temperature")), null, 0),
                "",
                "read(\"" + betaSensorCanonical + "/temperature\")",
                new BindingTarget("copiedTemp", "value")
        );
        bindingRulesService.saveRulesAllowingUnresolvedPlaceholders(alphaSensorCanonical, List.of(forcedRule));
        bindingDependencyIndex.rebuild(alphaSensorCanonical);
        bindingRuleEngine.onVariableChanged(alphaSensorCanonical, alphaSensorCanonical, "temperature");
        double copiedValue = ((Number) objectManager.require(alphaSensorCanonical)
                .getVariable("copiedTemp")
                .orElseThrow()
                .value()
                .orElseThrow()
                .firstRow()
                .get("value")).doubleValue();
        assertThat(copiedValue).isEqualTo(-1.0);

        ObjectTreeTenantContext.runWithTenant(alpha, () -> {
            assertThatThrownBy(() -> variableHistoryService.query(
                    betaSensorCanonical,
                    "temperature",
                    "value",
                    Instant.now().minusSeconds(3600),
                    Instant.now(),
                    10
            )).isInstanceOf(ObjectNotFoundException.class);

            assertThatThrownBy(() -> variableHistoryService.query(
                    globalSensorPath,
                    "temperature",
                    "value",
                    Instant.now().minusSeconds(3600),
                    Instant.now(),
                    10
            )).isInstanceOf(ObjectNotFoundException.class);

            var alphaHistory = variableHistoryService.query(
                    "root.platform.devices.sensor-a",
                    "temperature",
                    "value",
                    Instant.now().minusSeconds(3600),
                    Instant.now(),
                    10
            );
            assertThat(alphaHistory.objectPath()).isEqualTo(alphaSensorCanonical);
        });
    }

    private String createDeviceWithTempAndEvent(String parentPath, String name, double initialTemp) {
        PlatformObject created = objectManager.create(parentPath, name, ObjectType.DEVICE, name, "", null);
        String canonical = created.path();
        objectManager.createVariable(
                canonical,
                "temperature",
                DOUBLE_VALUE,
                true,
                true,
                DataRecord.single(DOUBLE_VALUE, Map.of("value", initialTemp)),
                true,
                7
        );
        objectManager.upsertEvent(canonical, new EventDescriptor(
                "overheat",
                "Overheat",
                EVENT_PAYLOAD,
                EventLevel.WARNING
        ));
        return canonical;
    }

    private void createTenant(String adminToken, String tenantId, String displayName, String password)
            throws Exception {
        mockMvc.perform(post("/api/v1/tenants")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "%s",
                                  "displayName": "%s",
                                  "enabled": true,
                                  "adminPassword": "%s"
                                }
                                """.formatted(tenantId, displayName, password)))
                .andExpect(status().isOk());
    }

    private String login(String username, String password) throws Exception {
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "username": "%s", "password": "%s" }
                                """.formatted(username, password)))
                .andExpect(status().isOk())
                .andReturn();
        return login.getResponse().getContentAsString()
                .replaceAll("(?s).*\"token\"\\s*:\\s*\"([^\"]+)\".*", "$1");
    }
}
