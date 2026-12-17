package com.ispf.server.application.bundle;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bundle product versions are strict {@code MAJOR.MINOR.PATCH} (BL-97).
 * Pre-release tags such as {@code 0.1.0-e1} are rejected at deploy.
 * The NMTP example inlines {@code sim-model.json} into {@code simModels[].document}.
 */
class NmtpSimBundleSyncTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void preReleaseTagsAreNotBundleVersions() {
        assertFalse(BundleSemverSupport.isValid("0.1.0-e1"));
        assertFalse(BundleSemverSupport.isValid("1.0.0-population"));
        assertTrue(BundleSemverSupport.isValid("0.1.0"));
        assertTrue(BundleSemverSupport.isValid("1.0.0"));
    }

    @Test
    void nmtpBundleVersionIsStrictSemverAndDocumentMatchesSimModel() throws Exception {
        Path root = resolveExamplesRoot().resolve("nmtp-sim");
        JsonNode bundle = objectMapper.readTree(Files.readString(root.resolve("bundle.json")));
        JsonNode model = objectMapper.readTree(Files.readString(root.resolve("sim-model.json")));

        assertEquals("0.1.0", bundle.path("version").asText());
        assertTrue(BundleSemverSupport.isValid(bundle.path("version").asText()));
        assertEquals(model, bundle.path("simModels").get(0).path("document"));
    }

    @Test
    void populationFleetBundleVersionIsStrictSemver() throws Exception {
        Path bundlePath = resolveExamplesRoot()
                .resolve("nmtp-sim")
                .resolve("object-tree-fleet")
                .resolve("bundle.json");
        JsonNode bundle = objectMapper.readTree(Files.readString(bundlePath));
        assertEquals("1.0.0", bundle.path("version").asText());
        assertTrue(BundleSemverSupport.isValid(bundle.path("version").asText()));
    }

    private static Path resolveExamplesRoot() {
        Path cwd = Path.of("").toAbsolutePath();
        Path[] candidates = {
                cwd.resolve("examples"),
                cwd.resolve("../../examples").normalize(),
                cwd.getParent() != null ? cwd.getParent().resolve("examples") : null
        };
        for (Path candidate : candidates) {
            if (candidate != null && Files.isDirectory(candidate)) {
                return candidate;
            }
        }
        return cwd.resolve("examples");
    }
}
