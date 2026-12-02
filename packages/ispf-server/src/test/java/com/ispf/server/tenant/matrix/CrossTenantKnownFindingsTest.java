package com.ispf.server.tenant.matrix;

import com.ispf.server.tenant.matrix.CrossTenantFixture.Role;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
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
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Reproductions for open isolation findings of the cross-tenant matrix. Each test asserts the intended
 * behaviour, so it fails until the finding is fixed; remove {@code @Disabled} and the matching
 * {@code known-finding} entry in {@value CrossTenantAllowlist#RESOURCE} together.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles({"test", "mcp"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "ispf.security.rbac-enabled=true",
        "ispf.security.token-auth-enabled=true"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CrossTenantKnownFindingsTest {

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
    @Disabled("TODO(XT-1): open isolation finding; enable when fixed")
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
        assertThat(upsert.getResponse().getStatus()).isIn(403, 404);
        assertThat(fixture.fingerprint().get("schedule:" + fixture.bScheduleId)).isEqualTo(before);
    }

    @Test
    @Disabled("TODO(XT-2): open isolation finding; enable when fixed")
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
    }

    @Test
    @Disabled("TODO(XT-3): open isolation finding; enable when fixed")
    void changeSetsAreTenantScoped() throws Exception {
        String developer = fixture.usersA.get(Role.DEVELOPER);
        String changeSet = "/api/v1/platform/change-sets/" + fixture.bChangeSetId;
        assertThat(call(get("/api/v1/platform/change-sets"), developer).getResponse().getContentAsString())
                .doesNotContain(fixture.bChangeSetId);
        assertThat(call(get(changeSet), developer).getResponse().getStatus()).isIn(403, 404);
        assertThat(call(post(changeSet + "/preview"), developer).getResponse().getStatus()).isIn(403, 404);
        assertThat(call(post(changeSet + "/apply").param("force", "true"), developer).getResponse().getStatus())
                .isIn(403, 404);
    }

    @Test
    @Disabled("TODO(XT-4): open isolation finding; enable when fixed")
    void packageImportIsPlatformOnly() throws Exception {
        String packageId = "xtpkg" + fixture.suffix;
        MvcResult imported = call(post("/api/v1/platform/packages/import")
                .param("packageId", packageId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "version": "1.0.0", "displayName": "XT tenant import", "schemaName": "app_%s" }
                        """.formatted(packageId)), fixture.usersA.get(Role.DEVELOPER));
        assertThat(imported.getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    @Disabled("TODO(XT-6): open isolation finding; enable when fixed")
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
    @Disabled("TODO(XT-5): open authorization finding; enable when fixed")
    void shelfRequestApprovalIsPlatformAdminOnly() throws Exception {
        String request = fixture.submitTenantAShelfRequest();
        MvcResult approve = call(post("/api/v1/alarm-shelves/requests/" + request + "/approve"),
                fixture.usersA.get(Role.OPERATOR));
        assertThat(approve.getResponse().getStatus()).isEqualTo(403);
        assertThat(fixture.shelfRequestPending(request)).isTrue();
    }

    private MvcResult call(
            org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder<?> request,
            String username
    ) throws Exception {
        return mockMvc.perform(request.header("Authorization", "Bearer " + fixture.token(username))).andReturn();
    }
}
