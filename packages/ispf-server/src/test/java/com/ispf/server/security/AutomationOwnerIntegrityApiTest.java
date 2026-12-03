package com.ispf.server.security;

import com.ispf.core.binding.BindingRulesConstants;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.server.application.function.ApplicationFunctionHandler;
import com.ispf.server.application.function.ApplicationFunctionRuntime;
import com.ispf.server.application.function.ApplicationFunctionStore;
import com.ispf.server.application.schedule.PlatformSchedulerService;
import com.ispf.server.object.AutomationOwnerBackfill;
import com.ispf.server.object.BindingRulesService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.plugin.blueprint.BlueprintBindingRulesMerger;
import com.ispf.server.plugin.blueprint.BlueprintPersistenceService;
import com.ispf.server.spi.AuthorInvocationScope;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Owner integrity for user-authored automation and elevated functions: owners cannot be spoofed through
 * payloads, unknown or deleted authors never fall back to a role, legacy owner-less artifacts are backfilled
 * once, and a deployed runAs function without an owner is denied.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "ispf.security.rbac-enabled=true",
        "ispf.security.token-auth-enabled=true",
        "ispf.cluster.scheduler-active=true",
        "ispf.test.isolation-key=automation-owner-integrity"
})
class AutomationOwnerIntegrityApiTest {

    private static final String DEVICES = "root.platform.devices";
    private static final DataSchema STRING_SCHEMA = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private AuthorPrincipalResolver resolver;

    @Autowired
    private ApplicationFunctionStore functionStore;

    @Autowired
    private ApplicationFunctionRuntime applicationFunctionRuntime;

    @Autowired
    private BlueprintRegistry blueprintRegistry;

    @Autowired
    private BlueprintPersistenceService blueprintPersistence;

    @Autowired
    private BlueprintBindingRulesMerger rulesMerger;

    @Autowired
    private BindingRulesService bindingRulesService;

    @Autowired
    private PlatformSchedulerService schedulerService;

    @Autowired
    private AutomationOwnerBackfill ownerBackfill;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void deletedOrUnknownAuthorsRunWithNoRolesAndNamesAloneNeverGrantAdmin() throws Exception {
        String admin = login("admin", "admin");
        String author = "gone_" + suffix();
        createUser(admin, author, "developer");

        Authentication live = resolver.resolveAuthorPrincipal(author, DEVICES);
        assertThat(roleNames(live)).contains("ROLE_developer");

        String devicePath = createDevice(admin, "del_author_" + suffix());
        String authorToken = login(author, "Password123!");
        String schedId = "gone_sched_" + suffix();
        mockMvc.perform(post("/api/v1/schedules")
                        .header("Authorization", "Bearer " + authorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "scheduleId": "%s",
                                  "appId": "test-app",
                                  "enabled": true,
                                  "intervalMs": 1000,
                                  "action": { "type": "write_point", "json": %s }
                                }
                                """.formatted(schedId, jsonQuote("""
                                {"objectPath":"%s","pointId":"target","value":"written-by-ghost"}
                                """.formatted(devicePath).trim()))))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/security/users/" + author)
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().is2xxSuccessful());

        Authentication deleted = resolver.resolveAuthorPrincipal(author, DEVICES);
        assertThat(deleted.getName()).isEqualTo("ispf:unowned");
        assertThat(deleted.getAuthorities()).isEmpty();
        Authentication ownerless = resolver.resolveAuthorPrincipal("  ", DEVICES);
        assertThat(ownerless.getName()).isEqualTo("ispf:unowned");
        assertThat(ownerless.getAuthorities()).isEmpty();

        schedulerService.tick();
        assertThat(readStringVar(devicePath, "target")).isEqualTo("initial");
        assertThat(scheduleLastError(schedId)).isNotBlank();

        // Only stored admins and the server-assigned system owner count as admin owners.
        assertThat(resolver.isAdminOwner("admin")).isTrue();
        assertThat(resolver.isAdminOwner(AuthorInvocationScope.SYSTEM_OWNER)).isTrue();
        assertThat(resolver.isAdminOwner("system")).isFalse();
        assertThat(resolver.isAdminOwner("root")).isFalse();
        assertThat(resolver.isAdminOwner(author)).isFalse();
    }

    @Test
    void spoofedOwnersInBundlesBlueprintsAndTreeFunctionsAreReplacedByTheCaller() throws Exception {
        String admin = login("admin", "admin");
        String developer = login("developer", "developer");
        String devicePath = createDevice(admin, "spoof_dev_" + suffix());
        String appId = "spoof_app_" + suffix();
        String bpName = "spoof-bp-" + suffix();
        String bundleFn = "bundleFn_" + suffix();

        mockMvc.perform(post("/api/v1/applications/" + appId + "/deploy")
                        .header("Authorization", "Bearer " + developer)
                        .param("runTests", "false")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version": "1.0.0",
                                  "displayName": "Spoof Bundle",
                                  "tablePrefix": "sp_",
                                  "schemaName": "app_%s",
                                  "blueprints": [{
                                    "name": "%s",
                                    "type": "MIXIN",
                                    "targetObjectType": "DEVICE",
                                    "variables": [],
                                    "events": [],
                                    "functions": [
                                      {
                                        "name": "claimsAdmin",
                                        "inputSchema": {"name": "in", "fields": []},
                                        "outputSchema": {"name": "out", "fields": [{"name": "value", "type": "STRING"}]},
                                        "sourceType": "expression",
                                        "sourceBody": "'a'",
                                        "owner": "admin"
                                      },
                                      {
                                        "name": "claimsSystem",
                                        "inputSchema": {"name": "in", "fields": []},
                                        "outputSchema": {"name": "out", "fields": [{"name": "value", "type": "STRING"}]},
                                        "sourceType": "expression",
                                        "sourceBody": "'s'",
                                        "owner": "ispf:system"
                                      }
                                    ],
                                    "bindings": [],
                                    "parameters": {}
                                  }],
                                  "objects": [],
                                  "functions": [{
                                    "objectPath": "%s",
                                    "functionName": "%s",
                                    "version": "1.0.0",
                                    "owner": "admin",
                                    "descriptor": {
                                      "inputSchema": {"name": "in", "fields": []},
                                      "outputSchema": {"name": "out", "fields": [{"name": "value", "type": "STRING"}]},
                                      "owner": "admin"
                                    },
                                    "source": { "type": "expression", "body": "'b'" }
                                  }]
                                }
                                """.formatted(appId, bpName, devicePath, bundleFn)))
                .andExpect(status().isOk());

        ApplicationFunctionHandler.DeployedFunction deployed =
                functionStore.findLatest(devicePath, bundleFn).orElseThrow();
        assertThat(deployed.owner()).isEqualTo("developer");
        assertThat(deployed.runAs()).isFalse();
        assertThat(objectManager.require(devicePath).functions().get(bundleFn).owner()).isEqualTo("developer");
        assertThat(blueprintRegistry.findByName(bpName).orElseThrow().functions())
                .extracting(FunctionDescriptor::owner)
                .containsOnly("developer");

        String treeFn = "treeFn_" + suffix();
        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + developer)
                        .param("path", devicePath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "spoof",
                                  "sourceType": "expression",
                                  "sourceBody": "'t'",
                                  "owner": "admin"
                                }
                                """.formatted(treeFn)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.owner").value("developer"));

        // Even an admin cannot hand out the server-only system owner.
        String adminFn = "adminFn_" + suffix();
        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", devicePath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "system claim",
                                  "sourceType": "expression",
                                  "sourceBody": "'x'",
                                  "owner": "ispf:system",
                                  "runAs": true
                                }
                                """.formatted(adminFn)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.owner").value("admin"));
    }

    @Test
    void deployedRunAsFunctionWithoutStoredAdminOwnerIsDeniedAndNeverBorrowsTheTreeOwner() throws Exception {
        String admin = login("admin", "admin");
        String operator = login("operator", "operator");
        String devicePath = createDevice(admin, "legacy_runas_" + suffix());
        String appId = "legacy_runas_app_" + suffix();
        deployEmptyApp(admin, appId);

        String ownerless = "ownerless_" + suffix();
        String namedSystem = "namedSystem_" + suffix();
        String storedAdmin = "storedAdmin_" + suffix();
        for (String fn : List.of(ownerless, namedSystem, storedAdmin)) {
            plantElevatedTreeDescriptorWithoutBody(devicePath, fn);
        }
        deployRow(appId, devicePath, ownerless, null);
        deployRow(appId, devicePath, namedSystem, "system");
        deployRow(appId, devicePath, storedAdmin, "admin");

        invoke(operator, devicePath, ownerless).andExpect(status().isForbidden());
        invoke(operator, devicePath, namedSystem).andExpect(status().isForbidden());
        invoke(operator, devicePath, storedAdmin).andExpect(status().isOk());
    }

    @Test
    void deployedRowElevationIsNeverCopiedOntoATreeBodyAndMirrorsTakeTheRowExactly() throws Exception {
        String admin = login("admin", "admin");
        String devicePath = createDevice(admin, "mirror_sync_" + suffix());
        String appId = "mirror_sync_app_" + suffix();
        deployEmptyApp(admin, appId);
        DataSchema in = DataSchema.builder("in").build();
        DataSchema out = DataSchema.builder("out").field("value", FieldType.STRING).build();

        String treeBody = "treeBody_" + suffix();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "developer", "jwt", List.of(new SimpleGrantedAuthority("ROLE_developer"))));
        objectManager.upsertFunction(devicePath, new FunctionDescriptor(
                treeBody, "developer-authored", in, out, "script",
                "{\"steps\":[{\"type\":\"return\",\"fields\":{\"value\":\"tree\"}}]}", null, "1.0.0",
                List.of("operator", "admin"), null, false
        ));
        SecurityContextHolder.clearContext();
        assertThat(objectManager.require(devicePath).functions().get(treeBody).owner()).isEqualTo("developer");
        deployRow(appId, devicePath, treeBody, "admin", true);
        applicationFunctionRuntime.invoke(devicePath, treeBody, DataRecord.empty(in));
        FunctionDescriptor afterBodySync = objectManager.require(devicePath).functions().get(treeBody);
        assertThat(afterBodySync.owner()).isEqualTo("developer");
        assertThat(afterBodySync.runAs()).isFalse();

        String mirror = "mirror_" + suffix();
        plantElevatedTreeDescriptorWithoutBody(devicePath, mirror);
        deployRow(appId, devicePath, mirror, null, false);
        applicationFunctionRuntime.invoke(devicePath, mirror, DataRecord.empty(in));
        FunctionDescriptor afterMirrorSync = objectManager.require(devicePath).functions().get(mirror);
        assertThat(afterMirrorSync.owner()).isNull();
        assertThat(afterMirrorSync.runAs()).isFalse();
    }

    @Test
    void ownerlessLegacyAutomationIsBackfilledOnceFromLastEditorOrSystemOwner() throws Exception {
        String admin = login("admin", "admin");
        String devicePath = createDevice(admin, "legacy_rules_" + suffix());
        String editedSched = createTreeSchedule(admin, "legacy_edited_" + suffix(), devicePath);
        String orphanSched = createTreeSchedule(admin, "legacy_orphan_" + suffix(), devicePath);

        mockMvc.perform(put("/api/v1/objects/by-path/binding-rules")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", devicePath)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                [{
                                  "id": "legacy-rule",
                                  "name": "legacy-rule",
                                  "enabled": true,
                                  "order": 1,
                                  "activators": { "onStartup": false, "onVariableChange": [], "periodicMs": 0 },
                                  "condition": "",
                                  "expression": "'legacy'",
                                  "target": { "kind": "variable", "variableName": "target", "field": "value" }
                                }]
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].author").value("admin"));

        // Reproduce pre-V104 state: no owner, no rule author.
        clearStringVar(editedSched, "owner");
        clearStringVar(orphanSched, "owner");
        String rulesJson = readStringVar(devicePath, BindingRulesConstants.RULES_VARIABLE);
        Variable rulesVar = objectManager.require(devicePath).getVariable(BindingRulesConstants.RULES_VARIABLE)
                .orElseThrow();
        objectManager.upsertSystemVariable(devicePath, BindingRulesConstants.RULES_VARIABLE, rulesVar.schema(),
                DataRecord.single(rulesVar.schema(), Map.of("value",
                        rulesJson.replace("\"author\":\"admin\"", "\"author\":null"))));
        assertThat(readStringVar(devicePath, BindingRulesConstants.RULES_VARIABLE)).doesNotContain("\"author\":\"");
        objectManager.require(editedSched).setLastChangedBy("developer");
        objectManager.require(orphanSched).setLastChangedBy("deleted_" + suffix());
        objectManager.require(devicePath).setLastChangedBy("developer");

        assertThat(resolver.resolveAuthorPrincipal(readStringVar(editedSched, "owner"), editedSched)
                .getAuthorities()).isEmpty();

        jdbcTemplate.update("INSERT INTO platform_upgrade_tasks (task_id) VALUES ('v104-automation-owner-backfill')");
        ownerBackfill.backfillOnce();

        assertThat(readStringVar(editedSched, "owner")).isEqualTo("developer");
        assertThat(readStringVar(orphanSched, "owner")).isEqualTo(AuthorInvocationScope.SYSTEM_OWNER);
        assertThat(readStringVar(devicePath, BindingRulesConstants.RULES_VARIABLE))
                .contains("\"author\":\"developer\"");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM platform_upgrade_tasks", Integer.class))
                .isZero();

        // The backfill runs once: an artifact that loses its owner later stays owner-less.
        clearStringVar(editedSched, "owner");
        ownerBackfill.backfillOnce();
        assertThat(readStringVar(editedSched, "owner")).isEmpty();
    }

    @Test
    void customBlueprintRuleAuthorsSurviveRestartAndFollowTheLastBlueprintEditor() throws Exception {
        String admin = login("admin", "admin");
        String developer = login("developer", "developer");
        String devicePath = createDevice(admin, "bp_rules_" + suffix());
        String ruleId = "bp-rule-" + suffix();
        String blueprintName = "rules_mixin_" + suffix();
        MvcResult created = mockMvc.perform(post("/api/v1/blueprints")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rulesMixinJson(blueprintName, ruleId, "'from-admin'")))
                .andExpect(status().isOk())
                .andReturn();
        String blueprintId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
        assertThat(blueprintPersistence.findRulesAuthor(blueprintId)).contains("admin");

        mockMvc.perform(post("/api/v1/blueprints/" + blueprintId + "/apply")
                        .header("Authorization", "Bearer " + admin)
                        .param("objectPath", devicePath))
                .andExpect(status().isOk());
        assertThat(ruleAuthor(devicePath, ruleId)).isEqualTo("admin");

        restartSync(devicePath, blueprintId, ruleId);
        assertThat(ruleExpression(devicePath, ruleId)).isEqualTo("'from-admin'");
        assertThat(ruleAuthor(devicePath, ruleId)).isEqualTo("admin");

        // A blueprint saved by platform code (no caller) records the system owner, which also survives restart.
        SecurityContextHolder.clearContext();
        BlueprintDefinition model = blueprintRegistry.findById(blueprintId).orElseThrow();
        String systemId = UUID.randomUUID().toString();
        String systemName = "sys_" + blueprintName;
        BlueprintDefinition systemModel = new BlueprintDefinition(systemId, systemName, model.description(),
                model.type(), model.targetObjectType(), model.suitabilityExpression(), model.variables(),
                model.events(), model.functions(), model.bindingRules(), model.sqlBindings(), model.alertRules(),
                model.parameters(), model.createdAt(), model.updatedAt());
        blueprintRegistry.register(systemModel);
        blueprintPersistence.persist(systemModel, false);
        assertThat(blueprintPersistence.findRulesAuthor(systemId)).contains(AuthorInvocationScope.SYSTEM_OWNER);
        String systemDevice = createDevice(admin, "bp_rules_sys_" + suffix());
        SecurityContextHolder.clearContext();
        rulesMerger.mergeBlueprintRules(systemDevice, systemModel, Map.of(), false);
        assertThat(ruleAuthor(systemDevice, ruleId)).isEqualTo(AuthorInvocationScope.SYSTEM_OWNER);
        restartSync(systemDevice, systemId, ruleId);
        assertThat(ruleAuthor(systemDevice, ruleId)).isEqualTo(AuthorInvocationScope.SYSTEM_OWNER);

        // A developer who edits the blueprint becomes the author of what it materializes after restart.
        mockMvc.perform(put("/api/v1/blueprints/" + blueprintId)
                        .header("Authorization", "Bearer " + developer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rulesMixinJson(blueprintName, ruleId, "'from-developer'")))
                .andExpect(status().isOk());
        assertThat(blueprintPersistence.findRulesAuthor(blueprintId)).contains("developer");
        restartSync(devicePath, blueprintId, ruleId);
        assertThat(ruleExpression(devicePath, ruleId)).isEqualTo("'from-developer'");
        assertThat(ruleAuthor(devicePath, ruleId)).isEqualTo("developer");
    }

    @Test
    void reservedPrincipalNamesAreNeverStampedAsOwners() {
        List<GrantedAuthority> adminRole = List.of(new SimpleGrantedAuthority("ROLE_admin"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("ispf:system", "jwt", adminRole));

        assertThat(resolver.currentAuthorName()).isNull();
        assertThat(resolver.isPlatformContext()).isFalse();
        assertThat(resolver.ownerForWrite(null)).isNull();
        assertThat(resolver.ownerForWrite("alice")).isEqualTo("alice");

        SecurityContextHolder.clearContext();
        assertThat(resolver.ownerForWrite(null)).isEqualTo(AuthorInvocationScope.SYSTEM_OWNER);
    }

    /** The tree copy of a deployed function: no body, so the deployed row is what executes. */
    private void plantElevatedTreeDescriptorWithoutBody(String path, String name) {
        DataSchema in = DataSchema.builder("in").build();
        DataSchema out = DataSchema.builder("out").field("value", FieldType.STRING).build();
        objectManager.upsertFunction(path, new FunctionDescriptor(
                name, "deployed copy", in, out, null, null, null, "1.0.0",
                List.of("operator", "admin"), "admin", true
        ));
        FunctionDescriptor stored = objectManager.require(path).functions().get(name);
        assertThat(stored.runAs()).isTrue();
        assertThat(resolver.isAdminOwner(stored.owner())).isTrue();
    }

    private static String rulesMixinJson(String name, String ruleId, String expression) {
        return """
                {
                  "name": "%s",
                  "description": "rules mixin",
                  "type": "MIXIN",
                  "targetObjectType": "DEVICE",
                  "variables": [],
                  "events": [],
                  "functions": [],
                  "bindings": [{
                    "id": "%s",
                    "name": "%s",
                    "enabled": true,
                    "order": 1,
                    "activators": { "onStartup": false, "onVariableChange": [], "periodicMs": 0 },
                    "condition": "",
                    "expression": %s,
                    "targetVariable": "target",
                    "targetField": "value"
                  }]
                }
                """.formatted(name, ruleId, ruleId, jsonQuote(expression));
    }

    /**
     * Simulates a restart: the stored rule drifts from the blueprint (so the sync rewrites it), then the startup
     * sync runs with no caller, as it does inside {@code ObjectManager.initialize()}.
     */
    private void restartSync(String path, String blueprintId, String ruleId) {
        SecurityContextHolder.clearContext();
        Variable rulesVar = objectManager.require(path).getVariable(BindingRulesConstants.RULES_VARIABLE).orElseThrow();
        String json = readStringVar(path, BindingRulesConstants.RULES_VARIABLE);
        objectManager.upsertSystemVariable(path, BindingRulesConstants.RULES_VARIABLE, rulesVar.schema(),
                DataRecord.single(rulesVar.schema(), Map.of("value",
                        json.replace(jsonQuote(ruleExpression(path, ruleId)), jsonQuote("'drifted'")))));
        bindingRulesService.invalidateRulesCache(path);
        assertThat(ruleExpression(path, ruleId)).isEqualTo("'drifted'");
        rulesMerger.syncBlueprintRulesAtStartup(path, blueprintRegistry.findById(blueprintId).orElseThrow(), Set.of());
    }

    private String ruleAuthor(String path, String ruleId) {
        return bindingRulesService.listRules(path).stream()
                .filter(rule -> rule.id().equals(ruleId)).findFirst().orElseThrow().author();
    }

    private String ruleExpression(String path, String ruleId) {
        return bindingRulesService.listRules(path).stream()
                .filter(rule -> rule.id().equals(ruleId)).findFirst().orElseThrow().expression();
    }

    private void deployEmptyApp(String adminToken, String appId) throws Exception {
        mockMvc.perform(post("/api/v1/applications/" + appId + "/deploy")
                        .header("Authorization", "Bearer " + adminToken)
                        .param("runTests", "false")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version": "1.0.0",
                                  "displayName": "Owner Integrity",
                                  "tablePrefix": "oi_",
                                  "schemaName": "app_%s",
                                  "blueprints": [],
                                  "objects": [],
                                  "functions": [],
                                  "events": [{ "id": "init_evt", "roles": [] }]
                                }
                                """.formatted(appId)))
                .andExpect(status().isOk());
    }

    private void deployRow(String appId, String path, String name, String owner) {
        deployRow(appId, path, name, owner, true);
    }

    private void deployRow(String appId, String path, String name, String owner, boolean runAs) {
        functionStore.deploy(new ApplicationFunctionHandler.DeployedFunction(
                UUID.randomUUID(), appId, path, name, "1.0.0", "script",
                "{\"steps\":[{\"type\":\"return\",\"fields\":{\"value\":\"deployed\"}}]}",
                "{\"name\":\"in\",\"fields\":[]}",
                "{\"name\":\"out\",\"fields\":[{\"name\":\"value\",\"type\":\"STRING\"}]}",
                owner, runAs
        ));
    }

    private org.springframework.test.web.servlet.ResultActions invoke(String token, String path, String fn)
            throws Exception {
        return mockMvc.perform(post("/api/v1/objects/by-path/functions/invoke")
                .header("Authorization", "Bearer " + token)
                .param("path", path)
                .param("name", fn)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"));
    }

    private String createTreeSchedule(String adminToken, String scheduleId, String targetPath) throws Exception {
        mockMvc.perform(post("/api/v1/platform-schedules")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "scheduleId": "%s",
                                  "displayName": "Legacy",
                                  "enabled": false,
                                  "intervalMs": 60000,
                                  "objectPath": "%s",
                                  "functionName": "run"
                                }
                                """.formatted(scheduleId, targetPath)))
                .andExpect(status().isOk());
        String path = "root.platform.schedules." + scheduleId;
        assertThat(readStringVar(path, "owner")).isEqualTo("admin");
        return path;
    }

    private String createDevice(String adminToken, String name) throws Exception {
        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "%s",
                                  "name": "%s",
                                  "type": "DEVICE",
                                  "displayName": "%s"
                                }
                                """.formatted(DEVICES, name, name)))
                .andExpect(status().isOk());
        String path = DEVICES + "." + name;
        objectManager.createVariable(path, "target", STRING_SCHEMA, true, true,
                DataRecord.single(STRING_SCHEMA, Map.of("value", "initial")),
                false, null, List.of(), List.of());
        return path;
    }

    private void createUser(String adminToken, String username, String role) throws Exception {
        mockMvc.perform(post("/api/v1/security/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "%s",
                                  "password": "Password123!",
                                  "displayName": "Temp",
                                  "roles": ["%s"],
                                  "enabled": true
                                }
                                """.formatted(username, role)))
                .andExpect(status().isOk());
    }

    private String scheduleLastError(String scheduleId) {
        return schedulerService.list().stream()
                .filter(row -> scheduleId.equals(row.get("schedule_id")))
                .map(row -> row.get("last_error") != null ? String.valueOf(row.get("last_error")) : null)
                .findFirst()
                .orElse(null);
    }

    private void clearStringVar(String path, String name) {
        Variable variable = objectManager.require(path).getVariable(name).orElseThrow();
        objectManager.setSystemVariableValue(path, name,
                DataRecord.single(variable.schema(), Map.of("value", "")));
    }

    private String readStringVar(String path, String name) {
        PlatformObject obj = objectManager.require(path);
        return obj.getVariable(name)
                .flatMap(Variable::value)
                .map(r -> r.firstRow().get("value"))
                .map(Object::toString)
                .orElse(null);
    }

    private static List<String> roleNames(Authentication auth) {
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .map(role -> role.toLowerCase(Locale.ROOT).startsWith("role_") ? "ROLE_" + role.substring(5) : role)
                .toList();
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
