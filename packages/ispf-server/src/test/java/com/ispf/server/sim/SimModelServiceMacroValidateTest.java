package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.spi.SimObjectAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Save /validate must expand {@code Lib*} macros before structural validation,
 * while persisting the authoring document (macros intact).
 */
class SimModelServiceMacroValidateTest {

    private static final String PATH = "root.platform.sim-models.lib-demo";
    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();

    private SimObjectAccess simObjectAccess;
    private SystemObjectStructureService structureService;
    private SimModelService service;
    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        simObjectAccess = mock(SimObjectAccess.class);
        structureService = mock(SystemObjectStructureService.class);
        mapper = new ObjectMapper();
        service = new SimModelService(simObjectAccess, structureService, mapper);
    }

    @Test
    void validateAcceptsLibMacroDocumentWithoutUnknownBlock() {
        Map<String, Object> doc = libRailDocument();
        Map<String, Object> result = service.validate(doc);
        assertThat(result.get("valid")).isEqualTo(true);
        assertThat((List<?>) result.get("errors")).isEmpty();
    }

    @Test
    void validateAcceptsNmtpOnLibrariesComposition() throws Exception {
        Path modelPath = resolveExample("examples/nmtp-sim/nmtp-on-libraries/sim-model.json");
        assertThat(modelPath).exists();
        @SuppressWarnings("unchecked")
        Map<String, Object> doc = mapper.readValue(Files.readString(modelPath), Map.class);
        Map<String, Object> result = service.validate(doc);
        assertThat(result.get("valid"))
                .as("nmtp-on-libraries must validate after provider expansion")
                .isEqualTo(true);
        assertThat((List<?>) result.get("errors")).isEmpty();
    }

    @Test
    void saveModelDocumentPersistsAuthoringMacrosNotExpandedFlow() {
        PlatformObject node = new PlatformObject(
                "lib-demo", PATH, ObjectType.SIM_MODEL, "lib-demo", "", "sim-model-v1");
        node.addVariable(new Variable("modelJson", STRING_VALUE, true, true,
                DataRecord.single(STRING_VALUE, Map.of("value", "{}"))));
        when(simObjectAccess.require(PATH)).thenReturn(node);
        doNothing().when(structureService).ensureSimModelStructure(PATH);

        Map<String, Object> doc = libRailDocument();
        assertThatCode(() -> service.saveModelDocument(PATH, doc)).doesNotThrowAnyException();

        ArgumentCaptor<DataRecord> captor = ArgumentCaptor.forClass(DataRecord.class);
        verify(simObjectAccess).setAuthorizedVariableValue(
                eq(PATH), eq(SimModelService.MODEL_JSON_VAR), captor.capture());
        String stored = String.valueOf(captor.getValue().firstRow().get("value"));
        assertThat(stored).contains("\"LibRailShunt\"");
        assertThat(stored).doesNotContain("\"Service\"");
    }

    @Test
    void validateRejectsTrulyUnknownBlockAfterExpansion() {
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1",
                "id", "bad-block",
                "version", "0.0.1",
                "time", Map.of("unit", "min", "horizon", "1h"),
                "flow", List.of(Map.of("id", "x", "block", "NotARealBlock")),
                "outputs", Map.of("kpi", List.of("departures"))
        );
        Map<String, Object> result = service.validate(doc);
        assertThat(result.get("valid")).isEqualTo(false);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> errors = (List<Map<String, Object>>) result.get("errors");
        assertThat(errors).anyMatch(e -> "UNKNOWN_BLOCK".equals(e.get("code")));
    }

    @Test
    void validateReturnsBadBlockWhenFlowElementIsNotAnObject() {
        // Expansion leaves malformed entries; structural validation reports BAD_BLOCK.
        Map<String, Object> doc = new java.util.LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "bad-flow-shape");
        doc.put("version", "0.0.1");
        doc.put("time", Map.of("unit", "min", "horizon", "1h"));
        doc.put("flow", List.of("not-an-object"));
        doc.put("outputs", Map.of("kpi", List.of("departures")));
        Map<String, Object> result = service.validate(doc);
        assertThat(result.get("valid")).isEqualTo(false);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> errors = (List<Map<String, Object>>) result.get("errors");
        assertThat(errors).anyMatch(e -> "BAD_BLOCK".equals(e.get("code")));
    }

    @Test
    void validateReturnsModelNullForNullDocument() {
        Map<String, Object> result = service.validate(null);
        assertThat(result.get("valid")).isEqualTo(false);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> errors = (List<Map<String, Object>>) result.get("errors");
        assertThat(errors).anyMatch(e -> "MODEL_NULL".equals(e.get("code")));
    }

    private static Map<String, Object> libRailDocument() {
        return Map.of(
                "format", "sim-model-v1",
                "id", "lib-rail-save",
                "version", "0.1.0-e4",
                "time", Map.of("unit", "min", "horizon", "4h", "tickResolutionMs", 60000),
                "flow", List.of(Map.of("id", "frag", "block", "LibRailShunt", "compact", true)),
                "outputs", Map.of("kpi", List.of("arrivals", "departures"))
        );
    }

    private static Path resolveExample(String relative) {
        Path path = Path.of("../../" + relative).toAbsolutePath().normalize();
        if (!Files.exists(path)) {
            path = Path.of(relative).toAbsolutePath().normalize();
        }
        return path;
    }
}
