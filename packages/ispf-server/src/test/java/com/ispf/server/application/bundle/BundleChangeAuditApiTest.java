package com.ispf.server.application.bundle;

import com.ispf.server.audit.AuditEventService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * REST and package-import paths: every bundle change lands in {@code audit_events} with actor,
 * actor kind and version, and deployment history shows the author.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "ispf.security.rbac-enabled=true",
        "ispf.security.token-auth-enabled=true"
})
class BundleChangeAuditApiTest {

    private static final String APP_ID = "bundle-audit-it";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void deployImportRollbackDeleteAndUninstallAreAudited() throws Exception {
        String token = login();

        mockMvc.perform(post("/api/v1/applications/{appId}/deploy", APP_ID)
                        .header("Authorization", "Bearer " + token)
                        .header("X-ISPF-Client", "web-console")
                        .header("X-ISPF-Change-Reason", "INC-1 initial rollout")
                        .param("runTests", "false")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(manifest("1.0.0", "Bundle Audit")))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/platform/packages/import")
                        .header("Authorization", "Bearer " + token)
                        .header("X-ISPF-Client", "ai_agent")
                        .param("packageId", APP_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(manifest("1.1.0", "Bundle Audit v2")))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/applications/{appId}/deploy/rollback", APP_ID)
                        .header("Authorization", "Bearer " + token)
                        .header("X-ISPF-Client", "web-console")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":\"9.9.9\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/applications/{appId}/deploy/rollback", APP_ID)
                        .header("Authorization", "Bearer " + token)
                        .header("X-ISPF-Client", "web-console")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":\"1.0.0\"}"))
                .andExpect(status().isOk());

        List<Map<String, Object>> history = readList(mockMvc.perform(
                        get("/api/v1/applications/{appId}/deploy/history", APP_ID)
                                .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(history).anySatisfy(row -> assertThat(row)
                .containsEntry("version", "1.0.0")
                .containsEntry("deployedBy", "admin")
                .containsEntry("actorKind", "human_ui"));
        assertThat(history).anySatisfy(row -> assertThat(row)
                .containsEntry("version", "1.1.0")
                .containsEntry("deployedBy", "admin")
                .containsEntry("actorKind", "api_token"));

        mockMvc.perform(post("/api/v1/applications/{appId}/bundle-objects/delete", APP_ID)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/solutions/installed/applications/{appId}", APP_ID)
                        .header("Authorization", "Bearer " + token)
                        .header("X-ISPF-Client", "web-console"))
                .andExpect(status().isOk());

        List<Map<String, Object>> events = readList(mockMvc.perform(get("/api/v1/audit/events")
                        .header("Authorization", "Bearer " + token)
                        .param("category", AuditEventService.CATEGORY_BUNDLE)
                        .param("limit", "200"))
                .andExpect(status().isOk())
                .andReturn())
                .stream()
                .filter(event -> APP_ID.equals(event.get("targetId")))
                .toList();

        Map<String, Object> deploy = details(single(events, "bundle.deploy", d -> true));
        assertThat(deploy)
                .containsEntry("actorKind", "human_ui")
                .containsEntry("authMethod", "session_token")
                .containsEntry("tenantScope", "platform")
                .containsEntry("reason", "INC-1 initial rollout")
                .containsEntry("source", "api.applications.deploy")
                .containsEntry("bundleVersion", "1.0.0")
                .containsEntry("outcome", "success")
                .containsKey("manifestSha256")
                .doesNotContainKey("previousVersion");

        Map<String, Object> imported = details(single(events, "bundle.import", d -> true));
        assertThat(imported)
                .containsEntry("actorKind", "api_token")
                .containsEntry("authMethod", "session_token")
                .doesNotContainKeys("channel", "agentTool")
                .containsEntry("source", "api.packages.import")
                .containsEntry("bundleVersion", "1.1.0")
                .containsEntry("previousVersion", "1.0.0")
                .containsKey("diff");

        Map<String, Object> failedRollback = details(single(events, "bundle.rollback",
                d -> "failure".equals(d.get("outcome"))));
        assertThat(failedRollback)
                .containsEntry("bundleVersion", "9.9.9")
                .containsEntry("status", "ERROR");
        assertThat(String.valueOf(failedRollback.get("error"))).contains("9.9.9");

        Map<String, Object> rollback = details(single(events, "bundle.rollback",
                d -> "success".equals(d.get("outcome"))));
        assertThat(rollback)
                .containsEntry("actorKind", "human_ui")
                .containsEntry("bundleVersion", "1.0.0")
                .containsEntry("previousVersion", "1.1.0")
                .containsEntry("rolledBackTo", "1.0.0");

        assertThat(events.stream().filter(e -> "bundle.delete".equals(e.get("action"))).map(this::details).toList())
                .anySatisfy(d -> assertThat(d).containsEntry("scope", "objects").containsEntry("actorKind", "api_token"))
                .anySatisfy(d -> assertThat(d).containsEntry("scope", "application").containsEntry("actorKind", "human_ui"));
        assertThat(events).allSatisfy(event -> assertThat(event.get("actor")).isEqualTo("admin"));
        assertThat(events.stream().filter(e -> "bundle.deploy".equals(e.get("action")))).hasSize(1);

        mockMvc.perform(get("/api/v1/audit/verify-chain").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intact").value(true));
    }

    @Test
    void deployRejectedByValidationIsAuditedAsFailure() throws Exception {
        String token = login();
        String appId = APP_ID + "-invalid";

        mockMvc.perform(post("/api/v1/applications/{appId}/deploy", appId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(manifest("not-a-version", "Invalid")))
                .andExpect(status().isBadRequest());

        List<Map<String, Object>> events = readList(mockMvc.perform(get("/api/v1/audit/events")
                        .header("Authorization", "Bearer " + token)
                        .param("category", AuditEventService.CATEGORY_BUNDLE)
                        .param("limit", "200"))
                .andExpect(status().isOk())
                .andReturn())
                .stream()
                .filter(event -> appId.equals(event.get("targetId")))
                .toList();
        assertThat(single(events, "bundle.deploy", d -> true)).satisfies(event ->
                assertThat(details(event)).containsEntry("outcome", "failure").containsEntry("actorKind", "api_token"));
    }

    private Map<String, Object> single(
            List<Map<String, Object>> events,
            String action,
            Predicate<Map<String, Object>> detailsFilter
    ) {
        List<Map<String, Object>> matches = events.stream()
                .filter(event -> action.equals(event.get("action")))
                .filter(event -> detailsFilter.test(details(event)))
                .toList();
        assertThat(matches).as(action + " in " + events).hasSize(1);
        return matches.getFirst();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> details(Map<String, Object> event) {
        return objectMapper.readValue(String.valueOf(event.get("detailsJson")), Map.class);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> readList(MvcResult result) throws Exception {
        return objectMapper.readValue(result.getResponse().getContentAsString(), List.class);
    }

    private static String manifest(String version, String displayName) {
        return """
                {
                  "version": "%s",
                  "displayName": "%s",
                  "schemaName": "app_bundle_audit_it",
                  "migrations": [
                    { "id": "001_audit_item", "sql": "CREATE TABLE IF NOT EXISTS audit_item (id INT PRIMARY KEY)" }
                  ]
                }
                """.formatted(version, displayName);
    }

    private String login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin\"}"))
                .andExpect(status().isOk())
                .andReturn();
        @SuppressWarnings("unchecked")
        Map<String, Object> body = objectMapper.readValue(result.getResponse().getContentAsString(), Map.class);
        return String.valueOf(body.get("token"));
    }
}
