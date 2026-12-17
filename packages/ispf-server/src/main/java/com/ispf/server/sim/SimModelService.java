package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.model.SimModelCompiler;
import com.ispf.plugin.sim.model.SimModelValidator;
import com.ispf.plugin.sim.model.SimValidationError;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.spi.SimObjectAccess;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class SimModelService {

    public static final String SIM_MODELS_ROOT = "root.platform.sim-models";
    public static final String MODEL_JSON_VAR = "modelJson";

    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();

    private final SimObjectAccess simObjectAccess;
    private final SystemObjectStructureService structureService;
    private final ObjectMapper objectMapper;
    private final SimModelValidator validator = new SimModelValidator();
    private final SimModelCompiler compiler = new SimModelCompiler();

    public SimModelService(
            SimObjectAccess simObjectAccess,
            SystemObjectStructureService structureService,
            ObjectMapper objectMapper
    ) {
        this.simObjectAccess = simObjectAccess;
        this.structureService = structureService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void ensureSimModelStructure(String path) {
        PlatformObject node = simObjectAccess.require(path);
        if (node.type() != ObjectType.SIM_MODEL) {
            throw new IllegalArgumentException("Not a SIM_MODEL: " + path);
        }
        structureService.ensureSimModelStructure(path);
    }

    public Map<String, Object> getModelDocument(String path) {
        ensureSimModelStructure(path);
        PlatformObject node = simObjectAccess.require(path);
        String json = node.getVariable(MODEL_JSON_VAR)
                .flatMap(v -> v.value())
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString)
                .filter(value -> !value.isBlank())
                .orElse("{}");
        return readMap(json);
    }

    @Transactional
    public Map<String, Object> saveModelDocument(String path, Map<String, Object> document) {
        ensureSimModelStructure(path);
        // Validate the provider-expanded form; persist the authoring document (macros intact).
        List<SimValidationError> errors = validateExpanded(document);
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException("Invalid sim-model-v1: " + errors.getFirst().code()
                    + " at " + errors.getFirst().path());
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(document);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Cannot serialize model JSON", ex);
        }
        simObjectAccess.setAuthorizedVariableValue(
                path, MODEL_JSON_VAR, DataRecord.single(STRING_VALUE, Map.of("value", json)));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", path);
        out.put("valid", true);
        out.put("document", document);
        return out;
    }

    public Map<String, Object> validate(Map<String, Object> document) {
        List<SimValidationError> errors = validateExpanded(document);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("valid", errors.isEmpty());
        out.put("errors", errors.stream().map(SimValidationError::toMap).toList());
        return out;
    }

    /**
     * Expands {@code SimBlockProvider} macros, then runs structural validation.
     * Does not mutate {@code document} ({@link SimModelCompiler#expandProviders} copies).
     * Null documents and expansion failures become validation errors (not 500s).
     */
    private List<SimValidationError> validateExpanded(Map<String, Object> document) {
        if (document == null) {
            return validator.validate(null);
        }
        Map<String, Object> expanded;
        try {
            expanded = compiler.expandProviders(document);
        } catch (RuntimeException ex) {
            String hint = ex.getMessage() == null || ex.getMessage().isBlank()
                    ? ex.getClass().getSimpleName()
                    : ex.getMessage();
            return List.of(new SimValidationError(
                    "EXPAND_FAILED",
                    "$.flow",
                    "SimBlockProvider expansion failed: " + hint,
                    "docs/en/sim/e4-status.md"
            ));
        }
        return validator.validate(expanded);
    }

    public CompiledSimModel compilePath(String path) {
        return compiler.compile(getModelDocument(path));
    }

    public CompiledSimModel compileDocument(Map<String, Object> document) {
        return compiler.compile(document);
    }

    @Transactional
    public String createModel(String name, String displayName, Map<String, Object> document) {
        return createModel(SIM_MODELS_ROOT, name, displayName, document);
    }

    @Transactional
    public String createModel(String parentPath, String name, String displayName, Map<String, Object> document) {
        validateModelName(name);
        String parent = parentPath != null && !parentPath.isBlank() ? parentPath : SIM_MODELS_ROOT;
        String path = simObjectAccess.resolveChildPath(parent, name);
        if (simObjectAccess.findByPath(path).isEmpty()) {
            simObjectAccess.create(parent, name, ObjectType.SIM_MODEL,
                    displayName != null ? displayName : name, "", "sim-model-v1");
        }
        ensureSimModelStructure(path);
        if (document != null && !document.isEmpty()) {
            saveModelDocument(path, document);
        }
        return path;
    }

    static void validateModelName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("model name is required");
        }
        if (name.contains(".") || name.contains("/") || name.contains("\\")) {
            throw new IllegalArgumentException("model name must be a single path segment (no '.' or '/')");
        }
        if (!name.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,127}")) {
            throw new IllegalArgumentException(
                    "model name must match [A-Za-z0-9][A-Za-z0-9_-]{0,127}");
        }
    }

    private Map<String, Object> readMap(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid modelJson", ex);
        }
    }
}
