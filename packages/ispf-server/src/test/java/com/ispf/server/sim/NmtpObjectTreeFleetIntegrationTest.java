package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Creates SYNTHETIC equipment twins under the object tree, binds an NMTP-style model via
 * {@code treeBindings}, runs a short replication, and optionally writes KPIs back.
 */
@SpringBootTest
@ActiveProfiles("test")
class NmtpObjectTreeFleetIntegrationTest {

    private static final String FLEET_ROOT = "root.platform.nmtp-fleet-it";
    private static final Authentication ADMIN = UsernamePasswordAuthenticationToken.authenticated(
            "admin",
            "n/a",
            List.of(new SimpleGrantedAuthority("ROLE_ADMIN"), new SimpleGrantedAuthority("admin"))
    );

    private static final DataSchema DOUBLE_VALUE = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();
    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private SimTwinService twinService;

    @Autowired
    private ObjectMapper objectMapper;

    private final List<String> createdPaths = new ArrayList<>();

    @AfterEach
    void cleanup() {
        // best-effort: delete deepest paths first
        createdPaths.stream()
                .sorted((a, b) -> Integer.compare(b.length(), a.length()))
                .forEach(path -> {
                    try {
                        if (objectManager.tree().findByPath(path).isPresent()) {
                            objectManager.delete(path);
                        }
                    } catch (RuntimeException ignored) {
                        // isolation for other suites
                    }
                });
        createdPaths.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void createsTreeTwinsBindsAndOptionallyWritesBack() throws Exception {
        // Scaled mix for CI (sum=12); full 300 is examples/nmtp-sim/object-tree-fleet/
        Map<String, Integer> mix = Map.of(
                "cranes", 4,
                "tractors", 3,
                "loaders", 2,
                "crews", 2,
                "berths", 1
        );
        ensureFolder(FLEET_ROOT, "NMTP IT fleet");
        for (Map.Entry<String, Integer> e : mix.entrySet()) {
            String poolPath = FLEET_ROOT + "." + e.getKey();
            ensureFolder(poolPath, e.getKey());
            for (int i = 1; i <= e.getValue(); i++) {
                String name = e.getKey().substring(0, e.getKey().length() - 1) + "-" + String.format("%03d", i);
                if ("berths".equals(e.getKey())) {
                    name = "berth-" + String.format("%03d", i);
                }
                String path = createUnit(poolPath, name, e.getKey());
                createdPaths.add(path);
            }
        }
        String resultsPath = createResultsNode();

        Map<String, Object> document = treeBoundDocument(mix);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("document", document);
        body.put("run", true);
        body.put("seed", 7L);
        body.put("writeBack", true);

        Map<String, Object> out = twinService.bindAndRun(body, ADMIN);

        assertThat(out.get("matchedUnitCount")).isEqualTo(12);
        assertThat(out.get("kpi")).isInstanceOf(Map.class);
        Map<String, Object> treeUnits = (Map<String, Object>) out.get("treeUnits");
        assertThat(treeUnits).containsKeys("cranes", "tractors", "loaders", "crews", "berths");
        assertThat((List<?>) treeUnits.get("cranes")).hasSize(4);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> resources = (List<Map<String, Object>>) out.get("expandedResources");
        Map<String, Object> cranes = resources.stream()
                .filter(r -> "cranes".equals(String.valueOf(r.get("id"))))
                .findFirst()
                .orElseThrow();
        assertThat(cranes.get("capacity")).isEqualTo(4);
        assertThat(cranes.get("treeUnitCount")).isEqualTo(4);

        Map<String, Object> writeBack = (Map<String, Object>) out.get("writeBack");
        assertThat(writeBack.get("attempted")).isEqualTo(true);
        @SuppressWarnings("unchecked")
        List<String> written = (List<String>) writeBack.get("written");
        assertThat(written).isNotEmpty();
        assertThat(written).anyMatch(w -> w.startsWith(resultsPath + "#"));

        Path manifestPath = resolveExamples("examples/nmtp-sim/object-tree-fleet/units-300.json");
        assertThat(Files.isRegularFile(manifestPath)).isTrue();
        Map<String, Object> manifest = objectMapper.readValue(manifestPath.toFile(), Map.class);
        assertThat(manifest.get("targetUnits")).isEqualTo(300);
        assertThat((List<?>) manifest.get("units")).hasSize(300);
    }

    private static Path resolveExamples(String relative) {
        Path repoRoot = Path.of("").toAbsolutePath().normalize();
        for (int depth = 0; depth <= 6; depth++) {
            Path candidate = repoRoot.resolve(relative);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            repoRoot = repoRoot.getParent();
            if (repoRoot == null) {
                break;
            }
        }
        return Path.of(relative);
    }

    private Map<String, Object> treeBoundDocument(Map<String, Integer> mix) {
        List<Map<String, Object>> resources = new ArrayList<>();
        List<Map<String, Object>> bindings = new ArrayList<>();
        for (String pool : List.of("cranes", "tractors", "loaders", "crews", "berths")) {
            resources.add(Map.of("id", pool, "kind", "pool", "capacity", 0));
            bindings.add(Map.of(
                    "resourceId", pool,
                    "mode", "unitsFromTree",
                    "selector", Map.of(
                            "parentPath", FLEET_ROOT + "." + pool,
                            "objectType", "CUSTOM",
                            "includeDescendants", true
                    ),
                    "capacityPerObject", 1,
                    "variableNames", List.of("source", "ratedTons", "simUtil", "forecastUtil")
            ));
        }
        Map<String, Object> writeBack = new LinkedHashMap<>();
        writeBack.put("enabled", true);
        writeBack.put("variables", List.of(Map.of(
                "kpi", "util.cranes",
                "objectPath", FLEET_ROOT + ".results",
                "variableName", "forecastUtilCranes"
        )));
        writeBack.put("perUnit", List.of(Map.of(
                "resourceId", "cranes",
                "variableName", "forecastUtil",
                "kpiPrefix", "util."
        )));

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "nmtp-tree-it");
        doc.put("version", "0.0.1");
        doc.put("time", Map.of("unit", "min", "horizon", "30m", "warmup", "0m"));
        doc.put("distributions", Map.of("svc", Map.of("type", "constant", "value", 5)));
        doc.put("resources", resources);
        doc.put("treeBindings", Map.of("resources", bindings, "writeBack", writeBack));
        doc.put("flow", List.of(
                Map.of("id", "src", "block", "Source", "interarrival", 10, "next", "svc"),
                Map.of("id", "svc", "block", "Service", "seize", "cranes", "delay", "dist.svc", "next", "sink"),
                Map.of("id", "sink", "block", "Sink")
        ));
        doc.put("outputs", Map.of("kpi", List.of("departures", "util.cranes")));
        return doc;
    }

    private void ensureFolder(String path, String displayName) {
        if (objectManager.tree().findByPath(path).isPresent()) {
            return;
        }
        int dot = path.lastIndexOf('.');
        String parent = path.substring(0, dot);
        String name = path.substring(dot + 1);
        if (objectManager.tree().findByPath(parent).isEmpty() && parent.startsWith("root.platform.")) {
            ensureFolder(parent, parent.substring(parent.lastIndexOf('.') + 1));
        }
        objectManager.create(parent, name, ObjectType.CUSTOM, displayName, "SYNTHETIC", null);
        createdPaths.add(path);
    }

    private String createUnit(String parentPath, String name, String pool) {
        var node = objectManager.create(parentPath, name, ObjectType.CUSTOM, name, "SYNTHETIC " + pool, null);
        String path = node.path();
        createVar(path, "source", STRING_VALUE, "SYNTHETIC");
        createVar(path, "ratedTons", DOUBLE_VALUE, pool.equals("cranes") || pool.equals("loaders") ? 70.0 : 0.0);
        createVar(path, "simUtil", DOUBLE_VALUE, 0.0);
        createVar(path, "forecastUtil", DOUBLE_VALUE, 0.0);
        return path;
    }

    private String createResultsNode() {
        String path = FLEET_ROOT + ".results";
        if (objectManager.tree().findByPath(path).isEmpty()) {
            objectManager.create(FLEET_ROOT, "results", ObjectType.CUSTOM, "results", "SYNTHETIC", null);
            createdPaths.add(path);
        }
        createVar(path, "forecastUtilCranes", DOUBLE_VALUE, 0.0);
        return path;
    }

    private void createVar(String path, String name, DataSchema schema, Object value) {
        if (objectManager.require(path).getVariable(name).isPresent()) {
            objectManager.setVariableValue(path, name, DataRecord.single(schema, Map.of("value", value)));
            return;
        }
        objectManager.createVariable(
                path,
                name,
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of("value", value)),
                false,
                null
        );
    }
}
