package com.ispf.server.openapi;

import org.junit.jupiter.api.Nested;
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

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OpenApiConfigModesTest {

    @Nested
    @SpringBootTest
    @AutoConfigureMockMvc
    @ActiveProfiles("test")
    @DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
    @TestPropertySource(properties = {
            "ispf.security.rbac-enabled=true",
            "ispf.security.token-auth-enabled=true",
            "ispf.security.local-role-header-enabled=false",
            "ispf.openapi.enabled=false"
    })
    class DisabledModeTest {

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private ObjectMapper objectMapper;

        @Test
        void openApiEndpointsReturnNotFoundForAuthorizedAdminWhenDisabled() throws Exception {
            String adminToken = login(mockMvc, objectMapper, "admin", "admin");
            mockMvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get("/v3/api-docs/admin").header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    @SpringBootTest
    @AutoConfigureMockMvc
    @ActiveProfiles("test")
    @DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
    @TestPropertySource(properties = {
            "ispf.security.rbac-enabled=true",
            "ispf.security.token-auth-enabled=true",
            "ispf.security.local-role-header-enabled=false",
            "ispf.openapi.access-level=PUBLIC"
    })
    class PublicAccessLevelTest {

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private ObjectMapper objectMapper;

        @Test
        void publicModeExposesFilteredSpecAnonymouslyWhileKeepingAdminGroupProtected() throws Exception {
            String json = mockMvc.perform(get("/v3/api-docs"))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            JsonNode paths = objectMapper.readTree(json).path("paths");
            assertFalse(paths.path("/api/v1/info").isMissingNode());
            assertTrue(paths.path("/api/v1/security/users").isMissingNode(), "Public OpenAPI must not expose admin endpoints");

            mockMvc.perform(get("/v3/api-docs/admin")).andExpect(status().isForbidden());

            String developerToken = login(mockMvc, objectMapper, "developer", "developer");
            mockMvc.perform(get("/v3/api-docs/admin").header("Authorization", "Bearer " + developerToken))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @SpringBootTest
    @AutoConfigureMockMvc
    @ActiveProfiles("test")
    @DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
    @TestPropertySource(properties = {
            "ispf.security.rbac-enabled=true",
            "ispf.security.token-auth-enabled=true",
            "ispf.security.local-role-header-enabled=false",
            "ispf.openapi.access-level=PUBLIC",
            "ispf.openapi.include-admin-endpoints=true"
    })
    class IncludeAdminEscalationTest {

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private ObjectMapper objectMapper;

        @Test
        void includeAdminEndpointsForcesAdminGateEvenWhenAccessLevelIsPublic() throws Exception {
            mockMvc.perform(get("/v3/api-docs")).andExpect(status().isForbidden());

            String developerToken = login(mockMvc, objectMapper, "developer", "developer");
            mockMvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + developerToken))
                    .andExpect(status().isForbidden());

            String adminToken = login(mockMvc, objectMapper, "admin", "admin");
            String json = mockMvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            assertFalse(objectMapper.readTree(json).path("paths").path("/api/v1/security/users").isMissingNode());
        }
    }

    private static String login(MockMvc mockMvc, ObjectMapper objectMapper, String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", username, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("token").asString();
    }
}
