package com.ispf.server.dashboard;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.expression.ExpressionEngine;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.server.application.reference.minitec.MiniTecMimicDocument;
import com.ispf.server.bootstrap.LabTrainingBundleLayouts;
import com.ispf.server.bootstrap.PipelineScadaDashboardLayouts;
import com.ispf.server.bootstrap.PipelineScadaMimicDocuments;
import com.ispf.server.bootstrap.TankFarmDashboardLayouts;
import com.ispf.server.bootstrap.TankFarmMimicDocument;
import com.ispf.server.mimic.MimicLayouts;
import com.ispf.server.mimic.MimicService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.operator.OperatorStarterDashboardLayouts;
import com.ispf.server.plugin.blueprint.BlueprintBootstrap;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;

/**
 * Built-in layouts, mimic diagrams, example bundles, and the {@code dashboard-v1} / {@code mimic-v1}
 * defaults have to pass the same store rules as a save. Creation applies those defaults with
 * {@code addVariable}, and the stored title is not blank, so the blank-title rule does not reject it.
 */
class BuiltinDashboardMimicTemplateTest {

    private static final DataSchema TEXT = DataSchema.builder("value")
            .field("value", FieldType.STRING)
            .build();

    private static final List<Class<?>> DOCUMENT_TYPES = List.of(
            DashboardLayouts.class,
            LabTrainingBundleLayouts.class,
            TankFarmDashboardLayouts.class,
            OperatorStarterDashboardLayouts.class,
            MimicLayouts.class,
            PipelineScadaMimicDocuments.class,
            TankFarmMimicDocument.class,
            MiniTecMimicDocument.class
    );

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final DashboardService dashboards =
            new DashboardService(mock(ObjectManager.class), null, objectMapper, null);
    private final MimicService mimics = new MimicService(mock(ObjectManager.class), null);
    private final DashboardMimicVariableConstraint constraint =
            new DashboardMimicVariableConstraint(dashboards, mimics);
    private final PlatformObject dashboardNode =
            new PlatformObject("dash", "root.platform.dashboards.kit", ObjectType.DASHBOARD, "kit", "", null);
    private final PlatformObject mimicNode =
            new PlatformObject("mimic", "root.platform.mimics.kit", ObjectType.MIMIC, "kit", "", null);

    @Test
    void builtInTemplatesExamplesAndBundlesPassStoreRules() throws Exception {
        List<String> failures = new ArrayList<>();
        List<String> checked = new ArrayList<>();
        int[] layouts = {0};
        int[] diagrams = {0};
        int[] bundleFiles = {0};

        for (Class<?> type : DOCUMENT_TYPES) {
            for (Field field : type.getFields()) {
                if (!Modifier.isStatic(field.getModifiers()) || field.getType() != String.class) {
                    continue;
                }
                Object value = field.get(null);
                if (!(value instanceof String text)) {
                    continue;
                }
                consider(type.getSimpleName() + "." + field.getName(), text, failures, checked, layouts, diagrams);
            }
        }
        consider(
                "PipelineScadaDashboardLayouts.hmiLayout",
                PipelineScadaDashboardLayouts.hmiLayout("root.platform.mimics.sample", "Sample"),
                failures,
                checked,
                layouts,
                diagrams
        );

        Path root = repoRoot();
        walkTree(root.resolve("examples"), failures, checked, layouts, diagrams, bundleFiles);
        walkTree(
                root.resolve("packages/ispf-server/src/main/resources/bootstrap"),
                failures,
                checked,
                layouts,
                diagrams,
                bundleFiles
        );
        walkTree(
                root.resolve("packages/ispf-server/src/test/resources"),
                failures,
                checked,
                layouts,
                diagrams,
                bundleFiles
        );
        Path plugins = root.resolve("plugins");
        if (Files.isDirectory(plugins)) {
            walkTree(plugins, failures, checked, layouts, diagrams, bundleFiles);
        }

        if (!failures.isEmpty()) {
            fail("Built-in dashboard and mimic documents rejected (" + failures.size() + "):\n"
                    + String.join("\n", failures));
        }
        assertTrue(checked.contains("DashboardLayouts.EMPTY_DASHBOARD"), checked.toString());
        assertTrue(checked.contains("MimicLayouts.EMPTY_MIMIC"), checked.toString());
        assertTrue(checked.contains("MimicLayouts.FACILITY_OVERVIEW_STARTER"), checked.toString());
        assertTrue(layouts[0] >= 20, "layouts checked: " + layouts[0]);
        assertTrue(diagrams[0] >= 15, "diagrams checked: " + diagrams[0]);
        assertTrue(bundleFiles[0] >= 10, "bundle files checked: " + bundleFiles[0]);
    }

    @Test
    void creatingDashboardAndMimicKeepsNonBlankDefaultTitles() {
        ObjectTree tree = new ObjectTree();
        tree.register(new PlatformObject(
                "platform",
                "root.platform",
                ObjectType.CUSTOM,
                "platform",
                "",
                null
        ));
        BlueprintRegistry registry = new BlueprintRegistry();
        BlueprintEngine engine = new BlueprintEngine(registry, tree, new ExpressionEngine());
        new BlueprintBootstrap(engine, registry).ensureBuiltInBlueprints();

        PlatformObject dashboard = new PlatformObject(
                "fresh-dash",
                "root.platform.dashboards.fresh",
                ObjectType.DASHBOARD,
                "fresh",
                "",
                null
        );
        PlatformObject mimic = new PlatformObject(
                "fresh-mimic",
                "root.platform.mimics.fresh",
                ObjectType.MIMIC,
                "fresh",
                "",
                null
        );
        tree.register(dashboard);
        tree.register(mimic);
        engine.applyIntrinsicStructureByName("dashboard-v1", dashboard.path());
        engine.applyIntrinsicStructureByName("mimic-v1", mimic.path());

        String dashboardTitle = stored(dashboard, "title");
        String mimicTitle = stored(mimic, "title");
        String layout = stored(dashboard, "layout");
        String diagram = stored(mimic, "diagram");
        assertFalse(dashboardTitle.isBlank());
        assertFalse(mimicTitle.isBlank());
        assertEquals("Dashboard", dashboardTitle);
        assertEquals("Mimic", mimicTitle);
        dashboards.layoutTextForStore(layout);
        mimics.requireDiagramJson(diagram);

        DataRecord dashboardTitleRecord = dashboard.getVariable("title").orElseThrow().value().orElseThrow();
        DataRecord mimicTitleRecord = mimic.getVariable("title").orElseThrow().value().orElseThrow();
        assertEquals(dashboardTitleRecord, constraint.validateAndNormalize(dashboard, "title", dashboardTitleRecord));
        assertEquals(mimicTitleRecord, constraint.validateAndNormalize(mimic, "title", mimicTitleRecord));
        constraint.validateAndNormalize(dashboard, "layout", dashboard.getVariable("layout").orElseThrow().value().orElseThrow());
        constraint.validateAndNormalize(mimic, "diagram", mimic.getVariable("diagram").orElseThrow().value().orElseThrow());
    }

    private void walkTree(
            Path directory,
            List<String> failures,
            List<String> checked,
            int[] layouts,
            int[] diagrams,
            int[] bundleFiles
    ) throws IOException {
        assertTrue(Files.isDirectory(directory), "missing " + directory);
        try (Stream<Path> walk = Files.walk(directory)) {
            List<Path> files = walk
                    .filter(Files::isRegularFile)
                    .filter(path -> !path.toString().contains("node_modules"))
                    .filter(BuiltinDashboardMimicTemplateTest::interestingJson)
                    .sorted()
                    .toList();
            for (Path file : files) {
                if (file.getFileName().toString().equals("bundle.json")) {
                    bundleFiles[0]++;
                }
                String text = Files.readString(file);
                JsonNode root;
                try {
                    root = objectMapper.readTree(text);
                } catch (JacksonException ex) {
                    failures.add(file + ": unreadable JSON");
                    continue;
                }
                consider(file.toString(), text, failures, checked, layouts, diagrams);
                walkNode(file.toString(), root, failures, checked, layouts, diagrams);
            }
        }
    }

    private void walkNode(
            String where,
            JsonNode node,
            List<String> failures,
            List<String> checked,
            int[] layouts,
            int[] diagrams
    ) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isObject()) {
            JsonNode layoutJson = node.get("layoutJson");
            if (layoutJson != null && layoutJson.isString()) {
                JsonNode title = node.get("title");
                if (title != null && title.isString()) {
                    if (title.asString().isBlank()) {
                        failures.add(where + ": blank dashboard title");
                    } else {
                        try {
                            constraint.validateAndNormalize(
                                    dashboardNode,
                                    "title",
                                    DataRecord.single(TEXT, Map.of("value", title.asString()))
                            );
                        } catch (RuntimeException ex) {
                            failures.add(where + " title: " + ex.getMessage());
                        }
                    }
                }
            }
            node.properties().forEach(entry -> {
                String key = entry.getKey();
                JsonNode child = entry.getValue();
                if (child != null && child.isString() && isEmbeddedDocument(key)) {
                    consider(where + "." + key, child.asString(), failures, checked, layouts, diagrams);
                } else if (child != null && (child.isObject() || child.isArray())) {
                    walkNode(where + "." + key, child, failures, checked, layouts, diagrams);
                }
            });
            return;
        }
        if (node.isArray()) {
            int index = 0;
            for (JsonNode child : node) {
                walkNode(where + "[" + index + "]", child, failures, checked, layouts, diagrams);
                index++;
            }
        }
    }

    private void consider(
            String name,
            String json,
            List<String> failures,
            List<String> checked,
            int[] layouts,
            int[] diagrams
    ) {
        if (json == null) {
            return;
        }
        String trimmed = json.trim();
        if (!trimmed.startsWith("{")) {
            return;
        }
        JsonNode node;
        try {
            node = objectMapper.readTree(trimmed);
        } catch (JacksonException ex) {
            failures.add(name + ": unreadable JSON");
            return;
        }
        if (!node.isObject()) {
            return;
        }
        boolean layout = node.has("widgets") && node.get("widgets").isArray();
        boolean diagram = node.has("elements") && node.has("width");
        if (!layout && !diagram) {
            return;
        }
        if (layout) {
            layouts[0]++;
            try {
                dashboards.layoutTextForStore(trimmed);
            } catch (RuntimeException ex) {
                failures.add(name + ": " + ex.getMessage());
            }
        }
        if (diagram) {
            diagrams[0]++;
            try {
                mimics.requireDiagramJson(trimmed);
            } catch (RuntimeException ex) {
                failures.add(name + ": " + ex.getMessage());
            }
        }
        checked.add(name);
    }

    private static boolean isEmbeddedDocument(String key) {
        return "layoutJson".equals(key) || "diagramJson".equals(key);
    }

    private static boolean interestingJson(Path path) {
        String name = path.getFileName().toString();
        if (name.equals("bundle.json")) {
            return true;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".json")) {
            return false;
        }
        if (lower.contains("layout") || lower.contains("mimic")) {
            return true;
        }
        Path parent = path.getParent();
        return parent != null && "dashboards".equals(parent.getFileName().toString());
    }

    private static Path repoRoot() {
        Path cwd = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        for (int depth = 0; depth <= 6 && cwd != null; depth++) {
            if (Files.isDirectory(cwd.resolve("examples"))
                    && Files.isDirectory(cwd.resolve("packages"))) {
                return cwd;
            }
            cwd = cwd.getParent();
        }
        throw new IllegalStateException("repository root not found from " + System.getProperty("user.dir"));
    }

    private static String stored(PlatformObject node, String name) {
        return String.valueOf(node.getVariable(name).orElseThrow().value().orElseThrow().firstRow().get("value"));
    }
}
