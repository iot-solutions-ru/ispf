package com.ispf.server.tenant.matrix;

import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Explicit exceptions for the cross-tenant matrix, loaded from {@value #RESOURCE}.
 * Every entry names exactly one route ({@code METHOD /pattern} as registered), WebSocket endpoint / message type or
 * MCP tool and must carry a reason. Wildcard and prefix keys are rejected: an entry must never cover a route that
 * did not exist when it was written.
 */
final class CrossTenantAllowlist {

    static final String RESOURCE = "/security/cross-tenant-allowlist.yml";

    enum Kind {
        /** Tenant roles must get 403. The matrix asserts it. */
        PLATFORM_ONLY,
        /** Intentionally global data (no tenant resource). Leak and mutation checks still apply. */
        GLOBAL,
        /** The foreign identifier is accepted as a filter; 2xx is allowed. Leak and mutation checks still apply. */
        FILTERED,
        /** No tenant-B fixture exists for this identifier type; the probe uses a random id. Leak and mutation checks still apply. */
        UNSEEDED,
        /** Not probed at all (would end the probing session or has no HTTP semantics). */
        SKIP;

        static Kind parse(String raw) {
            return Kind.valueOf(raw.trim().replace('-', '_').toUpperCase(Locale.ROOT));
        }
    }

    record Entry(String section, String key, Kind kind, String reason) {
    }

    static final Set<String> SECTIONS = Set.of("rest", "websocketEndpoints", "websocketMessages", "mcpTools");

    private final Map<String, Map<String, Entry>> entries;
    private final List<String> problems;

    private CrossTenantAllowlist(Map<String, Map<String, Entry>> entries, List<String> problems) {
        this.entries = entries;
        this.problems = problems;
    }

    static CrossTenantAllowlist load() {
        Map<String, Map<String, Entry>> entries = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        for (String section : SECTIONS) {
            entries.put(section, new LinkedHashMap<>());
        }
        Map<String, Object> root;
        try (InputStream in = CrossTenantAllowlist.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing " + RESOURCE);
            }
            root = new Yaml().load(in);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
        if (root == null) {
            root = Map.of();
        }
        for (Map.Entry<String, Object> section : root.entrySet()) {
            if (!SECTIONS.contains(section.getKey())) {
                problems.add("Unknown allowlist section: " + section.getKey());
                continue;
            }
            if (!(section.getValue() instanceof List<?> rows)) {
                continue;
            }
            for (Object row : rows) {
                if (!(row instanceof Map<?, ?> map)) {
                    problems.add(section.getKey() + ": entry is not a map: " + row);
                    continue;
                }
                String key = string(map.get("key"));
                String kindRaw = string(map.get("kind"));
                String reason = string(map.get("reason"));
                if (key.isBlank() || kindRaw.isBlank()) {
                    problems.add(section.getKey() + ": entry without key or kind: " + map);
                    continue;
                }
                if (reason.isBlank()) {
                    problems.add(section.getKey() + ": " + key + " has no reason");
                }
                Kind kind;
                try {
                    kind = Kind.parse(kindRaw);
                } catch (IllegalArgumentException ex) {
                    problems.add(section.getKey() + ": " + key + " has unknown kind " + kindRaw);
                    continue;
                }
                if (!isExactKey(section.getKey(), key)) {
                    problems.add(section.getKey() + ": " + key + " is not an exact key (no wildcards or prefixes)");
                }
                Entry previous = entries.get(section.getKey())
                        .put(key, new Entry(section.getKey(), key, kind, reason));
                if (previous != null) {
                    problems.add(section.getKey() + ": duplicate entry " + key);
                }
            }
        }
        return new CrossTenantAllowlist(entries, problems);
    }

    List<String> problems() {
        return problems;
    }

    Optional<Entry> find(String section, String key) {
        return Optional.ofNullable(entries.get(section).get(key));
    }

    /** REST: one HTTP method, one space, a path; no {@code *} segment anywhere. Others: no {@code *} either. */
    static boolean isExactKey(String section, String key) {
        if (key.contains("*")) {
            return false;
        }
        if (!"rest".equals(section)) {
            return true;
        }
        return key.matches("[A-Z]+ /\\S*");
    }

    Map<String, Entry> section(String section) {
        return entries.get(section);
    }

    private static String string(Object raw) {
        return raw == null ? "" : raw.toString().trim();
    }
}
