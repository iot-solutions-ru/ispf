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
 * Every entry names one route, WebSocket endpoint / message type or MCP tool and must carry a reason.
 * A REST key ending in {@code /**} names a route family (method or {@code *}, then a path prefix).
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
        SKIP,
        /** Open finding; the matching probe is reported but does not fail. Must name the @Disabled reproduction. */
        KNOWN_FINDING;

        static Kind parse(String raw) {
            return Kind.valueOf(raw.trim().replace('-', '_').toUpperCase(Locale.ROOT));
        }
    }

    record Entry(String section, String key, Kind kind, String reason, String tracking) {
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
                String tracking = string(map.get("tracking"));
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
                if (kind == Kind.KNOWN_FINDING && tracking.isBlank()) {
                    problems.add(section.getKey() + ": " + key + " is a known finding without tracking");
                }
                Entry previous = entries.get(section.getKey())
                        .put(key, new Entry(section.getKey(), key, kind, reason, tracking));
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

    /**
     * Exact entry, else the longest REST family entry ({@code "* /api/v1/x/**"} or {@code "POST /api/v1/x/**"})
     * whose prefix covers the route. A family entry also covers routes added later under the same prefix.
     */
    Optional<Entry> find(String section, String key) {
        Entry exact = entries.get(section).get(key);
        if (exact != null || !"rest".equals(section)) {
            return Optional.ofNullable(exact);
        }
        Entry best = null;
        for (Entry entry : entries.get(section).values()) {
            if (covers(entry.key(), key) && (best == null || entry.key().length() > best.key().length())) {
                best = entry;
            }
        }
        return Optional.ofNullable(best);
    }

    static boolean isFamily(String entryKey) {
        return entryKey.endsWith("/**");
    }

    static boolean covers(String entryKey, String routeKey) {
        if (!isFamily(entryKey)) {
            return entryKey.equals(routeKey);
        }
        int entrySpace = entryKey.indexOf(' ');
        int routeSpace = routeKey.indexOf(' ');
        if (entrySpace < 0 || routeSpace < 0) {
            return false;
        }
        String method = entryKey.substring(0, entrySpace);
        String prefix = entryKey.substring(entrySpace + 1, entryKey.length() - 3);
        String path = routeKey.substring(routeSpace + 1);
        return ("*".equals(method) || method.equals(routeKey.substring(0, routeSpace)))
                && (path.equals(prefix) || path.startsWith(prefix + "/"));
    }

    Map<String, Entry> section(String section) {
        return entries.get(section);
    }

    private static String string(Object raw) {
        return raw == null ? "" : raw.toString().trim();
    }
}
