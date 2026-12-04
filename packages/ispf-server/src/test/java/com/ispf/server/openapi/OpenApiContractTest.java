package com.ispf.server.openapi;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "ispf.security.rbac-enabled=true",
        "ispf.security.token-auth-enabled=true",
        "ispf.security.local-role-header-enabled=false"
})
class OpenApiContractTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void enforcesAuthAndUiPackIsolationOnOpenApiEndpoints() throws Exception {
        // Unauthenticated requests are rejected (403); swagger UI stays absent.
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isForbidden());
        mockMvc.perform(get("/v3/api-docs.yaml")).andExpect(status().isForbidden());
        mockMvc.perform(get("/v3/api-docs/platform")).andExpect(status().isForbidden());
        mockMvc.perform(get("/v3/api-docs.yaml/platform")).andExpect(status().isForbidden());
        mockMvc.perform(get("/v3/api-docs/admin")).andExpect(status().isForbidden());
        mockMvc.perform(get("/v3/api-docs.yaml/admin")).andExpect(status().isForbidden());

        String operatorToken = login("operator", "operator");
        String developerToken = login("developer", "developer");
        String adminToken = login("admin", "admin");

        // Operator cannot read OpenAPI under default CONFIG gate.
        mockMvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/v3/api-docs/admin").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/v3/api-docs.yaml/admin").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());

        // Developer can read default/platform contract, but never admin group (JSON or YAML).
        mockMvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + developerToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs/platform").header("Authorization", "Bearer " + developerToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs.yaml").header("Authorization", "Bearer " + developerToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs.yaml/platform").header("Authorization", "Bearer " + developerToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs/admin").header("Authorization", "Bearer " + developerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/v3/api-docs.yaml/admin").header("Authorization", "Bearer " + developerToken))
                .andExpect(status().isForbidden());

        // Admin can read both platform and admin specs; swagger UI stays absent/denied.
        mockMvc.perform(get("/v3/api-docs/admin").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs.yaml/admin").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/swagger-ui.html").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());

        // ADR-0073 uiPackAppId-scoped token (even minted for admin) cannot read OpenAPI.
        MvcResult minted = mockMvc.perform(post("/api/v1/security/ui-pack-tokens")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"admin","appId":"openapi-pack-check"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        String scopedToken = objectMapper.readTree(minted.getResponse().getContentAsString()).path("token").asString();
        mockMvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + scopedToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/v3/api-docs/admin").header("Authorization", "Bearer " + scopedToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void generatedSpecCoversControllersAndStripsAdminEndpointsAndOrphanSchemas() throws Exception {
        String developerToken = login("developer", "developer");
        String adminToken = login("admin", "admin");

        MvcResult platformRes = mockMvc.perform(get("/v3/api-docs")
                        .header("Authorization", "Bearer " + developerToken))
                .andExpect(status().isOk())
                .andReturn();
        byte[] platformBytes = platformRes.getResponse().getContentAsByteArray();
        String platformJson = new String(platformBytes, StandardCharsets.UTF_8);
        JsonNode root = objectMapper.readTree(platformJson);

        assertTrue(root.path("openapi").asString().startsWith("3."), "Expected OpenAPI 3.x");
        assertEquals("ISPF Platform API", root.path("info").path("title").asString());
        assertTrue(platformBytes.length < 2 * 1024 * 1024, "OpenAPI JSON unexpectedly large: " + platformBytes.length);

        JsonNode paths = root.path("paths");
        assertFalse(paths.isMissingNode());
        assertTrue(paths.size() >= 60, "Expected >= 60 platform paths, got " + paths.size());

        for (String expectedPlatformPath : List.of(
                "/api/v1/info",
                "/api/v1/auth/login",
                "/api/v1/objects",
                "/api/v1/objects/by-path/functions/invoke",
                "/api/v1/bff/invoke",
                "/api/v1/applications/{appId}/deploy",
                "/api/v1/drivers",
                "/api/v1/blueprints",
                "/api/v1/dashboards/by-path",
                "/api/v1/workflows/by-path"
        )) {
            assertFalse(paths.path(expectedPlatformPath).isMissingNode(), "Missing platform path: " + expectedPlatformPath);
        }

        // Default /v3/api-docs must never leak admin/internal paths.
        for (String forbiddenPath : List.of(
                "/api/v1/security/users",
                "/api/v1/security/roles",
                "/api/v1/security/ui-pack-tokens",
                "/api/v1/federation/peers",
                "/api/v1/tenants",
                "/api/v1/audit/events",
                "/api/v1/platform/backup/export",
                "/api/v1/platform/runtime-settings",
                "/api/v1/platform/update/status",
                "/api/v1/platform/metrics",
                "/api/v1/platform/license",
                "/api/v1/objects/by-path/acl",
                "/api/v1/events/journal/purge",
                "/api/v1/certification/attempt",
                "/api/v1/partners",
                "/api/v1/ai/mcp"
        )) {
            assertTrue(paths.path(forbiddenPath).isMissingNode(), "Leaked admin path in /v3/api-docs: " + forbiddenPath);
        }

        // Security scheme is bearerAuth; public paths explicitly override security to [].
        assertFalse(root.path("components").path("securitySchemes").path("bearerAuth").isMissingNode());
        assertTrue(paths.path("/api/v1/info").path("get").path("security").isArray());
        assertEquals(0, paths.path("/api/v1/info").path("get").path("security").size());

        // /v3/api-docs/platform matches /v3/api-docs deterministically.
        String platformGroupJson = mockMvc.perform(get("/v3/api-docs/platform")
                        .header("Authorization", "Bearer " + developerToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertEquals(objectMapper.readTree(platformJson), objectMapper.readTree(platformGroupJson));

        // Admin group exposes full admin paths cleanly to admin principals.
        String adminJson = mockMvc.perform(get("/v3/api-docs/admin")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        JsonNode adminPaths = objectMapper.readTree(adminJson).path("paths");
        for (JsonNode specPaths : List.of(paths, adminPaths)) {
            specPaths.propertyNames().forEach(path ->
                    assertFalse(path.startsWith("/actuator"), "Actuator routes must not appear in any spec: " + path));
        }
        assertFalse(adminPaths.path("/api/v1/security/users").isMissingNode(), "Admin spec missing /api/v1/security/users");
        assertFalse(adminPaths.path("/api/v1/platform/runtime-settings").isMissingNode(), "Admin spec missing /api/v1/platform/runtime-settings");
        assertFalse(adminPaths.path("/api/v1/objects/by-path/acl").isMissingNode(), "Admin spec missing /api/v1/objects/by-path/acl");
        // Schema pruning in the platform group must not leak into the shared OpenAPI bean used by admin.
        JsonNode adminSchemas = objectMapper.readTree(adminJson).path("components").path("schemas");
        JsonNode platformSchemas = root.path("components").path("schemas");
        assertTrue(adminSchemas.isObject() && platformSchemas.isObject(), "Both specs must declare component schemas");
        assertTrue(
                adminSchemas.size() > platformSchemas.size(),
                "Admin spec must keep schemas that the platform spec prunes: admin=" + adminSchemas.size()
                        + " platform=" + platformSchemas.size()
        );
        platformSchemas.propertyNames().forEach(name ->
                assertFalse(adminSchemas.path(name).isMissingNode(), "Admin spec missing platform schema " + name));
        JsonNode licenseSchema = adminSchemas.path("PlatformLicenseInfo");
        assertFalse(licenseSchema.isMissingNode(), "Admin spec must publish PlatformLicenseInfo");
        assertTrue(licenseSchema.path("properties").path("requireSignedBundles").isObject());
        assertTrue(licenseSchema.path("properties").path("publicKeyConfigured").isObject());
        assertTrue(licenseSchema.path("properties").path("publicKeyPem").isMissingNode());

        // Licensing metadata is dual AGPL / commercial (not Apache) and no hardcoded localhost server is published.
        assertEquals("AGPL-3.0-only OR LicenseRef-ISPF-Commercial", root.path("info").path("license").path("name").asString());
        assertTrue(root.path("info").path("description").asString().contains("LICENSE-COMMERCIAL.md"));
        JsonNode license = root.path("info").path("license");
        assertTrue(license.path("url").asString().endsWith("docs/en/license.md"), "license.url must be the dual-license overview");
        String infoDescription = root.path("info").path("description").asString();
        assertTrue(infoDescription.contains("/blob/main/LICENSE)"), "description must link the AGPL LICENSE");
        assertTrue(infoDescription.contains("/blob/main/LICENSE-COMMERCIAL.md)"), "description must link the commercial license");
        assertTrue(root.path("servers").isMissingNode() || root.path("servers").isEmpty()
                        || !root.path("servers").toString().contains("localhost:8080"),
                "OpenAPI must not hardcode http://localhost:8080 servers");

        // Every /api/v1/... path documented in docs/http/local-session.openapi.yaml is present in live /v3/api-docs.
        Path localSessionSpec = Path.of("../../docs/http/local-session.openapi.yaml");
        if (!Files.exists(localSessionSpec)) {
            localSessionSpec = Path.of("docs/http/local-session.openapi.yaml");
        }
        assertTrue(Files.exists(localSessionSpec), "Missing local-session.openapi.yaml");
        Matcher pathMatcher = Pattern.compile("(?m)^  (/api/v1/[^:\\s]+):").matcher(Files.readString(localSessionSpec));
        int documentedPaths = 0;
        while (pathMatcher.find()) {
            documentedPaths++;
            String documentedPath = pathMatcher.group(1);
            assertFalse(paths.path(documentedPath).isMissingNode(), "Missing documented local-session path: " + documentedPath);
        }
        assertTrue(documentedPaths >= 7, "Expected >= 7 /api/v1 paths in local-session.openapi.yaml, found " + documentedPaths);
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", username, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("token").asString();
    }
}
