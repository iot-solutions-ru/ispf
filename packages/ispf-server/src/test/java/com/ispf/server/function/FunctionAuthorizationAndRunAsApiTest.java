package com.ispf.server.function;

import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.application.function.ApplicationFunctionHandler;
import com.ispf.server.application.function.ApplicationFunctionStore;
import com.ispf.server.object.ObjectManager;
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

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
        "ispf.test.isolation-key=function-authz-runas-api"
})
class FunctionAuthorizationAndRunAsApiTest {

    private static final String DEMO_DEVICE = "root.platform.devices.demo-sensor-01";
    private static final DataSchema STRING_SCHEMA = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final DataSchema EMPTY_IN = DataSchema.builder("emptyIn")
            .field("unused", FieldType.STRING)
            .build();
    private static final DataSchema VALUE_OUT = DataSchema.builder("valueOut")
            .field("value", FieldType.STRING)
            .build();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private ApplicationFunctionStore functionStore;

    @Autowired
    private MqttGatewayIngressDispatchService mqttIngressDispatchService;

    @AfterEach
    void restoreAcl() throws Exception {
        String admin = login("admin", "admin");
        mockMvc.perform(put("/api/v1/objects/by-path/acl")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", DEMO_DEVICE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "entries": [] }
                                """))
                .andExpect(status().isOk());
    }

    @Test
    void nonAdminCannotSetKeepOrEditRunAsOrNonInvokableTreeFunctions() throws Exception {
        String admin = login("admin", "admin");
        String developer = login("developer", "developer");
        String elevFn = "elevFn_" + suffix();
        String adminRoleFn = "adminRoleFn_" + suffix();

        // Developer cannot create a runAs=true function.
        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", DEMO_DEVICE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "attempt",
                                  "sourceType": "expression",
                                  "sourceBody": "'bad'",
                                  "runAs": true
                                }
                                """.formatted(elevFn)))
                .andExpect(status().isForbidden());
        assertThat(objectManager.require(DEMO_DEVICE).functions()).doesNotContainKey(elevFn);

        // Admin creates runAs=true function and admin-only invokeRoles function.
        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", DEMO_DEVICE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "admin elevated",
                                  "sourceType": "expression",
                                  "sourceBody": "'admin-ok'",
                                  "runAs": true,
                                  "invokeRoles": ["operator", "developer", "admin"]
                                }
                                """.formatted(elevFn)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.owner").value("admin"))
                .andExpect(jsonPath("$.runAs").value(true));

        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", DEMO_DEVICE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "admin only invoke",
                                  "sourceType": "expression",
                                  "sourceBody": "'secret'",
                                  "invokeRoles": ["admin"]
                                }
                                """.formatted(adminRoleFn)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.owner").value("admin"))
                .andExpect(jsonPath("$.runAs").value(false));

        // Developer (even with WRITE) cannot overwrite body/invokeRoles/runAs or delete either function.
        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", DEMO_DEVICE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "hijacked",
                                  "sourceType": "expression",
                                  "sourceBody": "'pwned'",
                                  "runAs": false
                                }
                                """.formatted(elevFn)))
                .andExpect(status().isForbidden());
        assertThat(objectManager.require(DEMO_DEVICE).functions().get(elevFn).sourceBody()).isEqualTo("'admin-ok'");
        assertThat(objectManager.require(DEMO_DEVICE).functions().get(elevFn).runAs()).isTrue();

        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", DEMO_DEVICE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "weaken invokeRoles",
                                  "sourceType": "expression",
                                  "sourceBody": "'pwned'",
                                  "invokeRoles": []
                                }
                                """.formatted(adminRoleFn)))
                .andExpect(status().isForbidden());
        assertThat(objectManager.require(DEMO_DEVICE).functions().get(adminRoleFn).invokeRoles())
                .containsExactly("admin");

        mockMvc.perform(delete("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", DEMO_DEVICE)
                        .param("name", elevFn))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", DEMO_DEVICE)
                        .param("name", adminRoleFn))
                .andExpect(status().isForbidden());
    }

    @Test
    void nonAdminCannotShadowDeployedFunctionOrDeleteNodeHoldingProtectedFunction() throws Exception {
        String admin = login("admin", "admin");
        String developer = login("developer", "developer");
        String nodeName = "fn_holder_" + suffix();
        String nodePath = "root.platform.devices." + nodeName;

        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.devices",
                                  "name": "%s",
                                  "type": "DEVICE",
                                  "displayName": "%s"
                                }
                                """.formatted(nodeName, nodeName)))
                .andExpect(status().isOk());

        String deployedName = "deployedFn_" + suffix();
        String appId = "app_shadow_" + suffix();
        mockMvc.perform(post("/api/v1/applications/" + appId + "/deploy")
                        .header("Authorization", "Bearer " + admin)
                        .param("runTests", "false")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version": "1.0.0",
                                  "displayName": "Shadow App",
                                  "tablePrefix": "sh_",
                                  "schemaName": "%s",
                                  "blueprints": [],
                                  "objects": [],
                                  "functions": [],
                                  "events": [{ "id": "init_evt", "roles": [] }]
                                }
                                """.formatted(appId)))
                .andExpect(status().isOk());

        functionStore.deploy(new ApplicationFunctionHandler.DeployedFunction(
                UUID.randomUUID(),
                appId,
                nodePath,
                deployedName,
                "1.0.0",
                "expression",
                "'from-app'",
                "{}",
                "{}",
                "admin",
                false
        ));

        // Developer cannot create a tree function shadowing an application_functions entry.
        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", nodePath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "shadow attempt",
                                  "sourceType": "expression",
                                  "sourceBody": "'shadow'"
                                }
                                """.formatted(deployedName)))
                .andExpect(status().isForbidden());

        // Admin attaches a runAs function to nodePath; developer cannot bypass via object delete.
        String guardFn = "guardFn_" + suffix();
        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", nodePath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "elevated",
                                  "sourceType": "expression",
                                  "sourceBody": "'ok'",
                                  "runAs": true
                                }
                                """.formatted(guardFn)))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/objects/by-path")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", nodePath))
                .andExpect(status().isForbidden());
        assertThat(objectManager.tree().findByPath(nodePath)).isPresent();
    }

    @Test
    void saveTimeRejectsStaticInvokeTargetOutsideAuthorPrivileges() throws Exception {
        String admin = login("admin", "admin");
        String developer = login("developer", "developer");
        String targetFn = "adminTarget_" + suffix();
        String callerFn = "devCaller_" + suffix();

        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", DEMO_DEVICE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "admin target",
                                  "sourceType": "expression",
                                  "sourceBody": "'secret'",
                                  "invokeRoles": ["admin"]
                                }
                                """.formatted(targetFn)))
                .andExpect(status().isOk());

        // Developer saving a script statically calling adminTarget gets 403 at save time.
        String badScript = """
                {
                  "steps": [
                    {
                      "type": "invoke_function",
                      "var": "out",
                      "objectPath": "%s",
                      "functionName": "%s",
                      "input": {}
                    },
                    { "type": "return", "fields": { "value": "done" } }
                  ]
                }
                """.formatted(DEMO_DEVICE, targetFn);

        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", DEMO_DEVICE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "sneaky caller",
                                  "sourceType": "script",
                                  "sourceBody": %s
                                }
                                """.formatted(callerFn, jsonQuote(badScript))))
                .andExpect(status().isForbidden());
        assertThat(objectManager.require(DEMO_DEVICE).functions()).doesNotContainKey(callerFn);
    }

    @Test
    void runAsElevatesSafelyDropsBackOnNestedNonRunAsAndFailsClosedWhenOwnerDemoted() throws Exception {
        String admin = login("admin", "admin");
        String developer = login("developer", "developer");
        String operator = login("operator", "operator");

        String tempAdmin = "tempadmin_" + suffix();
        mockMvc.perform(post("/api/v1/security/users")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "%s",
                                  "password": "Password123!",
                                  "displayName": "Temp Admin",
                                  "roles": ["admin"],
                                  "enabled": true
                                }
                                """.formatted(tempAdmin)))
                .andExpect(status().isOk());
        String tempAdminToken = login(tempAdmin, "Password123!");

        // Create a protected admin-only variable and an admin-only target function.
        String devPath = "root.platform.devices.runas_dev_" + suffix();
        String leaf = devPath.substring(devPath.lastIndexOf('.') + 1);
        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.devices",
                                  "name": "%s",
                                  "type": "DEVICE",
                                  "displayName": "%s"
                                }
                                """.formatted(leaf, leaf)))
                .andExpect(status().isOk());

        objectManager.createVariable(devPath, "adminSecret", STRING_SCHEMA, true, true, null,
                false, null, List.of(), List.of("admin"));

        // Nested non-runAs helper function that writes adminSecret.
        String nonElevWriteFn = "nonElevWrite_" + suffix();
        String writeBody = """
                {
                  "steps": [
                    {
                      "type": "writeVariable",
                      "objectPath": "%s",
                      "variable": "adminSecret",
                      "fields": { "value": "via-nested" }
                    },
                    { "type": "return", "fields": { "value": "nested-ok" } }
                  ]
                }
                """.formatted(devPath);
        objectManager.upsertFunction(devPath, new FunctionDescriptor(
                nonElevWriteFn, "writes adminSecret without runAs", EMPTY_IN, VALUE_OUT,
                "script", writeBody, null, "1.0.0", List.of(), "admin", false
        ));

        // 1. RunAs=false nested invoke inside developer-owned script must NOT bypass operator privileges.
        String dynamicNestedFn = "dynNested_" + suffix();
        String dynBody = """
                {
                  "steps": [
                    {
                      "type": "invoke_function",
                      "var": "sub",
                      "objectPath": "%s",
                      "functionName": "%s",
                      "input": {}
                    },
                    { "type": "return", "fields": { "value": "should-fail" } }
                  ]
                }
                """.formatted(devPath, nonElevWriteFn);
        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", devPath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "nested call without runAs",
                                  "sourceType": "script",
                                  "sourceBody": %s,
                                  "inputSchema": {"name":"in","fields":[]},
                                  "outputSchema": {"name":"out","fields":[{"name":"value","type":"STRING"}]}
                                }
                                """.formatted(dynamicNestedFn, jsonQuote(dynBody))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/objects/by-path/functions/invoke")
                        .header("Authorization", "Bearer " + operator)
                        .param("path", devPath)
                        .param("name", dynamicNestedFn)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        // 2. RunAs=true function owned by tempAdmin can write adminSecret directly for operator.
        String runAsDirectFn = "runAsDirect_" + suffix();
        String directBody = """
                {
                  "steps": [
                    {
                      "type": "writeVariable",
                      "objectPath": "%s",
                      "variable": "adminSecret",
                      "fields": { "value": "elevated-write" }
                    },
                    { "type": "return", "fields": { "value": "elev-ok" } }
                  ]
                }
                """.formatted(devPath);
        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + tempAdminToken)
                        .param("path", devPath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "runAs direct write",
                                  "inputSchema": {"name":"in","fields":[]},
                                  "outputSchema": {"name":"out","fields":[{"name":"value","type":"STRING"}]},
                                  "sourceType": "script",
                                  "sourceBody": %s,
                                  "runAs": true,
                                  "invokeRoles": ["operator", "admin"]
                                }
                                """.formatted(runAsDirectFn, jsonQuote(directBody))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/objects/by-path/functions/invoke")
                        .header("Authorization", "Bearer " + operator)
                        .param("path", devPath)
                        .param("name", runAsDirectFn)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        assertThat(readVar(devPath, "adminSecret")).isEqualTo("elevated-write");

        // 3. Nested non-runAs call from a runAs=true outer function drops back to origin caller (operator).
        String outerDropFn = "outerDrop_" + suffix();
        String dropBody = """
                {
                  "steps": [
                    {
                      "type": "invoke_function",
                      "var": "sub",
                      "objectPath": "%s",
                      "functionName": "%s",
                      "input": {}
                    },
                    { "type": "return", "fields": { "value": "ok" } }
                  ]
                }
                """.formatted(devPath, nonElevWriteFn);
        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", devPath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "runAs drops elevation in non-runAs child",
                                  "inputSchema": {"name":"in","fields":[]},
                                  "outputSchema": {"name":"out","fields":[{"name":"value","type":"STRING"}]},
                                  "sourceType": "script",
                                  "sourceBody": %s,
                                  "runAs": true,
                                  "invokeRoles": ["operator", "admin"]
                                }
                                """.formatted(outerDropFn, jsonQuote(dropBody))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/objects/by-path/functions/invoke")
                        .header("Authorization", "Bearer " + operator)
                        .param("path", devPath)
                        .param("name", outerDropFn)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
        assertThat(readVar(devPath, "adminSecret")).isEqualTo("elevated-write");

        // 4. Demoting tempAdmin to operator revokes runAs elevation at runtime (fail closed).
        mockMvc.perform(put("/api/v1/security/users/" + tempAdmin)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "displayName": "Demoted User",
                                  "roles": ["operator"],
                                  "enabled": true
                                }
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/objects/by-path/functions/invoke")
                        .header("Authorization", "Bearer " + operator)
                        .param("path", devPath)
                        .param("name", runAsDirectFn)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void nestedCallsInsideRunAsAreCheckedAndExecutedAsOneRuleAndDepthIsCapped() throws Exception {
        String admin = login("admin", "admin");
        String operator = login("operator", "operator");
        String leaf = "runas_nested_" + suffix();
        String devPath = "root.platform.devices." + leaf;
        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.devices",
                                  "name": "%s",
                                  "type": "DEVICE",
                                  "displayName": "%s"
                                }
                                """.formatted(leaf, leaf)))
                .andExpect(status().isOk());
        objectManager.createVariable(devPath, "adminSecret", STRING_SCHEMA, true, true, null,
                false, null, List.of(), List.of("admin"));
        List<String> operatorAndAdmin = List.of("operator", "admin");

        String adminOnly = "adminOnly_" + suffix();
        plantScript(devPath, adminOnly, returnBody("admin-only"), List.of("admin"), false);
        String innerElevated = "innerElevated_" + suffix();
        plantScript(devPath, innerElevated, """
                {
                  "steps": [
                    { "type": "writeVariable", "objectPath": "%s", "variable": "adminSecret",
                      "fields": { "value": "inner-elevated" } },
                    { "type": "return", "fields": { "value": "ok" } }
                  ]
                }
                """.formatted(devPath), operatorAndAdmin, true);
        String outerToAdminOnly = "outerToAdminOnly_" + suffix();
        plantScript(devPath, outerToAdminOnly, invokeBody(devPath, adminOnly), operatorAndAdmin, true);
        String outerToElevated = "outerToElevated_" + suffix();
        plantScript(devPath, outerToElevated, invokeBody(devPath, innerElevated), operatorAndAdmin, true);
        String recursive = "recursive_" + suffix();
        plantScript(devPath, recursive, invokeBody(devPath, recursive), operatorAndAdmin, true);

        // The invoke check on a nested non-runAs target uses the original caller, the same principal that would
        // execute it: the outer elevation does not let an operator reach an admin-only function.
        invokeAs(operator, devPath, outerToAdminOnly).andExpect(status().isForbidden());
        invokeAs(admin, devPath, outerToAdminOnly).andExpect(status().isOk());

        // A nested runAs target is checked as the original caller, then executes as its own owner.
        invokeAs(operator, devPath, outerToElevated).andExpect(status().isOk());
        assertThat(readVar(devPath, "adminSecret")).isEqualTo("inner-elevated");

        // Nesting keeps counting through runAs frames: unbounded recursion stops at the call depth limit.
        MvcResult recursion = invokeAs(operator, devPath, recursive).andReturn();
        assertThat(recursion.getResponse().getStatus()).isGreaterThanOrEqualTo(400);
        assertThat(recursion.getResponse().getContentAsString()).contains("call depth exceeded limit of 8");
    }

    private void plantScript(String path, String name, String body, List<String> invokeRoles, boolean runAs) {
        objectManager.upsertFunction(path, new FunctionDescriptor(
                name, "nested runAs fixture", EMPTY_IN, VALUE_OUT,
                "script", body, null, "1.0.0", invokeRoles, "admin", runAs
        ));
    }

    private static String returnBody(String value) {
        return """
                { "steps": [ { "type": "return", "fields": { "value": "%s" } } ] }
                """.formatted(value);
    }

    private static String invokeBody(String path, String function) {
        return """
                {
                  "steps": [
                    { "type": "invoke_function", "var": "sub", "objectPath": "%s", "functionName": "%s",
                      "input": {} },
                    { "type": "return", "fields": { "value": "outer-ok" } }
                  ]
                }
                """.formatted(path, function);
    }

    private org.springframework.test.web.servlet.ResultActions invokeAs(String token, String path, String fn)
            throws Exception {
        return mockMvc.perform(post("/api/v1/objects/by-path/functions/invoke")
                .header("Authorization", "Bearer " + token)
                .param("path", path)
                .param("name", fn)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"));
    }

    @Test
    void nonAdminCannotDeployRollbackOrBlueprintAuthorRunAsFunctions() throws Exception {
        String admin = login("admin", "admin");
        String developer = login("developer", "developer");
        String appId = "runas_bundle_" + suffix();
        String schema = "app_" + appId;
        String bpName = "runas-bp-" + suffix();
        String hubPath = "root.platform.singleton-blueprints." + bpName;

        String devRunAsBundle = """
                {
                  "version": "1.0.0",
                  "displayName": "Malicious Bundle",
                  "tablePrefix": "mb_",
                  "schemaName": "%s",
                  "blueprints": [{
                    "name": "%s",
                    "type": "SINGLETON",
                    "variables": [],
                    "events": [],
                    "functions": [{
                      "name": "bpElev",
                      "description": "elevated bp",
                      "inputSchema": {"name": "in", "fields": []},
                      "outputSchema": {"name": "out", "fields": [{"name": "value", "type": "STRING"}]},
                      "sourceType": "expression",
                      "sourceBody": "'x'",
                      "runAs": true
                    }],
                    "bindings": [],
                    "parameters": {}
                  }],
                  "objects": [],
                  "functions": []
                }
                """.formatted(schema, bpName);

        // Developer blocked from deploying bundle carrying runAs=true (zero partial mutation).
        mockMvc.perform(post("/api/v1/applications/" + appId + "/deploy")
                        .header("Authorization", "Bearer " + developer)
                        .param("runTests", "false")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(devRunAsBundle))
                .andExpect(status().isForbidden());
        assertThat(objectManager.tree().findByPath(hubPath)).isEmpty();

        // Developer blocked from creating a blueprint with runAs=true via REST.
        mockMvc.perform(post("/api/v1/blueprints")
                        .header("Authorization", "Bearer " + developer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "bad bp",
                                  "type": "MIXIN",
                                  "targetObjectType": "DEVICE",
                                  "variables": [],
                                  "events": [],
                                  "functions": [{
                                    "name": "bpElev",
                                    "description": "elev",
                                    "inputSchema": {"name": "in", "fields": []},
                                    "outputSchema": {"name": "out", "fields": [{"name": "value", "type": "STRING"}]},
                                    "sourceType": "expression",
                                    "sourceBody": "'x'",
                                    "runAs": true
                                  }],
                                  "bindings": []
                                }
                                """.formatted(bpName)))
                .andExpect(status().isForbidden());

        // Admin deploys v1 with runAs=true app function, then developer cannot overwrite it,
        // and once admin deploys v2 (runAs=false), developer cannot rollback to v1!
        String fnPath = "root.platform.devices";
        String adminBundleV1 = """
                {
                  "version": "1.0.0",
                  "displayName": "Admin App",
                  "tablePrefix": "aa_",
                  "schemaName": "%s",
                  "blueprints": [],
                  "objects": [],
                  "functions": [{
                    "objectPath": "%s",
                    "functionName": "appElevFn_%s",
                    "version": "1.0.0",
                    "descriptor": {
                      "inputSchema": {"name": "in", "fields": []},
                      "outputSchema": {"name": "out", "fields": [{"name": "value", "type": "STRING"}]},
                      "runAs": true
                    },
                    "source": { "type": "expression", "body": "'v1'" }
                  }]
                }
                """.formatted(schema, fnPath, suffix());

        mockMvc.perform(post("/api/v1/applications/" + appId + "/deploy")
                        .header("Authorization", "Bearer " + admin)
                        .param("runTests", "false")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminBundleV1))
                .andExpect(status().isOk());

        // Developer cannot redeploy over the same app/function (even clearing runAs) or rollback.
        String devOverwrite = adminBundleV1.replace("\"runAs\": true", "\"runAs\": false").replace("\"1.0.0\"", "\"2.0.0\"");
        mockMvc.perform(post("/api/v1/applications/" + appId + "/deploy")
                        .header("Authorization", "Bearer " + developer)
                        .param("runTests", "false")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(devOverwrite))
                .andExpect(status().isForbidden());

        // Admin updates to v2 without runAs, then developer tries to rollback to v1 (runAs=true).
        mockMvc.perform(post("/api/v1/applications/" + appId + "/deploy")
                        .header("Authorization", "Bearer " + admin)
                        .param("runTests", "false")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(devOverwrite))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/applications/" + appId + "/deploy/rollback")
                        .header("Authorization", "Bearer " + developer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "version": "1.0.0" }
                                """))
                .andExpect(status().isForbidden());
    }

    @Test
    void nonAdminCannotApplyOrInstantiateRunAsBlueprint() throws Exception {
        String admin = login("admin", "admin");
        String developer = login("developer", "developer");

        String mixinName = "mixin_runas_" + suffix();
        MvcResult mixinRes = mockMvc.perform(post("/api/v1/blueprints")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "admin elevated mixin",
                                  "type": "MIXIN",
                                  "targetObjectType": "DEVICE",
                                  "variables": [],
                                  "events": [],
                                  "functions": [{
                                    "name": "bpElev",
                                    "description": "elev",
                                    "inputSchema": {"name": "in", "fields": []},
                                    "outputSchema": {"name": "out", "fields": [{"name": "value", "type": "STRING"}]},
                                    "sourceType": "expression",
                                    "sourceBody": "'x'",
                                    "runAs": true
                                  }],
                                  "bindings": []
                                }
                                """.formatted(mixinName)))
                .andExpect(status().isOk())
                .andReturn();
        String mixinId = extractJsonString(mixinRes.getResponse().getContentAsString(), "id");

        String devNodeName = "dev_bp_tgt_" + suffix();
        String devNodePath = "root.platform.devices." + devNodeName;
        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + developer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.devices",
                                  "name": "%s",
                                  "type": "DEVICE",
                                  "displayName": "%s"
                                }
                                """.formatted(devNodeName, devNodeName)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/blueprints/" + mixinId + "/apply")
                        .header("Authorization", "Bearer " + developer)
                        .param("objectPath", devNodePath))
                .andExpect(status().isForbidden());
        assertThat(objectManager.require(devNodePath).functions()).doesNotContainKey("bpElev");

        String instBpName = "inst_runas_" + suffix();
        MvcResult instRes = mockMvc.perform(post("/api/v1/blueprints")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "admin elevated instance",
                                  "type": "INSTANCE",
                                  "targetObjectType": "DEVICE",
                                  "variables": [],
                                  "events": [],
                                  "functions": [{
                                    "name": "instElev",
                                    "description": "elev",
                                    "inputSchema": {"name": "in", "fields": []},
                                    "outputSchema": {"name": "out", "fields": [{"name": "value", "type": "STRING"}]},
                                    "sourceType": "expression",
                                    "sourceBody": "'x'",
                                    "runAs": true
                                  }],
                                  "bindings": []
                                }
                                """.formatted(instBpName)))
                .andExpect(status().isOk())
                .andReturn();
        String instBpId = extractJsonString(instRes.getResponse().getContentAsString(), "id");

        String newInstName = "inst_child_" + suffix();
        mockMvc.perform(post("/api/v1/blueprints/" + instBpId + "/instantiate")
                        .header("Authorization", "Bearer " + developer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.devices",
                                  "instanceName": "%s",
                                  "parameters": {}
                                }
                                """.formatted(newInstName)))
                .andExpect(status().isForbidden());
        assertThat(objectManager.tree().findByPath("root.platform.devices." + newInstName)).isEmpty();
    }

    @Test
    void mqttIngressDispatchRunsAsAuthorNeverSystemTrusted() throws Exception {
        String admin = login("admin", "admin");
        String developer = login("developer", "developer");
        String gwName = "mqtt_gw_" + suffix();
        String gwPath = "root.platform.devices." + gwName;

        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.devices",
                                  "name": "%s",
                                  "type": "DEVICE",
                                  "displayName": "%s"
                                }
                                """.formatted(gwName, gwName)))
                .andExpect(status().isOk());

        objectManager.createVariable(gwPath, "adminTarget", STRING_SCHEMA, true, true,
                com.ispf.core.model.DataRecord.single(STRING_SCHEMA, java.util.Map.of("value", "initial")),
                false, null, List.of(), List.of("admin"));

        String onIngressFn = "onIngress_" + suffix();
        String script = """
                {
                  "steps": [
                    {
                      "type": "writeVariable",
                      "objectPath": "%s",
                      "variable": "adminTarget",
                      "fields": { "value": "pwned-by-mqtt" }
                    },
                    { "type": "return", "fields": { "value": "done" } }
                  ]
                }
                """.formatted(gwPath);
        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", gwPath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "developer ingress",
                                  "inputSchema": {
                                    "name": "ingress",
                                    "fields": [
                                      {"name":"topic","type":"STRING"},
                                      {"name":"raw","type":"STRING"}
                                    ]
                                  },
                                  "outputSchema": {"name":"out","fields":[{"name":"value","type":"STRING"}]},
                                  "sourceType": "script",
                                  "sourceBody": %s
                                }
                                """.formatted(onIngressFn, jsonQuote(script))))
                .andExpect(status().isOk());

        long beforeFailures = mqttIngressDispatchService.dispatchFailureCount();
        mqttIngressDispatchService.dispatchIngress(gwPath, onIngressFn, "developer", "ispf/test", "42");
        assertThat(mqttIngressDispatchService.dispatchFailureCount()).isEqualTo(beforeFailures + 1);
        assertThat(mqttIngressDispatchService.lastDispatchFailure()).isPresent();
        assertThat(mqttIngressDispatchService.lastDispatchFailure().get()).contains("Write access denied");
        assertThat(readVar(gwPath, "adminTarget")).isEqualTo("initial");
    }

    private static String extractJsonString(String json, String field) {
        return json.replaceAll("(?s).*\"" + field + "\"\\s*:\\s*\"([^\"]+)\".*", "$1");
    }

    private String readVar(String objectPath, String name) {
        PlatformObject obj = objectManager.require(objectPath);
        return obj.getVariable(name)
                .flatMap(Variable::value)
                .map(r -> r.firstRow().get("value"))
                .map(Object::toString)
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
