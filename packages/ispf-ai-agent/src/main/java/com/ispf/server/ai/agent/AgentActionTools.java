package com.ispf.server.ai.agent;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.object.ObjectEvent;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.server.api.dto.DataRecordPayloadRequest;
import com.ispf.server.application.bff.BffWireMapper;
import com.ispf.server.application.function.ApplicationFunctionStore;
import com.ispf.server.event.EventService;
import com.ispf.server.function.FunctionInvokeAccessService;
import com.ispf.server.function.FunctionService;
import com.ispf.server.object.ObjectTreePort;
import com.ispf.server.platform.HaystackExportService;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.tenant.TenantScopeService;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * FW-46: platform action tools (invoke, search, events, models).
 */
final class AgentActionTools {

    private static final int SEARCH_DEFAULT_LIMIT = 50;
    private static final int SEARCH_MAX_LIMIT = 100;

    private AgentActionTools() {
    }

    static List<PlatformAgentTool> all(
            FunctionService functionService,
            ApplicationFunctionStore functionStore,
            ObjectTreePort objectTreePort,
            ObjectAccessService objectAccessService,
            FunctionInvokeAccessService invokeAccessService,
            TenantScopeService tenantScopeService,
            EventService eventService,
            BlueprintRegistry blueprintRegistry,
            HaystackExportService haystackExportService,
            ObjectMapper objectMapper
    ) {
        return List.of(
                invokeBffTool(functionService, functionStore, invokeAccessService, objectMapper),
                invokeTreeFunctionTool(functionService, invokeAccessService, objectMapper),
                searchObjectsTool(objectTreePort, objectAccessService, tenantScopeService),
                searchHaystackTagsTool(haystackExportService, objectAccessService, tenantScopeService),
                listObjectBlueprintsTool(blueprintRegistry, tenantScopeService),
                fireEventTool(eventService, objectAccessService),
                listEventsTool(eventService, objectAccessService)
        );
    }

    private static PlatformAgentTool invokeBffTool(
            FunctionService functionService,
            ApplicationFunctionStore functionStore,
            FunctionInvokeAccessService invokeAccessService,
            ObjectMapper objectMapper
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "invoke_bff";
            }

            @Override
            public String description() {
                return "Invoke application BFF function (e.g. mes_listOrders). "
                        + "Args: objectPath, functionName, optional inputRows (list of maps), optional wireProfile.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) throws Exception {
                String objectPath = stringArg(arguments, "objectPath");
                if (objectPath.isBlank()) {
                    objectPath = stringArg(arguments, "path");
                }
                String functionName = stringArg(arguments, "functionName");
                if (objectPath.isBlank() || functionName.isBlank()) {
                    return AgentToolErrors.error("TOOL_ERROR", "objectPath and functionName are required", "", "");
                }
                invokeAccessService.requireDirectInvoke(objectPath, functionName, context.authentication());
                String invokeObjectPath = objectPath;
                String invokeFunctionName = functionName;
                DataRecord output = VariableAclRequestContext.callAsMember(
                        context.authentication(),
                        () -> functionService.invoke(
                                invokeObjectPath,
                                invokeFunctionName,
                                parseInputPayload(arguments)
                        )
                );
                DataSchema outputSchema = resolveOutputSchema(functionStore, objectMapper, objectPath, functionName);
                String wireProfile = optionalString(arguments, "wireProfile");
                Map<String, Object> wire = BffWireMapper.toWire(output, wireProfile, outputSchema);
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("status", "OK");
                result.put("objectPath", objectPath);
                result.put("functionName", functionName);
                result.put("wire", wire);
                return result;
            }
        };
    }

    private static PlatformAgentTool invokeTreeFunctionTool(
            FunctionService functionService,
            FunctionInvokeAccessService invokeAccessService,
            ObjectMapper objectMapper
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "invoke_tree_function";
            }

            @Override
            public String description() {
                return "Invoke a function registered on an object in the tree. "
                        + "Args: objectPath, functionName, optional ref (e.g. @/fn/name), optional inputRows.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                String ref = stringArg(arguments, "ref");
                String objectPath = stringArg(arguments, "objectPath");
                if (objectPath.isBlank()) {
                    objectPath = stringArg(arguments, "path");
                }
                String functionName = stringArg(arguments, "functionName");
                if (!ref.isBlank()) {
                    com.ispf.core.ref.PlatformRef fnRef = com.ispf.core.ref.PlatformRefParser.parse(ref);
                    if (!fnRef.isFunction()) {
                        return AgentToolErrors.error("TOOL_ERROR", "ref must be a function ref", "", "");
                    }
                    objectPath = fnRef.object();
                    functionName = fnRef.name();
                }
                if (objectPath.isBlank() || functionName.isBlank()) {
                    return AgentToolErrors.error("TOOL_ERROR", "objectPath and functionName are required", "", "");
                }
                invokeAccessService.requireDirectInvoke(objectPath, functionName, context.authentication());
                String invokeObjectPath = objectPath;
                String invokeFunctionName = functionName;
                DataRecord output = VariableAclRequestContext.callAsMember(
                        context.authentication(),
                        () -> functionService.invoke(
                                invokeObjectPath,
                                invokeFunctionName,
                                parseInputPayload(arguments)
                        )
                );
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("status", "OK");
                result.put("objectPath", objectPath);
                result.put("functionName", functionName);
                result.put("rows", output.rows());
                if (output.schema() != null) {
                    result.put("schemaName", output.schema().name());
                }
                return result;
            }
        };
    }

    private static PlatformAgentTool searchObjectsTool(
            ObjectTreePort objectTreePort,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "search_objects";
            }

            @Override
            public String description() {
                return "Search object tree by path/displayName substring and optional type. "
                        + "Args: query (required), optional type (DEVICE|DASHBOARD|...), optional parentPrefix, limit (default 50).";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                String query = stringArg(arguments, "query").toLowerCase(Locale.ROOT);
                if (query.isBlank()) {
                    return AgentToolErrors.error("TOOL_ERROR", "query is required", "", "");
                }
                String typeFilter = stringArg(arguments, "type").toUpperCase(Locale.ROOT);
                String parentPrefix = stringArg(arguments, "parentPrefix");
                int limit = intArg(arguments, "limit", SEARCH_DEFAULT_LIMIT);
                limit = Math.max(1, Math.min(limit, SEARCH_MAX_LIMIT));

                var auth = context.authentication();
                List<Map<String, Object>> matches = new ArrayList<>();
                for (PlatformObject node : objectTreePort.tree().all()) {
                    if (matches.size() >= limit) {
                        break;
                    }
                    if (!parentPrefix.isBlank() && !node.path().startsWith(parentPrefix)) {
                        continue;
                    }
                    if (!typeFilter.isBlank() && !node.type().name().equalsIgnoreCase(typeFilter)) {
                        continue;
                    }
                    if (!tenantScopeService.isPathVisible(node.path(), auth)) {
                        continue;
                    }
                    if (!objectAccessService.canRead(node.path(), auth)) {
                        continue;
                    }
                    String haystack = (node.path() + " " + node.displayName()).toLowerCase(Locale.ROOT);
                    if (!haystack.contains(query)) {
                        continue;
                    }
                    matches.add(Map.of(
                            "path", node.path(),
                            "type", node.type().name(),
                            "displayName", node.displayName(),
                            "templateId", node.templateId() != null ? node.templateId() : ""
                    ));
                }
                return Map.of("status", "OK", "query", query, "count", matches.size(), "objects", matches);
            }
        };
    }

    private static PlatformAgentTool searchHaystackTagsTool(
            HaystackExportService haystackExportService,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "search_by_haystack_tags";
            }

            @Override
            public String description() {
                return "Search devices/points by Haystack marker tags (AND semantics). "
                        + "Args: tags (required, array or comma-separated, e.g. equip,point,temp), "
                        + "optional rootPath, entityKind (equip|point|all, default point), limit.";
            }

            @Override
            @SuppressWarnings("unchecked")
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                List<String> tags = parseTagsArg(arguments.get("tags"));
                if (tags.isEmpty()) {
                    return AgentToolErrors.error("TOOL_ERROR", "tags is required", "", "");
                }
                String rootPath = stringArg(arguments, "rootPath");
                String entityKind = stringArg(arguments, "entityKind");
                if (entityKind.isBlank()) {
                    entityKind = "point";
                }
                int limit = intArg(arguments, "limit", SEARCH_DEFAULT_LIMIT);
                var auth = context.authentication();
                Map<String, Object> raw =
                        haystackExportService.searchByTags(auth, rootPath, tags, entityKind, limit);
                List<Map<String, Object>> rawMatches = (List<Map<String, Object>>) raw.getOrDefault("matches", List.of());
                List<Map<String, Object>> visible = new ArrayList<>();
                for (Map<String, Object> match : rawMatches) {
                    if (visible.size() >= SEARCH_MAX_LIMIT) {
                        break;
                    }
                    String objectPath = String.valueOf(match.getOrDefault("objectPath", ""));
                    if (objectPath.isBlank()) {
                        continue;
                    }
                    if (!tenantScopeService.isPathVisible(objectPath, auth)) {
                        continue;
                    }
                    if (!objectAccessService.canRead(objectPath, auth)) {
                        continue;
                    }
                    visible.add(match);
                }
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("status", "OK");
                result.put("tags", raw.get("tags"));
                result.put("entityKind", raw.get("entityKind"));
                result.put("rootPath", raw.get("rootPath"));
                result.put("count", visible.size());
                result.put("matches", visible);
                return result;
            }
        };
    }

    private static List<String> parseTagsArg(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (raw instanceof List<?> list) {
            List<String> tags = new ArrayList<>();
            for (Object item : list) {
                if (item != null) {
                    tags.add(item.toString());
                }
            }
            return HaystackExportService.normalizeTagQuery(tags);
        }
        return HaystackExportService.normalizeTagQuery(List.of(raw.toString()));
    }

    private static PlatformAgentTool listObjectBlueprintsTool(
            BlueprintRegistry blueprintRegistry,
            TenantScopeService tenantScopeService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "list_object_blueprints";
            }

            @Override
            public String description() {
                return "List platform object model templates (templateId for create_object). "
                        + "Includes MIXINs (apply_mixin_blueprint), INSTANCE, SINGLETON. "
                        + "Optional query filter; rows include BlueprintType.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                String query = stringArg(arguments, "query").toLowerCase(Locale.ROOT);
                List<Map<String, Object>> rows = new ArrayList<>();
                var visible = AgentBlueprintTools.visibleTo(tenantScopeService, context);
                for (BlueprintDefinition model : blueprintRegistry.all()) {
                    if (!visible.test(model)) {
                        continue;
                    }
                    String targetType = model.targetObjectType() != null
                            ? model.targetObjectType().name()
                            : "";
                    String haystack = (model.name() + " " + model.description() + " " + targetType)
                            .toLowerCase(Locale.ROOT);
                    if (!query.isBlank() && !haystack.contains(query)) {
                        continue;
                    }
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("templateId", model.name());
                    row.put("blueprintId", model.id());
                    row.put("BlueprintType", model.type().name());
                    row.put("description", model.description());
                    row.put("targetObjectType", targetType.isBlank() ? null : targetType);
                    row.put("variableCount", model.variables().size());
                    row.put("functionCount", model.functions().size());
                    rows.add(row);
                }
                return Map.of("status", "OK", "count", rows.size(), "blueprints", rows);
            }
        };
    }

    private static PlatformAgentTool fireEventTool(
            EventService eventService,
            ObjectAccessService objectAccessService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "fire_event";
            }

            @Override
            public String description() {
                return "Fire an object event (e.g. thresholdExceeded). "
                        + "Args: objectPath, eventName, optional ref (e.g. @/evt/name), optional inputRows.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                String ref = stringArg(arguments, "ref");
                String objectPath = stringArg(arguments, "objectPath");
                if (objectPath.isBlank()) {
                    objectPath = stringArg(arguments, "path");
                }
                String eventName = stringArg(arguments, "eventName");
                if (!ref.isBlank()) {
                    com.ispf.core.ref.PlatformRef evtRef = com.ispf.core.ref.PlatformRefParser.parse(ref);
                    if (!evtRef.isEvent()) {
                        return AgentToolErrors.error("TOOL_ERROR", "ref must be an event ref", "", "");
                    }
                    objectPath = evtRef.object();
                    eventName = evtRef.name();
                }
                if (objectPath.isBlank() || eventName.isBlank()) {
                    return AgentToolErrors.error("TOOL_ERROR", "objectPath and eventName are required", "", "");
                }
                objectAccessService.requireInvoke(objectPath, context.authentication());
                ObjectEvent event = eventService.fire(
                        objectPath,
                        eventName,
                        parseInputPayload(arguments),
                        optionalString(arguments, "appId")
                );
                return Map.of(
                        "status", "OK",
                        "eventId", event.id(),
                        "objectPath", event.objectPath(),
                        "eventName", event.eventName(),
                        "level", event.level().name(),
                        "timestamp", event.timestamp().toString()
                );
            }
        };
    }

    private static PlatformAgentTool listEventsTool(
            EventService eventService,
            ObjectAccessService objectAccessService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "list_events";
            }

            @Override
            public String description() {
                return "List recent event journal entries. Args: optional objectPath, limit (default 20, max 100).";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                String objectPath = optionalString(arguments, "objectPath");
                if (objectPath == null) {
                    objectPath = optionalString(arguments, "path");
                }
                int limit = intArg(arguments, "limit", 20);
                if (objectPath != null && !objectPath.isBlank()) {
                    objectAccessService.requireRead(objectPath, context.authentication());
                }
                List<ObjectEvent> events = eventService.list(objectPath, limit);
                List<Map<String, Object>> rows = events.stream()
                        .map(event -> {
                            Map<String, Object> row = new LinkedHashMap<>();
                            row.put("id", event.id());
                            row.put("objectPath", event.objectPath());
                            row.put("eventName", event.eventName());
                            row.put("level", event.level().name());
                            row.put("timestamp", event.timestamp().toString());
                            return row;
                        })
                        .toList();
                return Map.of("status", "OK", "count", rows.size(), "events", rows);
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static DataRecordPayloadRequest parseInputPayload(Map<String, Object> arguments) {
        Object input = arguments.get("input");
        if (input instanceof Map<?, ?> inputMap) {
            Object rows = inputMap.get("rows");
            if (rows instanceof List<?> list) {
                return new DataRecordPayloadRequest(null, castRowList(list));
            }
            Map<String, Object> row = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : inputMap.entrySet()) {
                row.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return new DataRecordPayloadRequest(null, List.of(row));
        }
        Object rows = arguments.get("inputRows");
        if (rows instanceof List<?> list) {
            return new DataRecordPayloadRequest(null, castRowList(list));
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> castRowList(List<?> list) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    row.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                rows.add(row);
            }
        }
        return rows.isEmpty() ? List.of(Map.of()) : rows;
    }

    private static DataSchema resolveOutputSchema(
            ApplicationFunctionStore functionStore,
            ObjectMapper objectMapper,
            String objectPath,
            String functionName
    ) {
        return functionStore.findLatest(objectPath, functionName)
                .map(deployed -> {
                    try {
                        return objectMapper.readValue(deployed.outputSchemaJson(), DataSchema.class);
                    } catch (Exception ex) {
                        return null;
                    }
                })
                .orElse(null);
    }

    private static String stringArg(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static String optionalString(Map<String, Object> args, String key) {
        String value = stringArg(args, key);
        return value.isBlank() ? null : value;
    }

    private static int intArg(Map<String, Object> args, String key, int defaultValue) {
        Object value = args.get(key);
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return defaultValue;
        }
    }
}
