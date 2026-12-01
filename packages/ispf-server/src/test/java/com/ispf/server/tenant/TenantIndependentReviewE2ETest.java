package com.ispf.server.tenant;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.EventLevel;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.event.EventService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.persistence.ObjectNodeRepository;
import com.ispf.server.persistence.WorkflowInstanceRepository;
import com.ispf.server.persistence.entity.ObjectNodeEntity;
import com.ispf.server.persistence.entity.WorkflowInstanceEntity;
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
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP regressions for the independent review of the core tenant tree isolation: global events leaking to tenants,
 * tenant blueprint writes destroying global definitions, legacy object names with spaces or slashes, and
 * cross-tenant writes by user path, credential path and workflow instance id.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "ispf.security.rbac-enabled=true",
        "ispf.security.token-auth-enabled=true"
})
class TenantIndependentReviewE2ETest {

    private static final DataSchema EVENT_PAYLOAD = DataSchema.builder("leakPayload")
            .field("value", FieldType.STRING)
            .build();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectManager objectManager;
    @Autowired
    private EventService eventService;
    @Autowired
    private ObjectNodeRepository nodeRepository;
    @Autowired
    private WorkflowInstanceRepository workflowInstanceRepository;

    @Test
    void tenantEventListDoesNotReturnGlobalObjectEvents() throws Exception {
        String suffix = suffix();
        String tenant = "evt" + suffix;
        String adminToken = login("admin", "admin");
        createTenant(adminToken, tenant, "Evt-pass-1!");
        String tenantToken = login(tenant + "-admin", "Evt-pass-1!");

        PlatformObject global = objectManager.create(
                "root.platform.devices", "global-evt-" + suffix, ObjectType.DEVICE, "Global", "", null);
        objectManager.upsertEvent(global.path(), new EventDescriptor("leak", "Leak", EVENT_PAYLOAD, EventLevel.WARNING));
        String secret = "global-secret-" + suffix;
        eventService.fire(global.path(), "leak", DataRecord.single(EVENT_PAYLOAD, Map.of("value", secret)));

        String asAdmin = mockMvc.perform(get("/api/v1/events").param("limit", "500")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(asAdmin).contains(secret);

        String asTenant = mockMvc.perform(get("/api/v1/events").param("limit", "500")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(asTenant).doesNotContain(secret).doesNotContain(global.path());
    }

    @Test
    void tenantCannotOverwriteOrDeleteGlobalBlueprintByName() throws Exception {
        String suffix = suffix();
        String tenant = "bp" + suffix;
        String adminToken = login("admin", "admin");
        createTenant(adminToken, tenant, "Bp-pass-1!");
        String tenantToken = login(tenant + "-admin", "Bp-pass-1!");

        String name = "global-bp-" + suffix;
        String created = mockMvc.perform(post("/api/v1/blueprints")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(blueprintJson(name)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String id = created.replaceAll("(?s).*\"id\"\\s*:\\s*\"([^\"]+)\".*", "$1");

        mockMvc.perform(post("/api/v1/blueprints")
                        .header("Authorization", "Bearer " + tenantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(blueprintJson(name)))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/blueprints/" + id)
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/blueprints/" + id).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/blueprints")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(blueprintJson(name)))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/api/v1/blueprints/" + id).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
    }

    @Test
    void objectNamesWithSpacesAndSlashesCreateAndSurviveReload() throws Exception {
        String suffix = suffix();
        String adminToken = login("admin", "admin");

        mockMvc.perform(post("/api/v1/objects")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "parentPath": "root.platform.devices", "name": "Pump %s A", "type": "DEVICE" }
                                """.formatted(suffix)))
                .andExpect(status().isOk());
        PlatformObject slashed = objectManager.create(
                "root.platform.devices", "line/" + suffix, ObjectType.DEVICE, "Legacy", "", null);

        ObjectNodeEntity malformed = new ObjectNodeEntity();
        malformed.setId(UUID.randomUUID().toString());
        malformed.setPath("root.platform.devices..broken-" + suffix);
        malformed.setType(ObjectType.DEVICE);
        malformed.setDisplayName("Broken");
        malformed.setCreatedAt(Instant.now());
        nodeRepository.save(malformed);
        try {
            objectManager.reloadFromDatabase();
        } finally {
            nodeRepository.delete(malformed);
        }

        mockMvc.perform(get("/api/v1/objects/by-path").param("path", "root.platform.devices.Pump " + suffix + " A")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/objects/by-path").param("path", slashed.path())
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
        assertThat(objectManager.tree().findByPath("root.platform.devices.broken-" + suffix)).isEmpty();
    }

    @Test
    void tenantAdminCannotDeleteAnotherTenantsUserByObjectPath() throws Exception {
        String suffix = suffix();
        String alpha = "ua" + suffix;
        String beta = "ub" + suffix;
        String adminToken = login("admin", "admin");
        createTenant(adminToken, alpha, "Ua-pass-1!");
        createTenant(adminToken, beta, "Ub-pass-1!");
        String alphaToken = login(alpha + "-admin", "Ua-pass-1!");

        mockMvc.perform(delete("/api/v1/objects/by-path")
                        .param("path", "root.platform.security.users." + beta + "-admin")
                        .header("Authorization", "Bearer " + alphaToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/objects/by-path")
                        .param("path", "root.platform.security.users.admin")
                        .header("Authorization", "Bearer " + alphaToken))
                .andExpect(status().isForbidden());

        login(beta + "-admin", "Ub-pass-1!");
        login("admin", "admin");
    }

    @Test
    void credentialsFollowTheCallersTenantPartition() throws Exception {
        String suffix = suffix();
        String alpha = "ca" + suffix;
        String beta = "cb" + suffix;
        String adminToken = login("admin", "admin");
        createTenant(adminToken, alpha, "Ca-pass-1!");
        createTenant(adminToken, beta, "Cb-pass-1!");
        String alphaToken = login(alpha + "-admin", "Ca-pass-1!");
        String betaPath = "root.tenant." + beta + ".platform.credentials.vault-" + suffix;
        String globalPath = "root.platform.credentials.vault-" + suffix;

        putCredential(adminToken, betaPath, "global-kind").andExpect(status().isOk());
        putCredential(adminToken, globalPath, "global-kind").andExpect(status().isOk());

        putCredential(alphaToken, betaPath, "tenant-kind").andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/credentials/by-path").param("path", betaPath)
                        .header("Authorization", "Bearer " + alphaToken))
                .andExpect(status().isForbidden());

        putCredential(alphaToken, globalPath, "tenant-kind").andExpect(status().isOk());
        String ownCanonical = "root.tenant." + alpha + ".platform.credentials.vault-" + suffix;
        assertThat(mockMvc.perform(get("/api/v1/credentials/by-path").param("path", ownCanonical)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).contains("\"kind\":\"tenant-kind\"");
        assertThat(mockMvc.perform(get("/api/v1/credentials/by-path").param("path", globalPath)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).doesNotContain("tenant-kind");
    }

    @Test
    void tenantCannotCancelAnotherTenantsWorkflowInstance() throws Exception {
        String suffix = suffix();
        String alpha = "wa" + suffix;
        String beta = "wb" + suffix;
        String adminToken = login("admin", "admin");
        createTenant(adminToken, alpha, "Wa-pass-1!");
        createTenant(adminToken, beta, "Wb-pass-1!");
        String alphaToken = login(alpha + "-admin", "Wa-pass-1!");

        WorkflowInstanceEntity instance = new WorkflowInstanceEntity();
        instance.setId(UUID.randomUUID().toString());
        instance.setWorkflowPath("root.tenant." + beta + ".platform.workflows.flow-" + suffix);
        instance.setStatus("WAITING");
        instance.setStartedAt(Instant.now());
        instance.setUpdatedAt(Instant.now());
        workflowInstanceRepository.save(instance);

        mockMvc.perform(post("/api/v1/workflows/instances/" + instance.getId() + "/cancel")
                        .header("Authorization", "Bearer " + alphaToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"cross-tenant\"}"))
                .andExpect(status().isNotFound());
        assertThat(workflowInstanceRepository.findById(instance.getId()))
                .map(WorkflowInstanceEntity::getStatus)
                .contains("WAITING");
    }

    private org.springframework.test.web.servlet.ResultActions putCredential(String token, String path, String kind)
            throws Exception {
        return mockMvc.perform(put("/api/v1/credentials/by-path").param("path", path)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "kind": "%s", "secret": "s3cret", "metadata": {} }
                        """.formatted(kind)));
    }

    private static String blueprintJson(String name) {
        return """
                { "name": "%s", "description": "review", "type": "INSTANCE", "targetObjectType": "DEVICE" }
                """.formatted(name);
    }

    private static String suffix() {
        return Long.toHexString(System.nanoTime()).substring(0, 6);
    }

    private void createTenant(String adminToken, String tenantId, String password) throws Exception {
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
                                """.formatted(tenantId, tenantId, password)))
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
