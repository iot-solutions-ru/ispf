package com.ispf.server.config;

import com.ispf.core.object.ObjectType;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Proves {@code spring.jackson.deserialization.accept-float-as-int=false} is active on the HTTP mapper.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class IntegerRequestLeaseApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectManager objectManager;

    private String leasePrefix;

    @AfterEach
    void cleanup() {
        if (leasePrefix != null && objectManager.tree().findByPath(leasePrefix).isPresent()) {
            objectManager.delete(leasePrefix);
        }
    }

    @Test
    @WithMockUser(username = "admin-int-json", roles = "admin")
    void fractionalTtlMinutesIsRejectedBySpringMapper() throws Exception {
        String name = "int-json-" + System.nanoTime();
        String prefix = "root.platform.devices." + name;
        leasePrefix = prefix;
        objectManager.create("root.platform.devices", name, ObjectType.DEVICE, name, "", null);
        mockMvc.perform(post("/api/v1/objects/leases")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pathPrefix\":\"" + prefix + "\",\"ttlMinutes\":1.5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid JSON request body"));

        mockMvc.perform(post("/api/v1/objects/leases")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pathPrefix\":\"" + prefix + "\",\"ttlMinutes\":2.0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid JSON request body"));

        mockMvc.perform(post("/api/v1/objects/leases")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pathPrefix\":\"" + prefix + "\",\"ttlMinutes\":1e1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid JSON request body"));

        mockMvc.perform(post("/api/v1/objects/leases")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pathPrefix\":\"" + prefix + "\",\"ttlMinutes\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pathPrefix").value(prefix));
    }
}
