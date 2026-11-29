package com.ispf.server.docs;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Serves an allowlisted subset of product Markdown docs for the in-console textbook.
 * Resolution order: {@code ISPF_DOCS_ROOT} / configured root, source-tree walk from CWD,
 * then classpath {@code /platform-docs/{locale}/…} (packaged into the server JAR).
 */
@Service
public class PlatformDocsService {

    private static final Set<String> LOCALES = Set.of("en", "ru");

    /** slug → relative path under docs/{locale}/ (no leading slash, .md required). */
    private static final Map<String, String> ALLOWED = new LinkedHashMap<>();

    static {
        ALLOWED.put("learn", "learn.md");
        ALLOWED.put("getting-started", "getting-started.md");
        ALLOWED.put("product", "product.md");
        ALLOWED.put("architecture", "architecture.md");
        ALLOWED.put("virt-cluster", "virt-cluster.md");
        ALLOWED.put("object-model", "object-model.md");
        ALLOWED.put("drivers", "drivers.md");
        ALLOWED.put("blueprints", "blueprints.md");
        ALLOWED.put("application-principles", "application-principles.md");
        ALLOWED.put("platform-logic", "platform-logic.md");
        ALLOWED.put("object-functions", "object-functions.md");
        ALLOWED.put("bindings", "bindings.md");
        ALLOWED.put("expression-language", "expression-language.md");
        ALLOWED.put("variable-history", "variable-history.md");
        ALLOWED.put("historian-tiers", "historian-tiers.md");
        ALLOWED.put("automation", "automation.md");
        ALLOWED.put("workflows", "workflows.md");
        ALLOWED.put("messaging", "messaging.md");
        ALLOWED.put("dashboards", "dashboards.md");
        ALLOWED.put("widgets", "widgets.md");
        ALLOWED.put("scada", "scada.md");
        ALLOWED.put("reports", "reports.md");
        ALLOWED.put("operator-guide", "operator-guide.md");
        ALLOWED.put("operator-apps", "operator-apps.md");
        ALLOWED.put("web-console", "web-console.md");
        ALLOWED.put("ai-development", "ai-development.md");
        ALLOWED.put("ai-agent", "ai-agent.md");
        ALLOWED.put("security", "security.md");
        ALLOWED.put("multi-tenant", "multi-tenant.md");
        ALLOWED.put("marketplace", "marketplace.md");
        ALLOWED.put("applications", "applications.md");
        ALLOWED.put("external-ide", "external-ide.md");
        ALLOWED.put("anti-patterns", "anti-patterns.md");
        ALLOWED.put("solution-developer-guide", "solution-developer-guide.md");
        ALLOWED.put("deployment", "deployment.md");
        ALLOWED.put("air-gap-deployment", "air-gap-deployment.md");
        ALLOWED.put("cluster", "cluster.md");
        ALLOWED.put("federation", "federation.md");
        ALLOWED.put("observability", "observability.md");
        ALLOWED.put("troubleshooting", "troubleshooting.md");
        ALLOWED.put("collaboration", "collaboration.md");
        ALLOWED.put("api", "api.md");
        ALLOWED.put("plugins", "plugins.md");
        ALLOWED.put("known-limitations", "known-limitations.md");
        ALLOWED.put("glossary", "glossary.md");
        ALLOWED.put("customer-demo-playbook", "customer-demo-playbook.md");
        ALLOWED.put("lab-training", "lab-training.md");
        ALLOWED.put("lab-without-plc", "lab-without-plc.md");
        ALLOWED.put("reference-building-hvac-walkthrough", "reference-building-hvac-walkthrough.md");
        ALLOWED.put("reference-mini-tec-walkthrough", "reference-mini-tec-walkthrough.md");
        ALLOWED.put("reference-mes-walkthrough", "reference-mes-walkthrough.md");
    }

    private final Optional<Path> configuredRoot;

    public PlatformDocsService(
            @Value("${ispf.docs.root:#{null}}") String configuredRoot
    ) {
        this.configuredRoot = configuredRoot == null || configuredRoot.isBlank()
                ? Optional.empty()
                : Optional.of(Path.of(configuredRoot).toAbsolutePath().normalize());
    }

    public List<Map<String, String>> listCatalog(String locale) {
        String loc = normalizeLocale(locale);
        List<Map<String, String>> rows = new ArrayList<>();
        for (Map.Entry<String, String> entry : ALLOWED.entrySet()) {
            if (documentExists(loc, entry.getKey()) || documentExists("en", entry.getKey())) {
                rows.add(Map.of(
                        "slug", entry.getKey(),
                        "locale", loc,
                        "title", titleFromFileName(entry.getValue())
                ));
            }
        }
        return rows;
    }

    public Map<String, Object> readDocument(String locale, String slug) {
        String loc = normalizeLocale(locale);
        String key = slug == null ? "" : slug.trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED.containsKey(key)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown document");
        }
        ResolvedDoc resolved = resolveDocument(loc, key);
        if (resolved == null && !"en".equals(loc)) {
            resolved = resolveDocument("en", key);
        }
        if (resolved == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Document file not found on this installation (set ISPF_DOCS_ROOT or use a build that packages platform docs)."
            );
        }
        return Map.of(
                "slug", key,
                "locale", resolved.locale(),
                "path", "docs/" + resolved.locale() + "/" + ALLOWED.get(key),
                "title", extractTitle(resolved.markdown(), key),
                "markdown", resolved.markdown()
        );
    }

    private boolean documentExists(String locale, String slug) {
        return resolveDocument(locale, slug) != null;
    }

    private ResolvedDoc resolveDocument(String locale, String slug) {
        String relative = ALLOWED.get(slug);
        if (relative == null) {
            return null;
        }
        Path file = resolveFile(locale, relative);
        if (file != null && Files.isRegularFile(file)) {
            try {
                return new ResolvedDoc(locale, Files.readString(file, StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // fall through to classpath
            }
        }
        String classpath = "platform-docs/" + locale + "/" + relative;
        ClassPathResource resource = new ClassPathResource(classpath);
        if (!resource.exists()) {
            return null;
        }
        try (InputStream in = resource.getInputStream()) {
            return new ResolvedDoc(locale, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException ex) {
            return null;
        }
    }

    private Path resolveFile(String locale, String relative) {
        Path docsRoot = findDocsRoot().orElse(null);
        if (docsRoot == null) {
            return null;
        }
        Path localeRoot = docsRoot.resolve(locale).normalize();
        Path candidate = localeRoot.resolve(relative).normalize();
        if (!candidate.startsWith(localeRoot) || !Files.isRegularFile(candidate)) {
            return null;
        }
        try {
            Path realLocaleRoot = localeRoot.toRealPath();
            Path real = candidate.toRealPath();
            if (!real.startsWith(realLocaleRoot)) {
                return null;
            }
            return real;
        } catch (IOException ex) {
            return null;
        }
    }

    private Optional<Path> findDocsRoot() {
        if (configuredRoot.isPresent()) {
            Path root = configuredRoot.get();
            if (Files.isDirectory(root.resolve("en")) || Files.isDirectory(root.resolve("ru"))) {
                return Optional.of(root);
            }
            Path nested = root.resolve("docs");
            if (Files.isDirectory(nested.resolve("en"))) {
                return Optional.of(nested);
            }
        }
        Path cwd = Path.of("").toAbsolutePath().normalize();
        Path cursor = cwd;
        for (int i = 0; i < 8 && cursor != null; i++) {
            Path docs = cursor.resolve("docs");
            if (Files.isDirectory(docs.resolve("en"))) {
                return Optional.of(docs);
            }
            cursor = cursor.getParent();
        }
        return Optional.empty();
    }

    private static String normalizeLocale(String locale) {
        String loc = locale == null ? "en" : locale.trim().toLowerCase(Locale.ROOT);
        if (loc.startsWith("ru")) {
            return "ru";
        }
        return "en";
    }

    private static String titleFromFileName(String fileName) {
        String base = fileName.endsWith(".md") ? fileName.substring(0, fileName.length() - 3) : fileName;
        return base.replace('-', ' ');
    }

    private static String extractTitle(String markdown, String fallbackSlug) {
        for (String line : markdown.split("\n", 40)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("# ")) {
                return trimmed.substring(2).trim();
            }
        }
        return titleFromFileName(fallbackSlug + ".md");
    }

    private record ResolvedDoc(String locale, String markdown) {
    }
}
