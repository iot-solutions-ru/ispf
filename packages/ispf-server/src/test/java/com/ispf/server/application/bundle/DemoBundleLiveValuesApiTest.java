package com.ispf.server.application.bundle;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.Variable;
import com.ispf.server.binding.SqlBindingObjectService;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Deploys the OGP and mini-tec bundles and checks the values the operator screen reads.
 * OGP scripts write the roll and the last event; mini-tec refreshes {@code running} from SQL.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DemoBundleLiveValuesApiTest {

    private static final String OGP_HUB = "root.platform.singleton-blueprints.mes-ogp-events-hub-v1";
    private static final String GPU = "root.platform.devices.mini-tec-plant.gpu-01";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private SqlBindingObjectService sqlBindingObjectService;

    @Test
    void ogpFunctionsWriteTheRollAndTheLastEvent() throws Exception {
        deploy("mes-ogp-events", "examples/mes-ogp-events/bundle.json");
        mark(OGP_HUB, "windingRoll", "STALE");
        mark(OGP_HUB, "lastMachineEventLabel", "STALE");

        JsonNode seeded = invoke(OGP_HUB, "ogp_seedDemoStage", Map.of());
        assertEquals("OK", seeded.path("error_code").asString(), seeded.toString());
        assertEquals("P1", text(OGP_HUB, "windingRoll"));
        assertEquals("", text(OGP_HUB, "lastMachineEventLabel"));

        JsonNode stopped = invoke(OGP_HUB, "ogp_simulateSignal", Map.of("signalType", "stop"));
        assertEquals("OK", stopped.path("error_code").asString(), stopped.toString());
        assertEquals("P1", text(OGP_HUB, "windingRoll"));
        assertEquals("Останов", text(OGP_HUB, "lastMachineEventLabel"));

        mark(OGP_HUB, "lastMachineEventLabel", "STALE");
        Map<String, Object> registration = new LinkedHashMap<>();
        registration.put("eventCode", "120");
        registration.put("deleteNow", "false");
        registration.put("rollId", "P1");
        registration.put("startM", "0");
        registration.put("endM", "10");
        registration.put("startAt", "");
        registration.put("endAt", "");
        registration.put("wholeStage", "false");
        registration.put("side", "");
        registration.put("rows", "");
        registration.put("card1", "");
        registration.put("card2", "");
        registration.put("comment", "");
        registration.put("subcodes", "");
        registration.put("unprocessedId", "");
        JsonNode registered = invoke(OGP_HUB, "ogp_registerEvent", registration);
        assertEquals("OK", registered.path("error_code").asString(), registered.toString());
        assertEquals("Останов", text(OGP_HUB, "lastMachineEventLabel"));
    }

    @Test
    void miniTecRunningBindingWritesANumber() throws Exception {
        deploy("mini-tec", "examples/mini-tec/bundle.json");
        String bindingPath = SqlBindingObjectService.BINDINGS_ROOT + "."
                + SqlBindingObjectService.sanitizeNodeName(
                "root-platform-devices-mini-tec-plant-gpu-01-running");
        sqlBindingObjectService.refresh(bindingPath);
        Object value = objectManager.require(GPU)
                .getVariable("running")
                .orElseThrow()
                .value()
                .orElseThrow()
                .firstRow()
                .get("value");
        assertTrue(value instanceof Number, "running should be a number, was " + value);
        assertEquals(1.0, ((Number) value).doubleValue());
    }

    private void deploy(String appId, String relativeBundle) throws Exception {
        String json = Files.readString(bundle(relativeBundle));
        MvcResult result = mockMvc.perform(postDeploy(appId).content(json))
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(200, result.getResponse().getStatus(), body);
        JsonNode root = objectMapper.readTree(body);
        assertEquals("OK", root.path("status").asString(), root.path("errors").toString());
    }

    private JsonNode invoke(String path, String name, Map<String, Object> row) throws Exception {
        String payload = row.isEmpty()
                ? "{}"
                : objectMapper.writeValueAsString(Map.of("rows", java.util.List.of(row)));
        MvcResult result = mockMvc.perform(post("/api/v1/objects/by-path/functions/invoke")
                        .param("path", path)
                        .param("name", name)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(200, result.getResponse().getStatus(), name + " " + body);
        JsonNode root = objectMapper.readTree(body);
        JsonNode first = root.path("rows").isArray() && !root.path("rows").isEmpty()
                ? root.path("rows").get(0)
                : root;
        return first;
    }

    private void mark(String path, String name, String value) {
        Variable variable = objectManager.require(path).getVariable(name).orElseThrow();
        objectManager.setSystemVariableValue(
                path,
                name,
                DataRecord.single(variable.schema(), Map.of("value", value))
        );
    }

    private String text(String path, String name) {
        Object value = objectManager.require(path)
                .getVariable(name)
                .orElseThrow()
                .value()
                .orElseThrow()
                .firstRow()
                .get("value");
        return value == null ? "" : String.valueOf(value);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder postDeploy(String appId) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/v1/applications/" + appId + "/deploy")
                .contentType(MediaType.APPLICATION_JSON);
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder post(String path) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path);
    }

    private static Path bundle(String relative) {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        for (Path root : java.util.List.of(cwd, cwd.resolve(".."), cwd.resolve("../.."))) {
            Path candidate = root.resolve(relative).normalize();
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Bundle not found: " + relative + " from " + cwd);
    }
}
