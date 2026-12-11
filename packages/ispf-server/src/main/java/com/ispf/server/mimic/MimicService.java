package com.ispf.server.mimic;

import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class MimicService {

    private static final DataSchema DIAGRAM_SCHEMA = DataSchema.builder("diagram")
            .field("value", FieldType.STRING)
            .build();

    private static final DataSchema TITLE_SCHEMA = DataSchema.builder("title")
            .field("value", FieldType.STRING)
            .build();

    private static final DataSchema REFRESH_SCHEMA = DataSchema.builder("refreshIntervalMs")
            .field("value", FieldType.INTEGER)
            .build();

    private static final ObjectMapper DIAGRAM_JSON = new ObjectMapper();

    private final ObjectManager objectManager;
    private final SystemObjectStructureService structureService;

    public MimicService(ObjectManager objectManager, SystemObjectStructureService structureService) {
        this.objectManager = objectManager;
        this.structureService = structureService;
    }

    @Transactional
    public void ensureMimicStructure(String path) {
        ensureMimicStructureInternal(path);
    }

    /**
     * Create a MIMIC object (empty canvas) when missing — used by dashboard layout templates
     * that reference a mimicPath so hand-built SCADA journeys do not 404.
     */
    @Transactional
    public MimicView ensureMimicExists(String path, String title) {
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("mimic path is required");
        }
        String trimmed = path.trim();
        if (objectManager.tree().findByPath(trimmed).isEmpty()) {
            int dot = trimmed.lastIndexOf('.');
            if (dot <= 0 || dot >= trimmed.length() - 1) {
                throw new IllegalArgumentException("Invalid mimic path: " + trimmed);
            }
            String parent = trimmed.substring(0, dot);
            String name = trimmed.substring(dot + 1);
            String display = (title == null || title.isBlank()) ? name : title.trim();
            objectManager.create(parent, name, ObjectType.MIMIC, display, "", "mimic-v1");
            ensureMimicStructureInternal(trimmed);
            String starter = trimmed.endsWith(".facility-overview")
                    ? MimicLayouts.FACILITY_OVERVIEW_STARTER
                    : MimicLayouts.EMPTY_MIMIC;
            saveDiagram(trimmed, starter);
            if (title != null && !title.isBlank()) {
                updateTitle(trimmed, title.trim());
            }
        } else {
            ensureMimicStructureInternal(trimmed);
            // Hand-applied scada-facility-overview used to leave an empty canvas; seed starter once.
            if (trimmed.endsWith(".facility-overview")) {
                MimicView existing = getMimic(trimmed);
                if (isEmptyDiagram(existing.diagramJson())) {
                    saveDiagram(trimmed, MimicLayouts.FACILITY_OVERVIEW_STARTER);
                }
            }
        }
        return getMimic(trimmed);
    }

    private static boolean isEmptyDiagram(String diagramJson) {
        if (diagramJson == null || diagramJson.isBlank()) {
            return true;
        }
        String compact = diagramJson.replaceAll("\\s+", "");
        return compact.contains("\"elements\":[]") || !compact.contains("\"elements\":[");
    }

    private void ensureMimicStructureInternal(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.MIMIC) {
            throw new IllegalArgumentException("Not a mimic object: " + path);
        }
        structureService.ensureMimicStructure(path);
    }

    public MimicView getMimic(String path) {
        ensureMimicStructureInternal(path);
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.MIMIC) {
            throw new IllegalArgumentException("Not a mimic object: " + path);
        }
        String title = readString(node, "title").orElse(node.displayName());
        int refreshIntervalMs = readInteger(node, "refreshIntervalMs").orElse(5000);
        String diagramJson = readString(node, "diagram").orElse(MimicLayouts.EMPTY_MIMIC);
        return new MimicView(path, title, refreshIntervalMs, diagramJson);
    }

    /** Same parse and size checks as {@link #saveDiagram}, without writing. */
    public void requireDiagramJson(String diagramJson) {
        if (diagramJson == null || diagramJson.isBlank()) {
            throw new IllegalArgumentException("diagramJson is required");
        }
        MimicDiagramJsonSupport.requireBounds(
                MimicDiagramJsonSupport.parseToObjectNode(diagramJson, DIAGRAM_JSON)
        );
    }

    @Transactional
    public MimicView saveDiagram(String path, String diagramJson) {
        requireDiagramJson(diagramJson);
        ensureMimicStructureInternal(path);
        objectManager.setVariableValue(
                path,
                "diagram",
                DataRecord.single(DIAGRAM_SCHEMA, java.util.Map.of("value", diagramJson))
        );
        return getMimic(path);
    }

    @Transactional
    public MimicView updateTitle(String path, String title) {
        ensureMimicStructureInternal(path);
        objectManager.setVariableValue(
                path,
                "title",
                DataRecord.single(TITLE_SCHEMA, java.util.Map.of("value", title))
        );
        return getMimic(path);
    }

    private static java.util.Optional<String> readString(PlatformObject node, String variableName) {
        return node.getVariable(variableName)
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString)
                .filter(value -> !value.isBlank());
    }

    private static java.util.Optional<Integer> readInteger(PlatformObject node, String variableName) {
        return node.getVariable(variableName)
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(value -> {
                    if (value instanceof Number number) {
                        return number.intValue();
                    }
                    return Integer.parseInt(String.valueOf(value));
                });
    }

    public record MimicView(String path, String title, int refreshIntervalMs, String diagramJson) {
    }
}
