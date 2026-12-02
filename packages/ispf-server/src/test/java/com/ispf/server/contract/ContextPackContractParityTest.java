package com.ispf.server.contract;

import com.ispf.driver.DriverMaturity;
import com.ispf.server.application.bundle.ApplicationBundleDeployService;
import com.ispf.server.application.bundle.BundleManifestValidator;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.driver.DriverCatalogMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Divergence / parity test ensuring freshly generated ContextPack artifacts and generated
 * driver docs stay 100% derived from live Java registries and TypeScript/JSON schemas —
 * never comparing against committed static {@code context-pack.json} files.
 */
class ContextPackContractParityTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    void generatedContextPackAndCatalogDocsMatchLiveRegistries(@TempDir Path tempDir) throws Exception {
        Path root = repoRoot();
        String python = resolvePython();

        Path generatedPack = tempDir.resolve("ispf-context-pack.json");
        runCommand(root, python, "tools/ai-pack/build.py", "--output", generatedPack.toString(), "--no-embed");
        runCommand(root, python, "tools/ai-pack/build.py", "--check");
        runCommand(root, python, "tools/driver-stubs/generate-driver-catalog-docs.py", "--check");

        @SuppressWarnings("unchecked")
        Map<String, Object> pack = OBJECT_MAPPER.readValue(Files.readString(generatedPack), Map.class);

        verifyScriptSteps(root, pack);
        verifyWidgetTypes(root, pack);
        verifyBundleManifest(root, pack);
        verifyDriverCatalog(root, pack);
        verifyDriverCatalogDocs(root);
    }

    private static void verifyScriptSteps(Path root, Map<String, Object> pack) throws IOException {
        @SuppressWarnings("unchecked")
        List<String> packSteps = (List<String>) pack.get("scriptSteps");
        assertNotNull(packSteps, "scriptSteps missing in generated context pack");
        Set<String> packStepSet = new LinkedHashSet<>(packSteps);
        assertEquals(packSteps.size(), packStepSet.size(), "duplicate entries in generated scriptSteps");

        Set<String> validatorSteps = FunctionScriptValidator.knownSteps();
        assertEquals(validatorSteps, packStepSet, "generated scriptSteps drifted from FunctionScriptValidator");

        String engineSource = Files.readString(root.resolve(
                "packages/ispf-server/src/main/java/com/ispf/server/application/script/FunctionScriptEngine.java"
        ));
        Matcher switchMatcher = Pattern
                .compile("return switch \\(type\\)\\s*\\{(.*?)\\n\\s*default\\s*->", Pattern.DOTALL)
                .matcher(engineSource);
        assertTrue(switchMatcher.find(), "FunctionScriptEngine switch(type) not found");
        Set<String> engineSteps = new LinkedHashSet<>();
        Matcher caseMatcher = Pattern.compile("\\bcase\\s+([^->\\n]+)->").matcher(switchMatcher.group(1));
        while (caseMatcher.find()) {
            Matcher lit = Pattern.compile("\"([^\"]+)\"").matcher(caseMatcher.group(1));
            while (lit.find()) {
                engineSteps.add(lit.group(1));
            }
        }
        assertEquals(validatorSteps, engineSteps, "FunctionScriptValidator.knownSteps drifted from FunctionScriptEngine");
    }

    private static void verifyWidgetTypes(Path root, Map<String, Object> pack) throws IOException {
        @SuppressWarnings("unchecked")
        List<String> packWidgets = (List<String>) pack.get("widgetTypes");
        assertNotNull(packWidgets, "widgetTypes missing in generated context pack");
        Set<String> packWidgetSet = new LinkedHashSet<>(packWidgets);
        assertEquals(packWidgets.size(), packWidgetSet.size(), "duplicate entries in generated widgetTypes");

        Set<String> validatorWidgets = BundleManifestValidator.knownWidgetTypes();
        assertTrue(validatorWidgets.contains("scada-mimic"), "validator must include scada-mimic");
        assertEquals(validatorWidgets, packWidgetSet, "generated widgetTypes drifted from BundleManifestValidator");

        String dashboardTs = Files.readString(root.resolve("apps/web-console/src/types/dashboard.ts"));
        Matcher unionMatcher = Pattern
                .compile("export type WidgetType\\s*=(.*?);", Pattern.DOTALL)
                .matcher(dashboardTs);
        assertTrue(unionMatcher.find(), "WidgetType union not found in dashboard.ts");
        Set<String> tsUnion = extractQuotedLiterals(unionMatcher.group(1));
        assertEquals(validatorWidgets, tsUnion, "web-console WidgetType union drifted from BundleManifestValidator");

        Matcher arrayMatcher = Pattern
                .compile("export const WIDGET_TYPES[^=]*=\\s*\\(\\s*\\[(.*?)\\]", Pattern.DOTALL)
                .matcher(dashboardTs);
        assertTrue(arrayMatcher.find(), "WIDGET_TYPES array not found in dashboard.ts");
        Set<String> tsArray = extractQuotedLiterals(arrayMatcher.group(1));
        assertEquals(validatorWidgets, tsArray, "web-console WIDGET_TYPES array drifted from BundleManifestValidator");
    }

    @SuppressWarnings("unchecked")
    private static void verifyBundleManifest(Path root, Map<String, Object> pack) throws IOException {
        Map<String, Object> bundleManifest = (Map<String, Object>) pack.get("bundleManifest");
        assertNotNull(bundleManifest, "bundleManifest missing in generated context pack");
        List<String> packFields = (List<String>) bundleManifest.get("fields");
        assertNotNull(packFields, "bundleManifest.fields missing");
        Set<String> packFieldSet = new LinkedHashSet<>(packFields);
        assertEquals(packFields.size(), packFieldSet.size(), "duplicate entries in bundleManifest.fields");

        Set<String> recordFields = Arrays.stream(ApplicationBundleDeployService.BundleManifest.class.getRecordComponents())
                .map(RecordComponent::getName)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        assertEquals(recordFields, packFieldSet, "bundleManifest.fields drifted from BundleManifest record");

        Map<String, Object> rawSchema = OBJECT_MAPPER.readValue(
                Files.readString(root.resolve("packages/ispf-server/src/main/resources/schema/bundle.schema.json")),
                Map.class
        );
        Map<String, Object> schemaProps = (Map<String, Object>) rawSchema.get("properties");
        assertEquals(recordFields, schemaProps.keySet(), "bundle.schema.json properties drifted from BundleManifest record");

        Map<String, Object> packSchema = (Map<String, Object>) pack.get("bundleSchema");
        assertEquals(rawSchema, packSchema, "generated bundleSchema drifted from bundle.schema.json");
    }

    @SuppressWarnings("unchecked")
    private static void verifyDriverCatalog(Path root, Map<String, Object> pack) throws IOException {
        Map<String, Object> rawPacks = OBJECT_MAPPER.readValue(
                Files.readString(root.resolve("gradle/driver-packs.json")),
                Map.class
        );
        Map<String, String> packByDriverId = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : rawPacks.entrySet()) {
            Map<String, Object> meta = (Map<String, Object>) entry.getValue();
            packByDriverId.put(String.valueOf(meta.get("driverId")), entry.getKey());
        }

        Set<String> stubIds = DriverCatalogMetadata.protocolStubIds();
        assertTrue(stubIds.isEmpty(), "protocol-stub-ids.json should stay empty, found: " + stubIds);

        Set<String> expectedDriverIds = new LinkedHashSet<>(DriverCatalogMetadata.matrixDriverIds());
        expectedDriverIds.addAll(stubIds);
        assertEquals(packByDriverId.keySet(), expectedDriverIds, "driver-packs.json drifted from DriverProductionMatrix");

        List<Map<String, Object>> catalog = (List<Map<String, Object>>) pack.get("driverCatalog");
        assertNotNull(catalog, "driverCatalog missing in generated context pack");
        Map<String, Map<String, Object>> byDriverId = new LinkedHashMap<>();
        for (Map<String, Object> row : catalog) {
            String driverId = String.valueOf(row.get("driverId"));
            byDriverId.put(driverId, row);
        }
        assertEquals(expectedDriverIds, byDriverId.keySet(), "generated driverCatalog IDs drifted from matrix");

        Map<String, Integer> expectedMaturityCounts = new TreeMap<>();
        for (String driverId : expectedDriverIds) {
            Map<String, Object> row = byDriverId.get(driverId);
            DriverMaturity expectedMaturity = DriverCatalogMetadata.resolveMaturity(driverId);
            expectedMaturityCounts.merge(expectedMaturity.name(), 1, Integer::sum);

            assertEquals(expectedMaturity.name(), row.get("maturity"), driverId + " maturity mismatch");
            assertEquals(packByDriverId.get(driverId), row.get("module"), driverId + " module mismatch");

            Set<String> expectedCaps = DriverCatalogMetadata.resolveCapabilities(driverId);
            Set<String> actualCaps = new LinkedHashSet<>((List<String>) row.get("capabilities"));
            assertEquals(expectedCaps, actualCaps, driverId + " capabilities mismatch");
            assertEquals(!expectedCaps.contains("write"), row.get("readOnly"), driverId + " readOnly mismatch");
            assertEquals(DriverCatalogMetadata.resolveEvidence(driverId).name(), row.get("evidence"), driverId + " evidence");
            assertEquals(DriverCatalogMetadata.top10Industrial().contains(driverId), row.get("top10"), driverId + " top10");
            assertEquals(DriverCatalogMetadata.top20Industrial().contains(driverId), row.get("top20"), driverId + " top20");

            String desc = String.valueOf(row.get("description"));
            assertFalse(desc.isBlank(), driverId + " description blank");
            if (expectedMaturity == DriverMaturity.PRODUCTION) {
                assertFalse(desc.toLowerCase().contains("stub"), driverId + " PRODUCTION description mentions stub: " + desc);
            }
        }

        Map<String, Object> summary = (Map<String, Object>) pack.get("driverReadinessSummary");
        assertNotNull(summary, "driverReadinessSummary missing");
        assertEquals(expectedDriverIds.size(), ((Number) summary.get("catalogSize")).intValue());
        Map<String, Object> byMaturityRaw = (Map<String, Object>) summary.get("byMaturity");
        Map<String, Integer> actualMaturityCounts = new TreeMap<>();
        byMaturityRaw.forEach((k, v) -> actualMaturityCounts.put(k, ((Number) v).intValue()));
        assertEquals(expectedMaturityCounts, actualMaturityCounts, "driverReadinessSummary.byMaturity mismatch");
    }

    private static void verifyDriverCatalogDocs(Path root) throws IOException {
        for (String relPath : List.of("docs/en/drivers.md", "docs/ru/drivers.md")) {
            String doc = Files.readString(root.resolve(relPath));
            Pattern sectionPattern = Pattern.compile(
                    "### (?:Complete `driverId` catalog|Полный каталог `driverId`)([\\s\\S]*?)(?=\\n### |\\n## |\\z)"
            );
            Matcher sectionMatcher = sectionPattern.matcher(doc);
            assertTrue(sectionMatcher.find(), "Catalog table section missing in " + relPath);

            Matcher rowMatcher = Pattern
                    .compile("^\\|\\s*`([^`]+)`\\s*\\|\\s*`([^`]+)`\\s*\\|\\s*(PRODUCTION|BETA|STUB)\\s*\\|", Pattern.MULTILINE)
                    .matcher(sectionMatcher.group(1));
            Map<String, String> docMaturityByDriver = new LinkedHashMap<>();
            while (rowMatcher.find()) {
                docMaturityByDriver.put(rowMatcher.group(1), rowMatcher.group(3));
            }
            assertEquals(
                    DriverCatalogMetadata.matrixDriverIds(),
                    docMaturityByDriver.keySet(),
                    relPath + " catalog rows drifted from DriverProductionMatrix"
            );
            for (Map.Entry<String, String> entry : docMaturityByDriver.entrySet()) {
                assertEquals(
                        DriverCatalogMetadata.resolveMaturity(entry.getKey()).name(),
                        entry.getValue(),
                        relPath + " maturity label drifted for " + entry.getKey()
                );
                assertFalse("STUB".equals(entry.getValue()), relPath + " still marks " + entry.getKey() + " as STUB");
            }
        }
    }

    private static Set<String> extractQuotedLiterals(String source) {
        Set<String> values = new LinkedHashSet<>();
        Matcher matcher = Pattern.compile("\"([^\"]+)\"").matcher(source);
        while (matcher.find()) {
            values.add(matcher.group(1));
        }
        return values;
    }

    private static Path repoRoot() {
        for (Path candidate : List.of(Path.of("").toAbsolutePath(), Path.of("..", "..").toAbsolutePath().normalize())) {
            if (Files.isDirectory(candidate.resolve("packages")) && Files.isRegularFile(candidate.resolve("gradle/driver-packs.json"))) {
                return candidate;
            }
        }
        throw new IllegalStateException("Repository root not found from " + Path.of("").toAbsolutePath());
    }

    private static String resolvePython() {
        String env = System.getenv("PYTHON");
        if (env != null && !env.isBlank()) {
            return env;
        }
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        for (String cmd : windows ? List.of("python", "python3") : List.of("python3", "python")) {
            try {
                Process p = new ProcessBuilder(cmd, "--version").start();
                if (p.waitFor() == 0) {
                    return cmd;
                }
            } catch (Exception ignored) {
                // try next candidate
            }
        }
        throw new IllegalStateException("Python 3 executable not found on PATH");
    }

    private static void runCommand(Path workdir, String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command)
                .directory(workdir.toFile())
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = process.waitFor();
        assertEquals(0, exit, "Command failed (" + String.join(" ", command) + "):\n" + output);
    }
}
