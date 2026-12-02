package com.ispf.server.contract;

import com.ispf.driver.DriverMaturity;
import com.ispf.server.application.bundle.ApplicationBundleDeployService;
import com.ispf.server.application.bundle.BundleManifestValidator;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.driver.DriverCatalogMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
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
import java.util.concurrent.TimeUnit;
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
    private static final long COMMAND_TIMEOUT_MINUTES = 3;
    /** Drivers with no external peer by design; ODBC is excluded (its tests run through H2, not an ODBC bridge). */
    private static final Set<String> NO_EXTERNAL_PEER = Set.of("virtual", "file", "folder", "application", "flexible", "jdbc");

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

    @Test
    void catalogGeneratorNamesMissingSpliceMarkerAndFile(@TempDir Path tempDir) throws Exception {
        Path root = repoRoot();
        String python = resolvePython();
        Path doc = tempDir.resolve("drivers.md");
        Files.writeString(doc, "## Registered driver catalog (1)\n\nbody without the end heading\n", StandardCharsets.UTF_8);
        String script = """
                import importlib.util, pathlib, sys
                spec = importlib.util.spec_from_file_location('gen', 'tools/driver-stubs/generate-driver-catalog-docs.py')
                mod = importlib.util.module_from_spec(spec)
                spec.loader.exec_module(mod)
                doc = pathlib.Path(sys.argv[1])
                def msg(pattern, end):
                    try:
                        mod.extract_spliced(doc, pattern, end, 'x')
                    except SystemExit as e:
                        return str(e)
                    raise AssertionError('expected SystemExit')
                end_msg = msg(mod.EN_CATALOG_HEADING, '### Missing end heading')
                assert 'End marker not found' in end_msg and '### Missing end heading' in end_msg and str(doc) in end_msg, end_msg
                start_msg = msg(mod.RU_CATALOG_HEADING, '### x')
                assert 'Start heading not found' in start_msg and str(doc) in start_msg, start_msg
                """;
        runCommand(root, python, "-c", script, doc.toString());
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

        Set<String> interopModules = interopWorkflowModules(root);
        Map<String, Integer> expectedMaturityCounts = new TreeMap<>();
        for (String driverId : expectedDriverIds) {
            Map<String, Object> row = byDriverId.get(driverId);
            DriverMaturity expectedMaturity = DriverCatalogMetadata.resolveMaturity(driverId);
            expectedMaturityCounts.merge(expectedMaturity.name(), 1, Integer::sum);

            assertEquals(expectedMaturity.name(), row.get("maturity"), driverId + " maturity mismatch");
            assertEquals(expectedAssurance(driverId, interopModules), row.get("assurance"), driverId + " assurance mismatch");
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
                    .compile("^\\|\\s*`([^`]+)`\\s*\\|\\s*`([^`]+)`\\s*\\|\\s*(PRODUCTION|LAB-TESTED|BETA|STUB)\\s*\\|\\s*(PRODUCTION|BETA|STUB)\\s*\\|", Pattern.MULTILINE)
                    .matcher(sectionMatcher.group(1));
            Map<String, String> docAssuranceByDriver = new LinkedHashMap<>();
            Map<String, String> docMaturityByDriver = new LinkedHashMap<>();
            while (rowMatcher.find()) {
                docAssuranceByDriver.put(rowMatcher.group(1), rowMatcher.group(3));
                docMaturityByDriver.put(rowMatcher.group(1), rowMatcher.group(4));
            }
            assertEquals(
                    DriverCatalogMetadata.matrixDriverIds(),
                    docAssuranceByDriver.keySet(),
                    relPath + " catalog rows drifted from DriverProductionMatrix"
            );
            Set<String> interopModules = interopWorkflowModules(root);
            Map<String, Integer> assuranceCounts = new TreeMap<>();
            for (String driverId : docAssuranceByDriver.keySet()) {
                String registry = DriverCatalogMetadata.resolveMaturity(driverId).name();
                assertEquals(registry, docMaturityByDriver.get(driverId), relPath + " registry maturity drifted for " + driverId);
                String label = docAssuranceByDriver.get(driverId);
                assuranceCounts.merge(label, 1, Integer::sum);
                assertFalse("STUB".equals(label), relPath + " still marks " + driverId + " as STUB");
                assertEquals(expectedAssurance(driverId, interopModules), label, relPath + " assurance label drifted for " + driverId);
            }
            verifyAssuranceMarker(root, assuranceCounts);
            if (relPath.contains("/ru/")) {
                Matcher rowLine = Pattern.compile("^\\|\\s*`([^`]+)`\\s*\\|.*\\|\\s*([^|]*)\\|\\s*$", Pattern.MULTILINE)
                        .matcher(sectionMatcher.group(1));
                int checked = 0;
                while (rowLine.find()) {
                    if (!docAssuranceByDriver.containsKey(rowLine.group(1))) {
                        continue;
                    }
                    checked++;
                    assertTrue(Pattern.compile("\\p{IsCyrillic}").matcher(rowLine.group(2)).find(),
                            relPath + " has no Russian description for driver " + rowLine.group(1)
                                    + " (add it to PURPOSE_RU in tools/driver-stubs/generate-driver-catalog-docs.py)");
                }
                assertEquals(docAssuranceByDriver.size(), checked, relPath + " description rows not all inspected");
            }
        }
    }

    /**
     * Conservative, tender-facing label rule. PRODUCTION assurance needs a real peer: named field
     * verification, a third-party fixture in the interop CI matrix, or no external peer by design.
     * A registry PRODUCTION driver with only an in-process lab codec is LAB-TESTED.
     */
    private static String expectedAssurance(String driverId, Set<String> interopModules) {
        DriverMaturity registry = DriverCatalogMetadata.resolveMaturity(driverId);
        if (registry != DriverMaturity.PRODUCTION) {
            return registry.name();
        }
        boolean field = "FIELD".equals(DriverCatalogMetadata.resolveEvidence(driverId).name());
        boolean interop = DriverCatalogMetadata.interopGradleModule(driverId).filter(interopModules::contains).isPresent();
        return field || interop || NO_EXTERNAL_PEER.contains(driverId) ? "PRODUCTION" : "LAB-TESTED";
    }

    private static Set<String> interopWorkflowModules(Path root) throws IOException {
        Set<String> modules = new LinkedHashSet<>();
        boolean inModuleList = false;
        for (String line : Files.readAllLines(root.resolve(".github/workflows/driver-interop.yml"))) {
            if (line.matches("^\\s+module:\\s*$")) {
                inModuleList = true;
                continue;
            }
            if (!inModuleList) {
                continue;
            }
            Matcher item = Pattern.compile("^\\s+-\\s+(ispf-driver-[\\w-]+)\\s*$").matcher(line);
            if (item.matches()) {
                modules.add(item.group(1));
            } else if (!line.isBlank()) {
                inModuleList = false;
            }
        }
        assertFalse(modules.isEmpty(), "no interop modules parsed from driver-interop.yml");
        return modules;
    }

    private static void verifyAssuranceMarker(Path root, Map<String, Integer> counts) throws IOException {
        Matcher marker = Pattern
                .compile("<!--\\s*assurance-counts:\\s*production=(\\d+)\\s+lab-tested=(\\d+)\\s+beta=(\\d+)\\s+stub=(\\d+)\\s*-->")
                .matcher(Files.readString(root.resolve("docs/en/drivers.md")));
        assertTrue(marker.find(), "docs/en/drivers.md must carry an <!-- assurance-counts: ... --> marker");
        assertEquals(counts.getOrDefault("PRODUCTION", 0), Integer.parseInt(marker.group(1)), "assurance PRODUCTION count stale");
        assertEquals(counts.getOrDefault("LAB-TESTED", 0), Integer.parseInt(marker.group(2)), "assurance LAB-TESTED count stale");
        assertEquals(counts.getOrDefault("BETA", 0), Integer.parseInt(marker.group(3)), "assurance BETA count stale");
        assertEquals(counts.getOrDefault("STUB", 0), Integer.parseInt(marker.group(4)), "assurance STUB count stale");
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
                if (p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0) {
                    return cmd;
                }
            } catch (Exception ignored) {
                // try next candidate
            }
        }
        throw new IllegalStateException("Python 3 executable not found on PATH");
    }

    private static void runCommand(Path workdir, String... command) throws IOException, InterruptedException {
        String rendered = String.join(" ", command);
        long startedNanos = System.nanoTime();
        Process process = new ProcessBuilder(command)
                .directory(workdir.toFile())
                .redirectErrorStream(true)
                .start();
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (var in = process.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    synchronized (captured) {
                        captured.write(buf, 0, n);
                    }
                }
            } catch (IOException ignored) {
                // stream closed when the process is destroyed on timeout
            }
        }, "contract-parity-reader");
        reader.setDaemon(true);
        reader.start();
        boolean finished = process.waitFor(COMMAND_TIMEOUT_MINUTES, TimeUnit.MINUTES);
        if (!finished) {
            long pid = process.pid();
            process.destroyForcibly();
            process.waitFor(10, TimeUnit.SECONDS);
            reader.join(5_000);
            throw new AssertionError("Command timed out after " + COMMAND_TIMEOUT_MINUTES + " min (limit "
                    + TimeUnit.MINUTES.toSeconds(COMMAND_TIMEOUT_MINUTES) + "s, pid " + pid + ", workdir "
                    + workdir + ", killed): " + rendered + "\nOutput captured before the kill:\n"
                    + (capturedText(captured).isEmpty() ? "<none: no output was produced>" : capturedText(captured)));
        }
        reader.join(5_000);
        int exit = process.exitValue();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
        assertEquals(0, exit, "Command failed with exit code " + exit + " after " + elapsedMs + " ms (" + rendered
                + ", workdir " + workdir + "); combined stdout/stderr:\n" + capturedText(captured));
    }

    /** Decodes the whole captured byte stream once, so multi-byte UTF-8 sequences are never split. */
    private static String capturedText(ByteArrayOutputStream captured) {
        synchronized (captured) {
            return captured.toString(StandardCharsets.UTF_8);
        }
    }
}
