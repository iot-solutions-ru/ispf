package com.ispf.server.security;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.EventLevel;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.application.schedule.PlatformSchedulerService;
import com.ispf.server.object.BindingRuleEngine;
import com.ispf.server.object.BindingRulesService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.process.ProcessProgramRunner;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "ispf.security.rbac-enabled=true",
        "ispf.security.token-auth-enabled=true",
        "ispf.cluster.scheduler-active=true",
        "ispf.test.isolation-key=author-scoped-automation-authz"
})
class AuthorScopedAutomationAuthzApiTest {

    private static final DataSchema STRING_SCHEMA = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final DataSchema DOUBLE_SCHEMA = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private BindingRulesService bindingRulesService;

    @Autowired
    private BindingRuleEngine bindingRuleEngine;

    @Autowired
    private PlatformSchedulerService schedulerService;

    @Autowired
    private ProcessProgramRunner processProgramRunner;

    @AfterEach
    void clearSecurityContext() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    void bindingRulesRequireConfiguratorRoleStampAuthorAndEnforceAuthorAclOnEvaluation() throws Exception {
        String admin = login("admin", "admin");
        String developer = login("developer", "developer");
        String operator = login("operator", "operator");

        String deviceName = "bind_dev_" + suffix();
        String devicePath = "root.platform.devices." + deviceName;
        createDeviceWithProtectedTarget(admin, deviceName, devicePath, "adminTarget", "initial");

        // Operator cannot PUT or DELETE binding rules (tightened from ROLES_READ to ROLES_CONFIG).
        mockMvc.perform(put("/api/v1/objects/by-path/binding-rules")
                        .header("Authorization", "Bearer " + operator)
                        .param("path", devicePath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[]"))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/objects/by-path/binding-rules/any")
                        .header("Authorization", "Bearer " + operator)
                        .param("path", devicePath))
                .andExpect(status().isForbidden());

        // Admin saves an admin-authored rule.
        mockMvc.perform(put("/api/v1/objects/by-path/binding-rules")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", devicePath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                [{
                                  "id": "admin-rule",
                                  "name": "admin-rule",
                                  "enabled": true,
                                  "order": 1,
                                  "activators": { "onStartup": false, "onVariableChange": [], "periodicMs": 0 },
                                  "condition": "",
                                  "expression": "'from-admin'",
                                  "target": { "kind": "variable", "variableName": "adminTarget", "field": "value" }
                                }]
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].author").value("admin"));

        // Developer cannot drop or edit admin-rule.
        mockMvc.perform(put("/api/v1/objects/by-path/binding-rules")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", devicePath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[]"))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/objects/by-path/binding-rules/admin-rule")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", devicePath))
                .andExpect(status().isForbidden());

        // Developer adds a rule even spoofing author="admin"; server stamps author="developer".
        // Evaluating dev-rule runs as developer and cannot write writeRoles=["admin"] adminTarget!
        mockMvc.perform(put("/api/v1/objects/by-path/binding-rules")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", devicePath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                [
                                  {
                                    "id": "admin-rule",
                                    "name": "admin-rule",
                                    "enabled": false,
                                    "order": 1,
                                    "activators": { "onStartup": false, "onVariableChange": [], "periodicMs": 0 },
                                    "condition": "",
                                    "expression": "'from-admin'",
                                    "target": { "kind": "variable", "variableName": "adminTarget", "field": "value" },
                                    "author": "admin"
                                  },
                                  {
                                    "id": "dev-rule",
                                    "name": "dev-rule",
                                    "enabled": true,
                                    "order": 2,
                                    "activators": { "onStartup": true, "onVariableChange": [], "periodicMs": 0 },
                                    "condition": "",
                                    "expression": "'pwned-by-dev'",
                                    "target": { "kind": "variable", "variableName": "adminTarget", "field": "value" },
                                    "author": "admin"
                                  }
                                ]
                                """))
                .andExpect(status().isForbidden()); // Also blocks toggling admin-rule enabled=false!

        // Developer cannot add a rule targeting an already admin-restricted variable.
        mockMvc.perform(put("/api/v1/objects/by-path/binding-rules")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", devicePath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                [
                                  {
                                    "id": "admin-rule",
                                    "name": "admin-rule",
                                    "enabled": true,
                                    "order": 1,
                                    "activators": { "onStartup": false, "onVariableChange": [], "periodicMs": 0 },
                                    "condition": "",
                                    "expression": "'from-admin'",
                                    "target": { "kind": "variable", "variableName": "adminTarget", "field": "value" }
                                  },
                                  {
                                    "id": "dev-blocked",
                                    "name": "dev-blocked",
                                    "enabled": true,
                                    "order": 2,
                                    "activators": { "onStartup": true, "onVariableChange": [], "periodicMs": 0 },
                                    "condition": "",
                                    "expression": "'pwned-by-dev'",
                                    "target": { "kind": "variable", "variableName": "adminTarget", "field": "value" }
                                  }
                                ]
                                """))
                .andExpect(status().isForbidden());

        // Developer adds a rule on devRevocableVar while spoofing author="admin"; server stamps author="developer".
        // Then admin restricts devRevocableVar to writeRoles=["admin"]; runtime evaluation runs as developer and fails!
        objectManager.createVariable(devicePath, "devRevocableVar", STRING_SCHEMA, true, true,
                DataRecord.single(STRING_SCHEMA, Map.of("value", "initial")),
                false, null, List.of(), List.of());

        mockMvc.perform(put("/api/v1/objects/by-path/binding-rules")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", devicePath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                [
                                  {
                                    "id": "admin-rule",
                                    "name": "admin-rule",
                                    "enabled": true,
                                    "order": 1,
                                    "activators": { "onStartup": false, "onVariableChange": [], "periodicMs": 0 },
                                    "condition": "",
                                    "expression": "'from-admin'",
                                    "target": { "kind": "variable", "variableName": "adminTarget", "field": "value" }
                                  },
                                  {
                                    "id": "dev-rule",
                                    "name": "dev-rule",
                                    "enabled": true,
                                    "order": 2,
                                    "activators": { "onStartup": true, "onVariableChange": [], "periodicMs": 0 },
                                    "condition": "",
                                    "expression": "'pwned-by-dev'",
                                    "target": { "kind": "variable", "variableName": "devRevocableVar", "field": "value" },
                                    "author": "admin"
                                  }
                                ]
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[1].author").value("developer"));

        mockMvc.perform(patch("/api/v1/objects/by-path/variables")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", devicePath)
                        .param("name", "devRevocableVar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "readable": true, "writable": true, "readRoles": [], "writeRoles": ["admin"] }
                                """))
                .andExpect(status().isOk());

        // Reset after save-time onStartup execution so we verify post-restriction evaluation runs as developer.
        setObjectStringVar(admin, devicePath, "devRevocableVar", "initial");

        assertThat(bindingRulesService.listRules(devicePath).get(1).author()).isEqualTo("developer");
        assertThatThrownBy(() -> bindingRuleEngine.runRulesForObject(devicePath))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Write access denied");
        assertThat(readStringVar(devicePath, "devRevocableVar")).isEqualTo("initial");
    }

    @Test
    void schedulesRunAsAuthorNeverSystemAndAdminSchedulesCannotBeHijacked() throws Exception {
        String admin = login("admin", "admin");
        String developer = login("developer", "developer");
        String deviceName = "sched_dev_" + suffix();
        String devicePath = "root.platform.devices." + deviceName;
        createDeviceWithProtectedTarget(admin, deviceName, devicePath, "adminTarget", "initial");

        // Developer creates a schedule attempting write_point onto adminTarget -> runs as developer -> denied!
        String devSchedId = "dev_sched_" + suffix();
        mockMvc.perform(post("/api/v1/schedules")
                        .header("Authorization", "Bearer " + developer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "scheduleId": "%s",
                                  "appId": "test-app",
                                  "enabled": true,
                                  "intervalMs": 1000,
                                  "action": {
                                    "type": "write_point",
                                    "json": %s
                                  }
                                }
                                """.formatted(devSchedId, jsonQuote("""
                                {"objectPath":"%s","pointId":"adminTarget","value":"hijacked"}
                                """.formatted(devicePath).trim()))))
                .andExpect(status().isOk());

        // Restrict device WRITE to admin only so write_point fails under developer.
        mockMvc.perform(put("/api/v1/objects/by-path/acl")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", devicePath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "entries": [
                                    { "principalType": "ROLE", "principalId": "admin", "permission": "OWNER" },
                                    { "principalType": "ROLE", "principalId": "developer", "permission": "READ" }
                                  ]
                                }
                                """))
                .andExpect(status().isOk());

        schedulerService.tick();
        assertThat(readStringVar(devicePath, "adminTarget")).isEqualTo("initial");
        String schedError = schedulerService.list().stream()
                .filter(row -> devSchedId.equals(row.get("schedule_id")))
                .map(row -> row.get("last_error") != null ? String.valueOf(row.get("last_error")) : null)
                .findFirst()
                .orElse(null);
        assertThat(schedError).isNotBlank();
        assertThat(schedError.toLowerCase(java.util.Locale.ROOT)).containsAnyOf("denied", "forbidden");

        // Admin creates a tree schedule; developer cannot overwrite it via platform-schedules or variables or delete.
        String adminSchedId = "admin_sched_" + suffix();
        String adminSchedPath = "root.platform.schedules." + adminSchedId;
        mockMvc.perform(post("/api/v1/platform-schedules")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "scheduleId": "%s",
                                  "displayName": "Admin Schedule",
                                  "enabled": false,
                                  "intervalMs": 60000,
                                  "objectPath": "%s",
                                  "functionName": "run"
                                }
                                """.formatted(adminSchedId, devicePath)))
                .andExpect(status().isOk());
        assertThat(readStringVar(adminSchedPath, "owner")).isEqualTo("admin");

        mockMvc.perform(put("/api/v1/platform-schedules/by-path")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", adminSchedPath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "enabled": true, "intervalMs": 1000 }
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/v1/objects/by-path/variables")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", adminSchedPath)
                        .param("name", "owner")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"schema":{"name":"owner","fields":[{"name":"value","type":"STRING"}]},"rows":[{"value":"developer"}]}
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/objects/by-path")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", adminSchedPath))
                .andExpect(status().isForbidden());
    }

    @Test
    void processProgramRunsAsAuthorAndCannotBypassWriteRolesOrAdminOwnership() throws Exception {
        String admin = login("admin", "admin");
        String developer = login("developer", "developer");
        String deviceName = "pp_dev_" + suffix();
        String devicePath = "root.platform.devices." + deviceName;
        createDeviceWithProtectedTarget(admin, deviceName, devicePath, "adminNumeric", 10.0);

        // Developer creates PROCESS_PROGRAM targeting adminNumeric.
        String ppName = "dev_pp_" + suffix();
        String ppPath = "root.platform.process-programs." + ppName;
        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + developer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.process-programs",
                                  "name": "%s",
                                  "type": "PROCESS_PROGRAM",
                                  "displayName": "%s"
                                }
                                """.formatted(ppName, ppName)))
                .andExpect(status().isOk());
        assertThat(readStringVar(ppPath, "owner")).isEqualTo("developer");

        setObjectStringVar(developer, ppPath, "targetObjectPath", devicePath);
        setObjectStringVar(developer, ppPath, "outputVariable", "adminNumeric");
        setObjectStringVar(developer, ppPath, "controlExpression", "99.0");
        mockMvc.perform(put("/api/v1/objects/by-path/variables")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", ppPath)
                        .param("name", "cycleIntervalMs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"schema":{"name":"integerValue","fields":[{"name":"value","type":"INTEGER"}]},"rows":[{"value":100}]}
                                """))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/objects/by-path/variables")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", ppPath)
                        .param("name", "enabled")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"schema":{"name":"booleanValue","fields":[{"name":"value","type":"BOOLEAN"}]},"rows":[{"value":true}]}
                                """))
                .andExpect(status().isOk());

        processProgramRunner.tick();
        assertThat(readDoubleVar(devicePath, "adminNumeric")).isEqualTo(10.0);

        // Admin-owned PROCESS_PROGRAM cannot be modified, variable-written, or deleted by developer.
        String adminPpName = "admin_pp_" + suffix();
        String adminPpPath = "root.platform.process-programs." + adminPpName;
        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.process-programs",
                                  "name": "%s",
                                  "type": "PROCESS_PROGRAM",
                                  "displayName": "%s"
                                }
                                """.formatted(adminPpName, adminPpName)))
                .andExpect(status().isOk());
        assertThat(readStringVar(adminPpPath, "owner")).isEqualTo("admin");

        mockMvc.perform(put("/api/v1/objects/by-path/variables")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", adminPpPath)
                        .param("name", "controlExpression")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"schema":{"name":"stringValue","fields":[{"name":"value","type":"STRING"}]},"rows":[{"value":"1.0"}]}
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/objects/by-path")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", adminPpPath))
                .andExpect(status().isForbidden());
    }

    @Test
    void correlatorWorkflowAndVariableAclCannotBeTamperedByNonAdmin() throws Exception {
        String admin = login("admin", "admin");
        String developer = login("developer", "developer");
        String operator = login("operator", "operator");

        String deviceName = "corr_dev_" + suffix();
        String devicePath = "root.platform.devices." + deviceName;
        createDeviceWithProtectedTarget(admin, deviceName, devicePath, "adminTarget", "initial");
        PlatformObject dev = objectManager.require(devicePath);
        dev.addEvent(new EventDescriptor("ping", "", null, EventLevel.INFO));

        // Developer cannot strip writeRoles=["admin"] or delete the protected variable!
        mockMvc.perform(patch("/api/v1/objects/by-path/variables")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", devicePath)
                        .param("name", "adminTarget")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "readable": true, "writable": true, "readRoles": [], "writeRoles": [] }
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/objects/by-path/variables")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", devicePath)
                        .param("name", "adminTarget"))
                .andExpect(status().isForbidden());

        // Developer creates a correlator with SET_VARIABLE targeting adminTarget -> firing runs as developer -> denied!
        String corrName = "dev_corr_" + suffix();
        mockMvc.perform(post("/api/v1/correlators")
                        .header("Authorization", "Bearer " + developer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "objectPath": "%s",
                                  "patternType": "COUNT",
                                  "eventName": "ping",
                                  "windowSeconds": 60,
                                  "minOccurrences": 1,
                                  "cooldownSeconds": 0,
                                  "actionType": "SET_VARIABLE",
                                  "actionTarget": "adminTarget=pwned",
                                  "enabled": true
                                }
                                """.formatted(corrName, devicePath)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.owner").value("developer"));

        mockMvc.perform(post("/api/v1/events/fire")
                        .header("Authorization", "Bearer " + operator)
                        .param("objectPath", devicePath)
                        .param("eventName", "ping")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        assertThat(readStringVar(devicePath, "adminTarget")).isEqualTo("initial");

        // Admin creates an admin-owned workflow; operator manual run runs as operator (no systemTrusted);
        // developer cannot edit or delete admin-owned workflow.
        String wfName = "admin_wf_" + suffix();
        String wfPath = "root.platform.workflows." + wfName;
        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.workflows",
                                  "name": "%s",
                                  "type": "WORKFLOW",
                                  "displayName": "%s"
                                }
                                """.formatted(wfName, wfName)))
                .andExpect(status().isOk());
        assertThat(readStringVar(wfPath, "owner")).isEqualTo("admin");

        String bpmn = """
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:ispf="http://ispf.io/bpmn" id="defs" targetNamespace="http://ispf.io">
                  <process id="p1" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="setAdminVar"/>
                    <serviceTask id="setAdminVar" name="Set" ispf:action="SET_VARIABLE"
                                 ispf:targetObject="%s" ispf:variable="adminTarget" ispf:value="from-wf"/>
                    <sequenceFlow id="f2" sourceRef="setAdminVar" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(devicePath);

        mockMvc.perform(put("/api/v1/workflows/by-path/bpmn")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", wfPath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "bpmnXml": %s }
                                """.formatted(jsonQuote(bpmn))))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/v1/workflows/by-path/status")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", wfPath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "status": "ACTIVE" }
                                """))
                .andExpect(status().isOk());

        // Developer cannot overwrite or delete admin-owned workflow.
        mockMvc.perform(put("/api/v1/workflows/by-path/status")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", wfPath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "status": "DRAFT" }
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/objects/by-path")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", wfPath))
                .andExpect(status().isForbidden());

        // Operator triggers admin-owned workflow interactively -> runs as operator (caller), NOT admin!
        // Thus writing writeRoles=["admin"] adminTarget fails inside SET_VARIABLE and variable stays unchanged.
        mockMvc.perform(post("/api/v1/workflows/by-path/run")
                        .header("Authorization", "Bearer " + operator)
                        .param("path", wfPath))
                .andExpect(status().isForbidden());
        assertThat(readStringVar(devicePath, "adminTarget")).isEqualTo("initial");
    }

    private void createDeviceWithProtectedTarget(
            String adminToken,
            String deviceName,
            String devicePath,
            String varName,
            Object initialVal
    ) throws Exception {
        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.devices",
                                  "name": "%s",
                                  "type": "DEVICE",
                                  "displayName": "%s"
                                }
                                """.formatted(deviceName, deviceName)))
                .andExpect(status().isOk());
        if (initialVal instanceof Double d) {
            objectManager.createVariable(devicePath, varName, DOUBLE_SCHEMA, true, true,
                    DataRecord.single(DOUBLE_SCHEMA, Map.of("value", d)),
                    false, null, List.of(), List.of("admin"));
        } else {
            objectManager.createVariable(devicePath, varName, STRING_SCHEMA, true, true,
                    DataRecord.single(STRING_SCHEMA, Map.of("value", String.valueOf(initialVal))),
                    false, null, List.of(), List.of("admin"));
        }
    }

    private void setObjectStringVar(String token, String path, String name, String val) throws Exception {
        mockMvc.perform(put("/api/v1/objects/by-path/variables")
                        .header("Authorization", "Bearer " + token)
                        .param("path", path)
                        .param("name", name)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"schema":{"name":"stringValue","fields":[{"name":"value","type":"STRING"}]},"rows":[{"value":%s}]}
                                """.formatted(jsonQuote(val))))
                .andExpect(status().isOk());
    }

    private String readStringVar(String objectPath, String name) {
        PlatformObject obj = objectManager.require(objectPath);
        return obj.getVariable(name)
                .flatMap(Variable::value)
                .map(r -> r.firstRow().get("value"))
                .map(Object::toString)
                .orElse(null);
    }

    private Double readDoubleVar(String objectPath, String name) {
        PlatformObject obj = objectManager.require(objectPath);
        return obj.getVariable(name)
                .flatMap(Variable::value)
                .map(r -> r.firstRow().get("value"))
                .map(v -> v instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(v)))
                .orElse(null);
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "username": "%s", "password": "%s" }
                                """.formatted(username, password)))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getContentAsString()
                .replaceAll("(?s).*\"token\"\\s*:\\s*\"([^\"]+)\".*", "$1");
    }

    private static String jsonQuote(String raw) {
        return "\"" + raw
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "") + "\"";
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }
}
