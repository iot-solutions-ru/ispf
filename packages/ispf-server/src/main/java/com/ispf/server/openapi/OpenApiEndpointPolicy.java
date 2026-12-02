package com.ispf.server.openapi;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.Encoding;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.tags.Tag;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Central OpenAPI 3 contract policy: filters out admin-only and internal paths from the
 * default non-admin contract, prunes orphaned component schemas, clears bearer requirements on
 * explicitly public endpoints, assigns consistent domain tags, and keeps output deterministic.
 */
public final class OpenApiEndpointPolicy {

    private static final String SCHEMA_REF_PREFIX = "#/components/schemas/";

    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/api/v1/info",
            "/api/v1/auth/login",
            "/api/v1/auth/logout",
            "/api/v1/auth/config",
            "/api/v1/auth/me"
    );

    /** Actuator is not documented ({@code springdoc.show-actuator=false}); the prefix is a defensive filter. */
    private static final List<String> ADMIN_OR_INTERNAL_PREFIXES = List.of(
            "/actuator",
            "/error",
            "/api/v1/security",
            "/api/v1/federation",
            "/api/v1/tenants",
            "/api/v1/audit",
            "/api/v1/platform/backup",
            "/api/v1/platform/runtime-settings",
            "/api/v1/platform/update",
            "/api/v1/platform/diagnostics",
            "/api/v1/platform/cluster",
            "/api/v1/platform/redis",
            "/api/v1/platform/nats",
            "/api/v1/platform/storage",
            "/api/v1/platform/mcp",
            "/api/v1/platform/reports",
            "/api/v1/platform/automation-index",
            "/api/v1/platform/metrics",
            "/api/v1/platform/function-invocations",
            "/api/v1/platform/function-audit-status",
            "/api/v1/platform/binding-invocations",
            "/api/v1/platform/binding-audit-status",
            "/api/v1/platform/installation-id",
            "/api/v1/platform/license",
            "/api/v1/agent/store-forward",
            "/api/v1/ai/mcp",
            "/api/v1/ai/agent/metrics",
            "/api/v1/certification",
            "/api/v1/partners",
            "/api/v1/objects/by-path/acl",
            "/api/v1/events/journal/purge"
    );

    private record TagRule(String prefix, String tag, String description) {
    }

    private static final List<TagRule> TAG_RULES = List.of(
            new TagRule("/api/v1/auth", "Authentication", "Authentication and session endpoints"),
            new TagRule("/api/v1/info", "Platform Info", "Platform version and capabilities"),
            new TagRule("/api/v1/objects/by-path/functions", "Object Functions & BFF", "Script and Java object functions"),
            new TagRule("/api/v1/bff", "Object Functions & BFF", "Script and Java object functions"),
            new TagRule("/api/v1/objects/by-path/variables/history", "Analytics & Historian", "Variable history, analytics, and reports"),
            new TagRule("/api/v1/platform/analytics", "Analytics & Historian", "Variable history, analytics, and reports"),
            new TagRule("/api/v1/reports", "Analytics & Historian", "Variable history, analytics, and reports"),
            new TagRule("/api/v1/objects", "Objects & Variables", "Object tree nodes, variables, leases, and bindings"),
            new TagRule("/api/v1/applications", "Applications & Bundles", "Application lifecycle, bundles, and outbox"),
            new TagRule("/api/v1/dashboards", "Dashboards & SCADA Mimics", "Dashboards and SVG SCADA mimics"),
            new TagRule("/api/v1/mimics", "Dashboards & SCADA Mimics", "Dashboards and SVG SCADA mimics"),
            new TagRule("/api/v1/scada", "Dashboards & SCADA Mimics", "Dashboards and SVG SCADA mimics"),
            new TagRule("/api/v1/workflows", "Workflows & Work Queue", "BPMN workflows, webhooks, and shift tasks"),
            new TagRule("/api/v1/webhooks/workflows", "Workflows & Work Queue", "BPMN workflows, webhooks, and shift tasks"),
            new TagRule("/api/v1/work-queue", "Workflows & Work Queue", "BPMN workflows, webhooks, and shift tasks"),
            new TagRule("/api/v1/alert-rules", "Automation", "Alert rules, correlators, event filters, schedules, and SQL"),
            new TagRule("/api/v1/correlators", "Automation", "Alert rules, correlators, event filters, schedules, and SQL"),
            new TagRule("/api/v1/event-filters", "Automation", "Alert rules, correlators, event filters, schedules, and SQL"),
            new TagRule("/api/v1/data-sources", "Automation", "Alert rules, correlators, event filters, schedules, and SQL"),
            new TagRule("/api/v1/migrations", "Automation", "Alert rules, correlators, event filters, schedules, and SQL"),
            new TagRule("/api/v1/sql-bindings", "Automation", "Alert rules, correlators, event filters, schedules, and SQL"),
            new TagRule("/api/v1/schedules", "Automation", "Alert rules, correlators, event filters, schedules, and SQL"),
            new TagRule("/api/v1/platform-schedules", "Automation", "Alert rules, correlators, event filters, schedules, and SQL"),
            new TagRule("/api/v1/expressions", "Automation", "Alert rules, correlators, event filters, schedules, and SQL"),
            new TagRule("/api/v1/events", "Events & Alarm Shelves", "Event journal and alarm shelving"),
            new TagRule("/api/v1/alarm-shelves", "Events & Alarm Shelves", "Event journal and alarm shelving"),
            new TagRule("/api/v1/drivers", "Drivers", "Protocol driver catalog and runtime control"),
            new TagRule("/api/v1/blueprints", "Blueprints & Types", "Singleton, instance, and mixin blueprints"),
            new TagRule("/api/v1/instance-types", "Blueprints & Types", "Singleton, instance, and mixin blueprints"),
            new TagRule("/api/v1/mixin-blueprints", "Blueprints & Types", "Singleton, instance, and mixin blueprints"),
            new TagRule("/api/v1/singleton-blueprints", "Blueprints & Types", "Singleton, instance, and mixin blueprints"),
            new TagRule("/api/v1/marketplace", "Marketplace & Packages", "Solution catalog, bundles, and packages"),
            new TagRule("/api/v1/solutions", "Marketplace & Packages", "Solution catalog, bundles, and packages"),
            new TagRule("/api/v1/platform/packages", "Marketplace & Packages", "Solution catalog, bundles, and packages"),
            new TagRule("/api/v1/platform/presets", "Platform & Semantic Export", "Presets, effective config, docs, and semantic exports"),
            new TagRule("/api/v1/platform/docs", "Platform & Semantic Export", "Presets, effective config, docs, and semantic exports"),
            new TagRule("/api/v1/platform/haystack", "Platform & Semantic Export", "Presets, effective config, docs, and semantic exports"),
            new TagRule("/api/v1/platform/brick", "Platform & Semantic Export", "Presets, effective config, docs, and semantic exports"),
            new TagRule("/api/v1/platform/effective-config", "Platform & Semantic Export", "Presets, effective config, docs, and semantic exports"),
            new TagRule("/api/v1/platform/jobs", "Platform & Semantic Export", "Presets, effective config, docs, and semantic exports"),
            new TagRule("/api/v1/platform/timezone", "Platform & Semantic Export", "Presets, effective config, docs, and semantic exports"),
            new TagRule("/api/v1/platform/change-sets", "Platform & Semantic Export", "Presets, effective config, docs, and semantic exports"),
            new TagRule("/api/v1/credentials", "Platform & Semantic Export", "Presets, effective config, docs, and semantic exports"),
            new TagRule("/api/v1/ai", "AI & Operator Apps", "AI assistant, context pack, and operator applications"),
            new TagRule("/api/v1/operator-apps", "AI & Operator Apps", "AI assistant, context pack, and operator applications"),
            new TagRule("/api/v1/security", "Admin & Security", "Security administration, tenants, federation, audit, and platform ops"),
            new TagRule("/api/v1/tenants", "Admin & Security", "Security administration, tenants, federation, audit, and platform ops"),
            new TagRule("/api/v1/federation", "Admin & Security", "Security administration, tenants, federation, audit, and platform ops"),
            new TagRule("/api/v1/audit", "Admin & Security", "Security administration, tenants, federation, audit, and platform ops"),
            new TagRule("/api/v1/platform", "Admin & Security", "Security administration, tenants, federation, audit, and platform ops")
    );

    private OpenApiEndpointPolicy() {
    }

    public static boolean isAdminOrInternal(String path, PathItem.HttpMethod method) {
        if (path == null || path.isBlank()) {
            return true;
        }
        for (String prefix : ADMIN_OR_INTERNAL_PREFIXES) {
            if (matchesPrefix(path, prefix)) {
                return true;
            }
        }
        if (path.startsWith("/api/v1/ai/agent/") && path.endsWith("/audit")) {
            return true;
        }
        if (path.startsWith("/api/v1/alarm-shelves/requests/")
                && (path.endsWith("/approve") || path.endsWith("/reject"))
                && method == PathItem.HttpMethod.POST) {
            return true;
        }
        return false;
    }

    public static void filterToNonAdmin(OpenAPI openApi) {
        if (openApi == null || openApi.getPaths() == null) {
            return;
        }
        Paths filtered = new Paths();
        for (Map.Entry<String, PathItem> entry : openApi.getPaths().entrySet()) {
            String path = entry.getKey();
            PathItem item = entry.getValue();
            if (item == null) {
                continue;
            }
            for (Map.Entry<PathItem.HttpMethod, Operation> opEntry : new LinkedHashMap<>(item.readOperationsMap()).entrySet()) {
                if (isAdminOrInternal(path, opEntry.getKey())) {
                    item.operation(opEntry.getKey(), null);
                }
            }
            if (!item.readOperations().isEmpty()) {
                filtered.addPathItem(path, item);
            }
        }
        openApi.setPaths(filtered);
        pruneUnreferencedSchemas(openApi);
    }

    public static void normalizeAndSort(OpenAPI openApi) {
        if (openApi == null) {
            return;
        }
        if (openApi.getPaths() != null) {
            Map<String, Tag> usedTags = new TreeMap<>();
            Set<String> usedOperationIds = new HashSet<>();
            TreeMap<String, PathItem> sortedPaths = new TreeMap<>(openApi.getPaths());
            Paths rebuilt = new Paths();
            for (Map.Entry<String, PathItem> entry : sortedPaths.entrySet()) {
                String path = entry.getKey();
                PathItem item = entry.getValue();
                if (item == null) {
                    continue;
                }
                boolean publicPath = isPublicPath(path);
                TagRule rule = resolveTagRule(path);
                for (Map.Entry<PathItem.HttpMethod, Operation> opEntry : item.readOperationsMap().entrySet()) {
                    Operation op = opEntry.getValue();
                    if (op == null) {
                        continue;
                    }
                    if (op.getOperationId() != null && !op.getOperationId().isBlank()) {
                        op.setOperationId(uniqueOperationId(op.getOperationId(), usedOperationIds));
                    }
                    if (publicPath) {
                        op.setSecurity(List.of());
                    }
                    if (rule != null) {
                        op.setTags(List.of(rule.tag()));
                        usedTags.putIfAbsent(rule.tag(), new Tag().name(rule.tag()).description(rule.description()));
                    } else if (op.getTags() != null) {
                        for (String existing : op.getTags()) {
                            usedTags.putIfAbsent(existing, new Tag().name(existing));
                        }
                    }
                }
                rebuilt.addPathItem(path, item);
            }
            openApi.setPaths(rebuilt);
            openApi.setTags(new ArrayList<>(usedTags.values()));
        }
        Components components = openApi.getComponents();
        if (components != null && components.getSchemas() != null) {
            Map<String, Schema> sortedSchemas = new TreeMap<>(components.getSchemas());
            components.setSchemas(sortedSchemas);
        }
    }

    private static String uniqueOperationId(String rawOperationId, Set<String> usedOperationIds) {
        String base = rawOperationId.replaceFirst("_\\d+$", "");
        if (usedOperationIds.add(base)) {
            return base;
        }
        int suffix = 2;
        while (!usedOperationIds.add(base + "_" + suffix)) {
            suffix++;
        }
        return base + "_" + suffix;
    }

    static boolean isPublicPath(String path) {
        return PUBLIC_PATHS.contains(path);
    }

    static void pruneUnreferencedSchemas(OpenAPI openApi) {
        Components components = openApi.getComponents();
        if (components == null || components.getSchemas() == null || components.getSchemas().isEmpty()) {
            return;
        }
        Map<String, Schema> allSchemas = components.getSchemas();
        Set<String> reachable = new TreeSet<>();
        Deque<String> queue = new ArrayDeque<>();
        Set<Object> visitedNodes = Collections.newSetFromMap(new IdentityHashMap<>());

        if (openApi.getPaths() != null) {
            for (PathItem item : openApi.getPaths().values()) {
                collectFromPathItem(item, queue, visitedNodes);
            }
        }
        while (!queue.isEmpty()) {
            String schemaName = queue.removeFirst();
            if (!reachable.add(schemaName)) {
                continue;
            }
            Schema<?> schema = allSchemas.get(schemaName);
            if (schema != null) {
                collectFromSchema(schema, queue, visitedNodes);
            }
        }

        Map<String, Schema> retained = new TreeMap<>();
        for (Map.Entry<String, Schema> entry : allSchemas.entrySet()) {
            if (reachable.contains(entry.getKey())) {
                retained.put(entry.getKey(), entry.getValue());
            }
        }
        components.setSchemas(retained);
    }

    private static boolean matchesPrefix(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    private static TagRule resolveTagRule(String path) {
        for (TagRule rule : TAG_RULES) {
            if (matchesPrefix(path, rule.prefix())) {
                return rule;
            }
        }
        return null;
    }

    private static void collectFromPathItem(PathItem item, Deque<String> queue, Set<Object> visited) {
        if (item == null) {
            return;
        }
        if (item.getParameters() != null) {
            for (Parameter param : item.getParameters()) {
                collectFromParameter(param, queue, visited);
            }
        }
        for (Operation op : item.readOperations()) {
            if (op.getParameters() != null) {
                for (Parameter param : op.getParameters()) {
                    collectFromParameter(param, queue, visited);
                }
            }
            collectFromRequestBody(op.getRequestBody(), queue, visited);
            if (op.getResponses() != null) {
                for (ApiResponse response : op.getResponses().values()) {
                    collectFromResponse(response, queue, visited);
                }
            }
        }
    }

    private static void collectFromParameter(Parameter param, Deque<String> queue, Set<Object> visited) {
        if (param == null || !visited.add(param)) {
            return;
        }
        enqueueRef(param.get$ref(), queue);
        collectFromSchema(param.getSchema(), queue, visited);
        collectFromContent(param.getContent(), queue, visited);
    }

    private static void collectFromRequestBody(RequestBody body, Deque<String> queue, Set<Object> visited) {
        if (body == null || !visited.add(body)) {
            return;
        }
        enqueueRef(body.get$ref(), queue);
        collectFromContent(body.getContent(), queue, visited);
    }

    private static void collectFromResponse(ApiResponse response, Deque<String> queue, Set<Object> visited) {
        if (response == null || !visited.add(response)) {
            return;
        }
        enqueueRef(response.get$ref(), queue);
        collectFromContent(response.getContent(), queue, visited);
        if (response.getHeaders() != null) {
            for (Header header : response.getHeaders().values()) {
                if (header != null && visited.add(header)) {
                    enqueueRef(header.get$ref(), queue);
                    collectFromSchema(header.getSchema(), queue, visited);
                }
            }
        }
    }

    private static void collectFromContent(Content content, Deque<String> queue, Set<Object> visited) {
        if (content == null) {
            return;
        }
        for (MediaType media : content.values()) {
            if (media == null || !visited.add(media)) {
                continue;
            }
            collectFromSchema(media.getSchema(), queue, visited);
            if (media.getEncoding() != null) {
                for (Encoding encoding : media.getEncoding().values()) {
                    if (encoding != null && encoding.getHeaders() != null) {
                        for (Header header : encoding.getHeaders().values()) {
                            if (header != null && visited.add(header)) {
                                enqueueRef(header.get$ref(), queue);
                                collectFromSchema(header.getSchema(), queue, visited);
                            }
                        }
                    }
                }
            }
        }
    }

    @SuppressWarnings("rawtypes")
    private static void collectFromSchema(Schema<?> schema, Deque<String> queue, Set<Object> visited) {
        if (schema == null || !visited.add(schema)) {
            return;
        }
        enqueueRef(schema.get$ref(), queue);
        if (schema.getProperties() != null) {
            for (Schema prop : schema.getProperties().values()) {
                collectFromSchema(prop, queue, visited);
            }
        }
        collectFromSchema(schema.getItems(), queue, visited);
        if (schema.getAdditionalProperties() instanceof Schema<?> extra) {
            collectFromSchema(extra, queue, visited);
        }
        if (schema.getAllOf() != null) {
            for (Schema child : schema.getAllOf()) {
                collectFromSchema(child, queue, visited);
            }
        }
        if (schema.getAnyOf() != null) {
            for (Schema child : schema.getAnyOf()) {
                collectFromSchema(child, queue, visited);
            }
        }
        if (schema.getOneOf() != null) {
            for (Schema child : schema.getOneOf()) {
                collectFromSchema(child, queue, visited);
            }
        }
        collectFromSchema(schema.getNot(), queue, visited);
        collectFromSchema(schema.getContains(), queue, visited);
        collectFromSchema(schema.getPropertyNames(), queue, visited);
        if (schema.getDiscriminator() != null && schema.getDiscriminator().getMapping() != null) {
            for (String mappingRef : schema.getDiscriminator().getMapping().values()) {
                enqueueRef(mappingRef, queue);
            }
        }
    }

    private static void enqueueRef(String ref, Deque<String> queue) {
        if (ref == null || ref.isBlank()) {
            return;
        }
        if (ref.startsWith(SCHEMA_REF_PREFIX)) {
            queue.addLast(ref.substring(SCHEMA_REF_PREFIX.length()));
        } else if (!ref.startsWith("#/")) {
            queue.addLast(ref);
        }
    }
}
