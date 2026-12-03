package com.ispf.server.function;

import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.binding.BindingRule;
import com.ispf.server.object.BindingRulesService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.AuthorPrincipalResolver;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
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
        "ispf.test.isolation-key=tenant-function-runas-api"
})
class TenantFunctionRunAsIsolationApiTest {

    private static final DataSchema STRING_SCHEMA = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private AuthorPrincipalResolver authorPrincipalResolver;

    @Autowired
    private BindingRulesService bindingRulesService;

    @Test
    void tenantAdminCannotUseRunAsAndAdminRunAsCapsToTenantScope() throws Exception {
        String admin = login("admin", "admin");
        String acmeId = "acme" + suffix();
        String betaId = "beta" + suffix();

        mockMvc.perform(post("/api/v1/tenants")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "tenantId": "%s", "displayName": "Acme", "enabled": true }
                                """.formatted(acmeId)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/tenants")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "tenantId": "%s", "displayName": "Beta", "enabled": true }
                                """.formatted(betaId)))
                .andExpect(status().isOk());

        String tAdmin = "tadmin_" + suffix();
        mockMvc.perform(post("/api/v1/security/users")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "%s",
                                  "password": "Password123!",
                                  "displayName": "Tenant Admin",
                                  "roles": ["tenant-admin"],
                                  "enabled": true
                                }
                                """.formatted(tAdmin)))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/tenants/" + acmeId + "/users/" + tAdmin)
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());
        String tAdminToken = login(tAdmin, "Password123!");

        String acmeDevName = "acme_dev_" + suffix();
        String acmeCanonicalDev = "root.tenant." + acmeId + ".platform.devices." + acmeDevName;
        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.tenant.%s.platform.devices",
                                  "name": "%s",
                                  "type": "DEVICE",
                                  "displayName": "%s"
                                }
                                """.formatted(acmeId, acmeDevName, acmeDevName)))
                .andExpect(status().isOk());

        String betaDevName = "beta_dev_" + suffix();
        String betaCanonicalDev = "root.tenant." + betaId + ".platform.devices." + betaDevName;
        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.tenant.%s.platform.devices",
                                  "name": "%s",
                                  "type": "DEVICE",
                                  "displayName": "%s"
                                }
                                """.formatted(betaId, betaDevName, betaDevName)))
                .andExpect(status().isOk());
        objectManager.createVariable(betaCanonicalDev, "secretVar", STRING_SCHEMA, true, true,
                com.ispf.core.model.DataRecord.single(STRING_SCHEMA, java.util.Map.of("value", "beta-secret")),
                false, null, List.of(), List.of("admin"));

        // tenant-admin cannot create a runAs=true function.
        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + tAdminToken)
                        .param("path", "root.platform.devices." + acmeDevName)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "tAdminElev",
                                  "description": "forbidden",
                                  "sourceType": "expression",
                                  "sourceBody": "'x'",
                                  "runAs": true
                                }
                                """))
                .andExpect(status().isForbidden());

        // Global admin attaches a runAs=true function inside acme targeting betaCanonicalDev;
        // when invoked by tAdmin or acmeOp, runAs caps to ROLE_tenant-admin in acme and CANNOT cross-read beta.
        String acmeOp = "acme_op_" + suffix();
        mockMvc.perform(post("/api/v1/security/users")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "%s",
                                  "password": "Password123!",
                                  "displayName": "Acme Operator",
                                  "roles": ["operator"],
                                  "enabled": true
                                }
                                """.formatted(acmeOp)))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/tenants/" + acmeId + "/users/" + acmeOp)
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());
        String acmeOpToken = login(acmeOp, "Password123!");

        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", acmeCanonicalDev)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "crossTenantTry",
                                  "description": "capped to acme tenant",
                                  "inputSchema": {"name":"in","fields":[]},
                                  "outputSchema": {"name":"out","fields":[{"name":"value","type":"STRING"}]},
                                  "sourceType": "expression",
                                  "sourceBody": %s,
                                  "runAs": true,
                                  "invokeRoles": ["operator", "tenant-admin", "admin"]
                                }
                                """.formatted(jsonQuote("read(\"" + betaCanonicalDev + "/secretVar/value\")"))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/objects/by-path/functions/invoke")
                        .header("Authorization", "Bearer " + acmeOpToken)
                        .param("path", "root.platform.devices." + acmeDevName)
                        .param("name", "crossTenantTry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().is4xxClientError());

        // Within acme, admin's runAs=true caps to ROLE_tenant-admin inside acme:
        // acmeOp (only ROLE_operator) cannot read tenant-admin secretVar directly,
        // but CAN invoke withinAcmeOk (runAs=true, owner=admin) which reads it under capped tenant-admin!
        String acmeSecretDevName = "acme_secret_" + suffix();
        String acmeSecretCanonical = "root.tenant." + acmeId + ".platform.devices." + acmeSecretDevName;
        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.tenant.%s.platform.devices",
                                  "name": "%s",
                                  "type": "DEVICE",
                                  "displayName": "%s"
                                }
                                """.formatted(acmeId, acmeSecretDevName, acmeSecretDevName)))
                .andExpect(status().isOk());
        objectManager.createVariable(acmeSecretCanonical, "tenantSecret", STRING_SCHEMA, true, true,
                com.ispf.core.model.DataRecord.single(STRING_SCHEMA, java.util.Map.of("value", "acme-tenant-secret")),
                false, null, List.of("tenant-admin"), List.of("tenant-admin"));

        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", acmeCanonicalDev)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "withinAcmeNoElev",
                                  "description": "non-runAs read fails for operator",
                                  "inputSchema": {"name":"in","fields":[]},
                                  "outputSchema": {"name":"out","fields":[{"name":"value","type":"STRING"}]},
                                  "sourceType": "expression",
                                  "sourceBody": %s,
                                  "runAs": false,
                                  "invokeRoles": ["operator", "tenant-admin", "admin"]
                                }
                                """.formatted(jsonQuote("read(\"" + acmeSecretCanonical + "/tenantSecret/value\")"))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/objects/by-path/functions/invoke")
                        .header("Authorization", "Bearer " + acmeOpToken)
                        .param("path", "root.platform.devices." + acmeDevName)
                        .param("name", "withinAcmeNoElev")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().is4xxClientError());

        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", acmeCanonicalDev)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "withinAcmeOk",
                                  "description": "tenant-admin capped runAs",
                                  "inputSchema": {"name":"in","fields":[]},
                                  "outputSchema": {"name":"out","fields":[{"name":"value","type":"STRING"}]},
                                  "sourceType": "expression",
                                  "sourceBody": %s,
                                  "runAs": true,
                                  "invokeRoles": ["operator", "tenant-admin", "admin"]
                                }
                                """.formatted(jsonQuote("read(\"" + acmeSecretCanonical + "/tenantSecret/value\")"))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/objects/by-path/functions/invoke")
                        .header("Authorization", "Bearer " + acmeOpToken)
                        .param("path", "root.platform.devices." + acmeDevName)
                        .param("name", "withinAcmeOk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].value").value("acme-tenant-secret"));

        Authentication capped = authorPrincipalResolver.resolveRunAsPrincipal(
                "admin",
                acmeCanonicalDev,
                new UsernamePasswordAuthenticationToken(
                        acmeOp,
                        "n/a",
                        List.of(new SimpleGrantedAuthority("ROLE_operator"))
                )
        );
        assertThat(capped.getAuthorities().stream().map(GrantedAuthority::getAuthority))
                .contains("ROLE_tenant-admin")
                .doesNotContain("ROLE_admin");
    }

    @Test
    void systemOwnedTenantAutomationIsEditableByThatTenantsAdminOnly() throws Exception {
        String admin = login("admin", "admin");
        String tenantId = "sys" + suffix();
        mockMvc.perform(post("/api/v1/tenants")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "tenantId": "%s", "displayName": "Sys", "enabled": true }
                                """.formatted(tenantId)))
                .andExpect(status().isOk());
        String tenantAdmin = tenantUser(admin, tenantId, "sysadm_" + suffix(), "tenant-admin");
        String tenantDeveloper = tenantUser(admin, tenantId, "sysdev_" + suffix(), "developer");
        String tenantAdminToken = login(tenantAdmin, "Password123!");
        String tenantDeveloperToken = login(tenantDeveloper, "Password123!");

        String deviceName = "sys_dev_" + suffix();
        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.tenant.%s.platform.devices",
                                  "name": "%s",
                                  "type": "DEVICE",
                                  "displayName": "%s"
                                }
                                """.formatted(tenantId, deviceName, deviceName)))
                .andExpect(status().isOk());

        String scheduleId = "sys_sched_" + suffix();
        String scheduleBody = """
                {
                  "scheduleId": "%s",
                  "displayName": "Provisioned",
                  "enabled": false,
                  "intervalMs": 60000,
                  "objectPath": "root.platform.devices.%s",
                  "functionName": "run"
                }
                """.formatted(scheduleId, deviceName);
        mockMvc.perform(post("/api/v1/platform-schedules")
                        .header("Authorization", "Bearer " + tenantAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(scheduleBody))
                .andExpect(status().isOk());
        String canonicalSchedule = "root.tenant." + tenantId + ".platform.schedules." + scheduleId;
        com.ispf.core.object.Variable ownerVar = objectManager.require(canonicalSchedule).getVariable("owner")
                .orElseThrow();
        objectManager.setSystemVariableValue(canonicalSchedule, "owner", com.ispf.core.model.DataRecord.single(
                ownerVar.schema(), java.util.Map.of("value", com.ispf.server.spi.AuthorInvocationScope.SYSTEM_OWNER)));

        String virtualSchedule = "root.platform.schedules." + scheduleId;
        mockMvc.perform(put("/api/v1/platform-schedules/by-path")
                        .header("Authorization", "Bearer " + tenantDeveloperToken)
                        .param("path", virtualSchedule)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(scheduleBody))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("admin-owned schedule")));

        mockMvc.perform(put("/api/v1/platform-schedules/by-path")
                        .header("Authorization", "Bearer " + tenantAdminToken)
                        .param("path", virtualSchedule)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(scheduleBody))
                .andExpect(status().isOk());
        assertThat(objectManager.require(canonicalSchedule).getVariable("owner")
                .flatMap(com.ispf.core.object.Variable::value)
                .map(r -> String.valueOf(r.firstRow().get("value")))
                .orElse(null)).isEqualTo(tenantAdmin);
    }

    @Test
    void systemOwnerCallerCannotOverwriteAdminOwnedBindingRulesInATenantButNoCallerCan() throws Exception {
        String admin = login("admin", "admin");
        String tenantId = "sysrule" + suffix();
        mockMvc.perform(post("/api/v1/tenants")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "tenantId": "%s", "displayName": "Rules", "enabled": true }
                                """.formatted(tenantId)))
                .andExpect(status().isOk());
        String deviceName = "rule_dev_" + suffix();
        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.tenant.%s.platform.devices",
                                  "name": "%s",
                                  "type": "DEVICE",
                                  "displayName": "%s"
                                }
                                """.formatted(tenantId, deviceName, deviceName)))
                .andExpect(status().isOk());
        String path = "root.tenant." + tenantId + ".platform.devices." + deviceName;
        objectManager.createVariable(path, "target", STRING_SCHEMA, true, true,
                com.ispf.core.model.DataRecord.single(STRING_SCHEMA, java.util.Map.of("value", "initial")),
                false, null, List.of(), List.of());
        String ruleBody = """
                [{
                  "id": "admin-rule",
                  "name": "admin-rule",
                  "enabled": true,
                  "order": 1,
                  "activators": { "onStartup": false, "onVariableChange": [], "periodicMs": 0 },
                  "condition": "",
                  "expression": "'%s'",
                  "target": { "kind": "variable", "variableName": "target", "field": "value" }
                }]
                """;
        mockMvc.perform(put("/api/v1/objects/by-path/binding-rules")
                        .header("Authorization", "Bearer " + admin)
                        .param("path", path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ruleBody.formatted("from-admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].author").value("admin"));
        BindingRule original = bindingRulesService.listRules(path).getFirst();
        BindingRule changed = new BindingRule(original.id(), original.name(), original.enabled(), original.order(),
                original.kind(), original.activators(), original.condition(), "'from-system'", original.target(),
                original.windowBucket(), original.rollupBuckets(), original.formulaRef(), original.formulaParams(),
                original.formulaScope(), original.formulaAppId(), original.author());

        Authentication systemToken = authorPrincipalResolver.resolveAuthorPrincipal("ispf:system", path);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(systemToken);
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            bindingRulesService.saveRulesFromBlueprint(path, List.of(changed), false, java.util.Map.of()))
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                    .hasMessageContaining("admin-owned binding rule");
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
        assertThat(bindingRulesService.listRules(path).getFirst().expression()).isEqualTo("'from-admin'");
        assertThat(bindingRulesService.listRules(path).getFirst().author()).isEqualTo("admin");

        bindingRulesService.saveRulesFromBlueprint(path, List.of(changed), false,
                java.util.Map.of(original.id(), "admin"));
        assertThat(bindingRulesService.listRules(path).getFirst().expression()).isEqualTo("'from-system'");
        assertThat(bindingRulesService.listRules(path).getFirst().author()).isEqualTo("admin");
    }

    private String tenantUser(String adminToken, String tenantId, String username, String role) throws Exception {
        mockMvc.perform(post("/api/v1/security/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "%s",
                                  "password": "Password123!",
                                  "displayName": "Tenant user",
                                  "roles": ["%s"],
                                  "enabled": true
                                }
                                """.formatted(username, role)))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/tenants/" + tenantId + "/users/" + username)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
        return username;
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
