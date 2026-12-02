package com.ispf.server.application;

import com.ispf.server.application.data.ApplicationDataStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** An application id is embedded in SQL text, so a quote, backslash or oversized id never gets registered. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ApplicationIdValidationApiTest {

    private static final List<String> REJECTED = List.of(
            "x'y",
            "x' OR '1'='1",
            "back\\slash",
            "has space",
            "semi;colon",
            "dq\"uote",
            "a".repeat(65)
    );

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationDataStore dataStore;

    @Test
    void registrationRejectsIdsOutsideTheAllowlist() throws Exception {
        for (String appId : REJECTED) {
            mockMvc.perform(post("/api/v1/applications")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"appId\":%s,\"displayName\":\"Bad\"}".formatted(jsonString(appId))))
                    .andExpect(status().isBadRequest());
            assertThat(dataStore.findApp(appId)).as("registered %s", appId).isEmpty();
            assertThat(dataStore.listAllApps()).noneMatch(row -> appId.equals(row.get("app_id")));
        }
    }

    @Test
    void registrationAcceptsTheWholeAllowedAlphabet() throws Exception {
        String appId = "Ok." + UUID.randomUUID().toString().substring(0, 8) + "_a:b-c";
        mockMvc.perform(post("/api/v1/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"appId\":%s,\"displayName\":\"Good\"}".formatted(jsonString(appId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appId").value(appId));
        assertThat(dataStore.findApp(appId)).isPresent();
    }

    @Test
    void bundleDeployRejectsIdsOutsideTheAllowlist() throws Exception {
        String bundle = new ClassPathResource("warehouse-bundle.json").getContentAsString(StandardCharsets.UTF_8);
        for (String appId : REJECTED) {
            mockMvc.perform(post("/api/v1/applications/{appId}/deploy", appId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(bundle))
                    .andExpect(status().isBadRequest());
            assertThat(dataStore.findApp(appId)).as("registered %s", appId).isEmpty();
        }
    }

    @Test
    void bundleValidationReportsTheIdAsAnError() throws Exception {
        String bundle = new ClassPathResource("warehouse-bundle.json").getContentAsString(StandardCharsets.UTF_8);
        mockMvc.perform(post("/api/v1/applications/{appId}/bundle/validate", "x'y")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bundle))
                .andExpect(jsonPath("$.status").value("ERROR"));
    }

    private static String jsonString(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
