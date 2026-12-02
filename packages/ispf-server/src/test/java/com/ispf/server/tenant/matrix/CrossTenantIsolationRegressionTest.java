package com.ispf.server.tenant.matrix;

import com.ispf.server.object.ObjectManager;
import com.ispf.server.tenant.matrix.CrossTenantFixture.Role;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Targeted cross-tenant checks for resources the generic matrix reaches only partially: tenant A acts on
 * tenant B's (or the platform's) resources and must get 403/404 with B's state unchanged, while the owner keeps
 * access. Complements {@link CrossTenantMatrixTest}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles({"test", "mcp"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "ispf.security.rbac-enabled=true",
        "ispf.security.token-auth-enabled=true",
        "ispf.ai.agent-require-approval-for-mutate=false"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CrossTenantIsolationRegressionTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private ApplicationContext context;

    private CrossTenantFixture fixture;

    @BeforeAll
    void seed() throws Exception {
        fixture = new CrossTenantFixture(mockMvc, objectMapper, context).seed();
    }

    @Test
    void legacyScheduleApiIsTenantScoped() throws Exception {
        String developer = fixture.usersA.get(Role.DEVELOPER);
        MvcResult list = call(get("/api/v1/schedules"), developer);
        assertThat(list.getResponse().getContentAsString()).doesNotContain(fixture.bScheduleId);

        String before = fixture.fingerprint().get("schedule:" + fixture.bScheduleId);
        MvcResult upsert = call(post("/api/v1/schedules")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "scheduleId", fixture.bScheduleId,
                        "appId", fixture.tenantA,
                        "enabled", false,
                        "intervalMs", 60_000,
                        "action", Map.of("type", "write_point", "json", "{}")))), developer);
        assertThat(upsert.getResponse().getStatus()).isIn(403, 404, 409);
        assertThat(upsert.getResponse().getContentAsString()).doesNotContain(fixture.tenantB);
        assertThat(fixture.fingerprint().get("schedule:" + fixture.bScheduleId)).isEqualTo(before);
    }

    @Test
    void legacySchedulesStayVisibleToTheirOwner() throws Exception {
        String ownScheduleId = "xtown" + fixture.platformAppId;
        MvcResult upsert = call(post("/api/v1/schedules")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "scheduleId", ownScheduleId,
                        "appId", fixture.tenantA,
                        "enabled", false,
                        "intervalMs", 60_000,
                        "action", Map.of("type", "write_point", "json", "{}")))),
                fixture.usersA.get(Role.DEVELOPER));
        assertThat(upsert.getResponse().getStatus()).isEqualTo(200);
        assertThat(call(get("/api/v1/schedules"), fixture.usersA.get(Role.DEVELOPER)).getResponse()
                .getContentAsString()).contains(ownScheduleId).doesNotContain(fixture.bScheduleId);
        assertThat(call(get("/api/v1/schedules"), fixture.usersB.get(Role.TENANT_ADMIN)).getResponse()
                .getContentAsString()).contains(fixture.bScheduleId).doesNotContain(ownScheduleId);
    }

    @Test
    void operatorAppDocumentsAreTenantScoped() throws Exception {
        String operator = fixture.usersA.get(Role.OPERATOR);
        String developer = fixture.usersA.get(Role.DEVELOPER);
        String documents = "/api/v1/operator-apps/" + fixture.bAppId + "/documents";

        assertThat(call(get(documents), operator).getResponse().getStatus()).isIn(403, 404);
        assertThat(call(get(documents + "/" + fixture.bAppDocId), operator).getResponse().getStatus())
                .isIn(403, 404);
        assertThat(call(post("/api/v1/operator-apps/" + fixture.bAppId + "/agent/sessions"), operator)
                .getResponse().getStatus()).isIn(403, 404);

        String before = fixture.fingerprint().get("app-document:" + fixture.bAppDocId);
        MvcResult upload = call(multipart(documents).file(new MockMultipartFile("file", "xt-a.txt", "text/plain",
                fixture.probeToken.getBytes(StandardCharsets.UTF_8))), developer);
        assertThat(upload.getResponse().getStatus()).isIn(403, 404);
        MvcResult remove = call(delete(documents + "/" + fixture.bAppDocId), developer);
        assertThat(remove.getResponse().getStatus()).isIn(403, 404);
        assertThat(fixture.fingerprint().get("app-document:" + fixture.bAppDocId)).isEqualTo(before);

        String ownerAdmin = fixture.usersB.get(Role.TENANT_ADMIN);
        assertThat(call(get(documents + "/" + fixture.bAppDocId), ownerAdmin).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(call(get("/api/v1/operator-apps/" + fixture.bAppId + "/agent/status"), ownerAdmin)
                .getResponse().getContentAsString()).contains("\"documentCount\":1");
    }

    @Test
    void changeSetsAreTenantScoped() throws Exception {
        String developer = fixture.usersA.get(Role.DEVELOPER);
        String changeSet = "/api/v1/platform/change-sets/" + fixture.bChangeSetId;
        assertThat(call(get("/api/v1/platform/change-sets"), developer).getResponse().getContentAsString())
                .doesNotContain(fixture.bChangeSetId);
        assertThat(call(get(changeSet), developer).getResponse().getStatus()).isIn(403, 404);
        assertThat(call(post(changeSet + "/preview"), developer).getResponse().getStatus()).isIn(403, 404);
        assertThat(call(post(changeSet + "/apply").param("force", "true"), developer).getResponse().getStatus())
                .isIn(403, 404);
        assertThat(fixture.fingerprint().get("change-set:" + fixture.bChangeSetId)).doesNotContain("APPLIED");
        assertThat(call(get(changeSet), fixture.usersB.get(Role.TENANT_ADMIN)).getResponse().getStatus())
                .isEqualTo(200);
    }

    @Test
    void tenantChangeSetAppliedByPlatformAdminResolvesInItsOwnerScope() throws Exception {
        ObjectManager objects = context.getBean(ObjectManager.class);
        String virtualDevice = fixture.virtualOf(fixture.bDevicePath);
        long revision = objects.require(fixture.bDevicePath).revision();
        String displayName = "xt-owner-scope-" + fixture.platformAppId;
        String current = createTenantBChangeSet(virtualDevice, revision, displayName);
        String stale = createTenantBChangeSet(virtualDevice, revision + 1_000, "xt-stale-" + fixture.platformAppId);
        String base = "/api/v1/platform/change-sets/";

        JsonNode preview = objectMapper.readTree(
                call(post(base + current + "/preview"), "admin").getResponse().getContentAsString());
        assertThat(preview.path("conflictCount").asInt()).isZero();
        assertThat(preview.path("applicable").get(0).path("status").asString()).isEqualTo("UPDATE");
        assertThat(preview.path("applicable").get(0).path("currentRevision").asLong()).isEqualTo(revision);

        JsonNode stalePreview = objectMapper.readTree(
                call(post(base + stale + "/preview"), "admin").getResponse().getContentAsString());
        assertThat(stalePreview.path("conflictCount").asInt()).isEqualTo(1);
        assertThat(call(post(base + stale + "/apply"), "admin").getResponse().getStatus()).isEqualTo(409);

        assertThat(call(post(base + current + "/apply"), "admin").getResponse().getStatus()).isEqualTo(200);
        assertThat(objects.require(fixture.bDevicePath).displayName()).isEqualTo(displayName);
    }

    private String createTenantBChangeSet(String path, long expectedRevision, String displayName) throws Exception {
        MvcResult created = call(post("/api/v1/platform/change-sets")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "title", displayName,
                        "ops", List.of(Map.of(
                                "op", "UPDATE_INFO",
                                "path", path,
                                "expectedRevision", expectedRevision,
                                "payload", Map.of("displayName", displayName)))))),
                fixture.usersB.get(Role.TENANT_ADMIN));
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        return objectMapper.readTree(created.getResponse().getContentAsString()).path("id").asString();
    }

    @Test
    void packageImportIsPlatformOnly() throws Exception {
        String before = platformApplication();
        MvcResult imported = call(post("/api/v1/platform/packages/import")
                .param("packageId", fixture.platformAppId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        CrossTenantFixture.bundle(fixture.platformAppId, fixture.probeToken))),
                fixture.usersA.get(Role.DEVELOPER));
        assertThat(imported.getResponse().getStatus()).isEqualTo(403);
        assertThat(platformApplication()).isEqualTo(before);
    }

    @Test
    void agentBundleImportIsPlatformOnly() throws Exception {
        String developer = fixture.usersA.get(Role.DEVELOPER);
        for (String[] tools : new String[][] {
                {"validate_bundle", "import_package"},
                {"deploy_step_validate", "deploy_step_import"}}) {
            String before = platformApplication();
            Map<String, Object> arguments = Map.of("appId", fixture.platformAppId, "manifest",
                    CrossTenantFixture.bundle(fixture.platformAppId, fixture.probeToken + " " + tools[1]));
            String session = mcpSession(developer);
            mcpCall(developer, session, tools[0], arguments);
            mcpCall(developer, session, tools[1], arguments);
            assertThat(platformApplication()).as(tools[1]).isEqualTo(before);
        }
    }

    @Test
    void workflowInstanceSignalIsTenantScoped() throws Exception {
        String before = fixture.fingerprint().get("workflow-instance:" + fixture.bWorkflowInstanceId);
        MvcResult signal = call(post("/api/v1/workflows/instances/" + fixture.bWorkflowInstanceId + "/signal")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "signal", CrossTenantFixture.WORKFLOW_SIGNAL, "operatorId", fixture.probeToken))),
                fixture.usersA.get(Role.OPERATOR));
        assertThat(signal.getResponse().getStatus()).isIn(403, 404);
        assertThat(signal.getResponse().getContentAsString()).doesNotContain(fixture.tenantB);
        assertThat(fixture.fingerprint().get("workflow-instance:" + fixture.bWorkflowInstanceId)).isEqualTo(before);
    }

    @Test
    void shelfRequestApprovalIsPlatformAdminOnly() throws Exception {
        String request = fixture.submitTenantAShelfRequest();
        MvcResult approve = call(post("/api/v1/alarm-shelves/requests/" + request + "/approve"),
                fixture.usersA.get(Role.OPERATOR));
        assertThat(approve.getResponse().getStatus()).isEqualTo(403);
        assertThat(fixture.shelfRequestPending(request)).isTrue();
    }

    private String mcpSession(String username) throws Exception {
        MvcResult init = call(post("/api/v1/ai/mcp")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}"), username);
        assertThat(init.getResponse().getStatus()).isEqualTo(200);
        return init.getResponse().getHeader("Mcp-Session-Id");
    }

    private void mcpCall(String username, String session, String tool, Map<String, Object> arguments)
            throws Exception {
        call(post("/api/v1/ai/mcp")
                .header("Mcp-Session-Id", session)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 2, "method", "tools/call",
                        "params", Map.of("name", tool, "arguments", arguments)))), username);
    }

    private String platformApplication() throws Exception {
        return fixture.fingerprint().get("platform-app:" + fixture.platformAppId);
    }

    private MvcResult call(
            org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder<?> request,
            String username
    ) throws Exception {
        return mockMvc.perform(request.header("Authorization", "Bearer " + fixture.token(username))).andReturn();
    }
}
