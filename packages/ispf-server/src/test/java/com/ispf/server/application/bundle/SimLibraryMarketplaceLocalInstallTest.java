package com.ispf.server.application.bundle;

import com.ispf.server.config.MarketplaceProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * E4 harness: proves sim library marketplace-pack is installable via the existing
 * local marketplace APIs when {@code ISPF_MARKETPLACE_LOCAL_DIR} /
 * {@code ispf.marketplace.local-bundles-dir} points at
 * {@code examples/sim-libraries/local-catalog}.
 */
@ExtendWith(MockitoExtension.class)
class SimLibraryMarketplaceLocalInstallTest {

    private static final String SLUG = "ispf-sim-library-templates";

    @Mock
    private ApplicationBundleDeployService bundleDeployService;

    @Test
    void localCatalogListsAndInstallsSimLibraryPack() throws Exception {
        Path catalog = resolveLocalCatalog();
        org.junit.jupiter.api.Assumptions.assumeTrue(
                Files.isDirectory(catalog),
                "examples/sim-libraries/local-catalog not found"
        );
        assertTrue(
                Files.isRegularFile(catalog.resolve(SLUG).resolve("listing.manifest.json")),
                "listing.manifest.json required in local-catalog fixture"
        );
        assertTrue(
                Files.isRegularFile(catalog.resolve(SLUG).resolve("bundle.json")),
                "bundle.json required in local-catalog fixture"
        );

        MarketplaceProperties properties = new MarketplaceProperties();
        properties.setLocalBundlesDir(catalog.toString());
        MarketplaceLocalBundleService service = new MarketplaceLocalBundleService(
                properties, new ObjectMapper(), bundleDeployService
        );

        Map<String, Object> listed = service.listLocalBundles();
        assertEquals("OK", listed.get("status"));
        assertTrue(((Number) listed.get("count")).intValue() >= 1);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bundles = (List<Map<String, Object>>) listed.get("bundles");
        Map<String, Object> row = bundles.stream()
                .filter(b -> SLUG.equals(String.valueOf(b.get("slug"))))
                .findFirst()
                .orElseThrow(() -> new AssertionError("slug not listed: " + SLUG));
        assertEquals("OK", row.get("validationStatus"), String.valueOf(row.get("errors")));
        assertEquals("0.2.0", row.get("latestVersion"));

        when(bundleDeployService.deploy(eq(SLUG), any()))
                .thenReturn(Map.of("status", "OK", "deployed", true));
        when(bundleDeployService.supportsOperatorUi(eq(SLUG))).thenReturn(false);

        Map<String, Object> installed = service.installLocalBundle(SLUG);
        assertEquals("OK", installed.get("status"));
        assertEquals("local-marketplace", installed.get("source"));
        assertEquals(SLUG, installed.get("slug"));
        assertEquals(SLUG, installed.get("appId"));
        assertEquals("0.2.0", installed.get("version"));
    }

    private static Path resolveLocalCatalog() {
        Path repoRoot = Path.of(System.getProperty("user.dir"));
        for (int depth = 0; depth <= 4; depth++) {
            Path candidate = repoRoot.resolve("examples/sim-libraries/local-catalog");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            Path parent = repoRoot.getParent();
            if (parent == null) {
                break;
            }
            repoRoot = parent;
        }
        return Path.of("examples/sim-libraries/local-catalog");
    }
}
