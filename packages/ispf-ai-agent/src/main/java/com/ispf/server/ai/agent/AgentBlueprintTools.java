package com.ispf.server.ai.agent;

import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.blueprint.BlueprintApplyResult;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.plugin.blueprint.SystemIntrinsicBlueprints;
import com.ispf.server.function.FunctionInvocationScope;
import com.ispf.server.object.ObjectTreePort;
import com.ispf.server.plugin.blueprint.BlueprintApplicationService;
import com.ispf.server.plugin.blueprint.BlueprintTenantOwnership;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.tenant.TenantScopeService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Agent tools for MIXINs, INSTANCE types, and SINGLETON semantics hubs.
 */
final class AgentBlueprintTools {

    private AgentBlueprintTools() {
    }

    static List<PlatformAgentTool> all(
            BlueprintRegistry blueprintRegistry,
            BlueprintApplicationService blueprintApplicationService,
            ObjectTreePort objectTreePort,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService
    ) {
        return List.of(
                listMixinBlueprintsTool(blueprintRegistry, tenantScopeService),
                listInstanceTypesTool(blueprintRegistry, tenantScopeService),
                listSingletonBlueprintsTool(blueprintRegistry, tenantScopeService),
                getObjectBlueprintTool(blueprintRegistry, tenantScopeService),
                applyMixinBlueprintTool(
                        blueprintRegistry,
                        blueprintApplicationService,
                        objectTreePort,
                        objectAccessService,
                        tenantScopeService
                ),
                instantiateInstanceTypeTool(
                        blueprintRegistry,
                        blueprintApplicationService,
                        objectTreePort,
                        objectAccessService,
                        tenantScopeService
                ),
                ensureSingletonInstanceTool(
                        blueprintRegistry,
                        blueprintApplicationService,
                        objectAccessService,
                        tenantScopeService
                )
        );
    }

    private static PlatformAgentTool listMixinBlueprintsTool(
            BlueprintRegistry blueprintRegistry,
            TenantScopeService tenantScopeService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "list_mixin_blueprints";
            }

            @Override
            public String description() {
                return "List MIXIN model blueprints (mixins) under root.platform.mixin-blueprints. "
                        + "They add variables, events, functions to existing objects via apply_mixin_blueprint. "
                        + "Optional query filter and targetObjectType (DEVICE, CUSTOM, …).";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                return listBlueprintsByType(blueprintRegistry, BlueprintType.MIXIN, arguments, true,
                        visibleTo(tenantScopeService, context));
            }
        };
    }

    private static PlatformAgentTool listInstanceTypesTool(
            BlueprintRegistry blueprintRegistry,
            TenantScopeService tenantScopeService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "list_instance_types";
            }

            @Override
            public String description() {
                return "List INSTANCE model blueprints (object templates) under root.platform.instance-types. "
                        + "Use instantiate_instance_type or create_object with templateId. "
                        + "Optional platformType (DEVICE, CUSTOM, …), parentPath, query.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                Map<String, Object> result = listBlueprintsByType(blueprintRegistry, BlueprintType.INSTANCE, arguments, false,
                        visibleTo(tenantScopeService, context));
                result.put(
                        "hint",
                        "Create with instantiate_instance_type parentPath=... instanceName=... blueprintName=<name>"
                );
                return result;
            }
        };
    }

    private static PlatformAgentTool listSingletonBlueprintsTool(
            BlueprintRegistry blueprintRegistry,
            TenantScopeService tenantScopeService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "list_singleton_blueprints";
            }

            @Override
            public String description() {
                return "List SINGLETON blueprints under root.platform.singleton-blueprints. "
                        + "Each child is the live runtime object with application logic "
                        + "(variables/events/functions/binding rules) — use ensure_singleton_instance.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                Map<String, Object> result = listBlueprintsByType(blueprintRegistry, BlueprintType.SINGLETON, arguments, false,
                        visibleTo(tenantScopeService, context));
                result.put(
                        "hint",
                        "Use ensure_singleton_instance blueprintName=<name> — never instantiate twice (409 if exists)"
                );
                return result;
            }
        };
    }

    private static Map<String, Object> listBlueprintsByType(
            BlueprintRegistry blueprintRegistry,
            BlueprintType type,
            Map<String, Object> arguments,
            boolean excludeIntrinsic,
            Predicate<BlueprintDefinition> visible
    ) {
        String query = stringArg(arguments, "query").toLowerCase(Locale.ROOT);
        String targetFilter = stringArg(arguments, "targetObjectType").toUpperCase(Locale.ROOT);
        if (targetFilter.isBlank()) {
            targetFilter = stringArg(arguments, "platformType").toUpperCase(Locale.ROOT);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (BlueprintDefinition model : blueprintRegistry.all()) {
            if (model.type() != type || !visible.test(model)) {
                continue;
            }
            if (excludeIntrinsic && SystemIntrinsicBlueprints.isIntrinsic(model)) {
                continue;
            }
            if (!targetFilter.isBlank()) {
                if (model.targetObjectType() == null
                        || !model.targetObjectType().name().equalsIgnoreCase(targetFilter)) {
                    continue;
                }
            }
            String haystack = (model.name() + " " + model.description()).toLowerCase(Locale.ROOT);
            if (!query.isBlank() && !haystack.contains(query)) {
                continue;
            }
            rows.add(blueprintSummary(model));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "OK");
        result.put("BlueprintType", type.name());
        result.put("count", rows.size());
        result.put("blueprints", rows);
        return result;
    }

    private static PlatformAgentTool getObjectBlueprintTool(
            BlueprintRegistry blueprintRegistry,
            TenantScopeService tenantScopeService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "get_object_blueprint";
            }

            @Override
            public String description() {
                return "Schema of a model blueprint: variables, events, functions, BlueprintType, targetObjectType. "
                        + "Args: blueprintName or blueprintId (e.g. virtual-lab-v1).";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                String ref = firstBlueprintRef(arguments);
                Optional<BlueprintDefinition> model = resolveBlueprint(blueprintRegistry, arguments, visibleTo(tenantScopeService, context));
                if (model.isEmpty()) {
                    if (ref.isBlank()) {
                        return AgentToolErrors.error(
                                "TOOL_ERROR",
                                "blueprintName or blueprintId required; use list_mixin_blueprints or list_object_blueprints",
                                "",
                                ""
                        );
                    }
                    return AgentToolErrors.error(
                            "TOOL_ERROR",
                            "Blueprint not found: " + ref
                                    + " — call list_mixin_blueprints / list_instance_types / list_object_blueprints "
                                    + "and use an exact blueprintName from the result "
                                    + "(platform-user-v1 is not a create templateId)",
                            "",
                            ""
                    );
                }
                Map<String, Object> detail = blueprintDetail(model.get());
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("status", "OK");
                result.put("model", detail);
                // Flat keys so ground-truth / compactors can ground without digging into model{}
                result.put("blueprintName", detail.get("blueprintName"));
                result.put("blueprintId", detail.get("blueprintId"));
                return result;
            }
        };
    }

    private static PlatformAgentTool applyMixinBlueprintTool(
            BlueprintRegistry blueprintRegistry,
            BlueprintApplicationService blueprintApplicationService,
            ObjectTreePort objectTreePort,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "apply_mixin_blueprint";
            }

            @Override
            public String description() {
                return "Attach a MIXIN model mixin to an existing object — merges variables, events, functions, "
                        + "binding rules without changing object path. "
                        + "Args: objectPath (required), blueprintName or blueprintId (e.g. virtual-lab-v1). "
                        + "Not a create path: the object must already exist. "
                        + "After apply on DEVICE: configure_driver + driver_control start, then list_variables.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                String objectPath = stringArg(arguments, "objectPath");
                if (objectPath.isBlank()) {
                    objectPath = stringArg(arguments, "path");
                }
                if (objectPath.isBlank()) {
                    return Map.of("status", "ERROR", "error", "objectPath is required");
                }
                Optional<BlueprintDefinition> modelOpt = resolveBlueprint(blueprintRegistry, arguments, visibleTo(tenantScopeService, context));
                if (modelOpt.isEmpty()) {
                    return Map.of("status", "ERROR", "error", "blueprintName or blueprintId is required");
                }
                BlueprintDefinition model = modelOpt.get();
                if (model.type() != BlueprintType.MIXIN) {
                    return AgentToolErrors.error(
                            "TOOL_ERROR",
                            model.name() + " is " + model.type() + ", not MIXIN. "
                                    + "Use instantiate_instance_type for INSTANCE or ensure_singleton_instance for SINGLETON.",
                            "",
                            ""
                    );
                }
                if (SystemIntrinsicBlueprints.isIntrinsic(model)) {
                    return Map.of("status", "ERROR", "error", "System-intrinsic model cannot be applied via agent");
                }
                if (!model.suitabilityExpression().isBlank()) {
                    return AgentToolErrors.error(
                            "TOOL_ERROR",
                            "MIXIN '" + model.name()
                                    + "' defines suitabilityExpression and is managed automatically; "
                                    + "manual apply is only allowed when suitabilityExpression is blank.",
                            "",
                            ""
                    );
                }
                var auth = context.authentication();
                if (!tenantScopeService.isPathVisible(objectPath, auth)) {
                    return Map.of("status", "ERROR", "error", "Tenant scope denied for " + objectPath);
                }
                objectAccessService.requireWrite(objectPath, auth);
                PlatformObject target = objectTreePort.require(objectPath);
                if (model.targetObjectType() != null && target.type() != model.targetObjectType()) {
                    return AgentToolErrors.error(
                            "TOOL_ERROR",
                            "Model target " + model.targetObjectType()
                                    + " does not match object type " + target.type(),
                            "",
                            ""
                    );
                }
                try {
                    int variablesBefore = target.variables().size();
                    String targetObjectPath = objectPath;
                    BlueprintApplyResult applyResult = FunctionInvocationScope.callWithPrincipal(
                            auth,
                            targetObjectPath,
                            null,
                            () -> blueprintApplicationService.applyBlueprintWithRules(model.id(), targetObjectPath)
                    );
                    PlatformObject updated = objectTreePort.require(objectPath);
                    int variablesAfter = updated.variables().size();
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("status", "OK");
                    result.put("objectPath", objectPath);
                    result.put("blueprintName", model.name());
                    result.put("blueprintId", model.id());
                    result.put("variablesAdded", Math.max(0, variablesAfter - variablesBefore));
                    result.put("variableCount", variablesAfter);
                    result.put("attachmentId", applyResult.attachment().id());
                    if (!applyResult.warnings().isEmpty()) {
                        result.put("warnings", applyResult.warnings());
                    }
                    if (target.type() == ObjectType.DEVICE) {
                        result.put(
                                "nextSteps",
                                "configure_driver autoStart=true (or driver_control start), then list_variables"
                        );
                    }
                    return result;
                } catch (Exception ex) {
                    String message = ex.getMessage() == null ? "" : ex.getMessage();
                    Map<String, Object> err = new LinkedHashMap<>();
                    err.put("status", "ERROR");
                    err.put("error", message);
                    String lower = message.toLowerCase(Locale.ROOT);
                    if (lower.contains("pass limit") || lower.contains("truncated")) {
                        err.put(
                                "hint",
                                "Binding engine hit the pass/depth stop-loss — this device already has overlapping "
                                        + "rules (e.g. virtual-unified sum bindings). Skip apply_mixin_blueprint on "
                                        + objectPath + " and continue the course; do not retry the same mixin."
                        );
                        err.put("skipRecommended", true);
                    }
                    return err;
                }
            }
        };
    }

    private static PlatformAgentTool instantiateInstanceTypeTool(
            BlueprintRegistry blueprintRegistry,
            BlueprintApplicationService blueprintApplicationService,
            ObjectTreePort objectTreePort,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "instantiate_instance_type";
            }

            @Override
            public String description() {
                return "Create a new object from an INSTANCE model blueprint. "
                        + "Args: parentPath (required), instanceName (required), blueprintName or blueprintId, "
                        + "optional parameters (string map for ${key} substitution in bindingRules/sqlBindings/alertRules). "
                        + "Equivalent to create_object with templateId. After DEVICE: configure_driver + list_variables.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                String parentPath = stringArg(arguments, "parentPath");
                if (parentPath.isBlank()) {
                    parentPath = stringArg(arguments, "path");
                }
                String instanceName = stringArg(arguments, "instanceName");
                if (instanceName.isBlank()) {
                    instanceName = stringArg(arguments, "name");
                }
                if (parentPath.isBlank() || instanceName.isBlank()) {
                    return Map.of("status", "ERROR", "error", "parentPath and instanceName are required");
                }
                Optional<BlueprintDefinition> modelOpt = resolveBlueprint(blueprintRegistry, arguments, visibleTo(tenantScopeService, context));
                if (modelOpt.isEmpty()) {
                    return Map.of("status", "ERROR", "error", "blueprintName or blueprintId is required");
                }
                BlueprintDefinition model = modelOpt.get();
                if (model.type() != BlueprintType.INSTANCE) {
                    return AgentToolErrors.error(
                            "TOOL_ERROR",
                            model.name() + " is " + model.type()
                                    + ". Use apply_mixin_blueprint for MIXIN or ensure_singleton_instance for SINGLETON.",
                            "",
                            ""
                    );
                }
                var auth = context.authentication();
                if (!tenantScopeService.isPathVisible(parentPath, auth)) {
                    return Map.of("status", "ERROR", "error", "Tenant scope denied for " + parentPath);
                }
                objectAccessService.requireWrite(parentPath, auth);
                Map<String, String> parameters = stringMapArg(arguments, "parameters");
                try {
                    String resolvedParent = parentPath;
                    String resolvedInstance = instanceName;
                    BlueprintApplyResult result = FunctionInvocationScope.callWithPrincipal(
                            auth,
                            resolvedParent,
                            null,
                            () -> blueprintApplicationService.instantiateWithRules(
                                    model.id(),
                                    resolvedParent,
                                    resolvedInstance,
                                    parameters
                            )
                    );
                    String fullPath = objectTreePort.tree().resolveChildPath(parentPath, instanceName);
                    PlatformObject instance = objectTreePort.require(fullPath);
                    Map<String, Object> response = new LinkedHashMap<>();
                    response.put("status", "OK");
                    response.put("path", fullPath);
                    response.put("objectPath", fullPath);
                    response.put("parentPath", parentPath);
                    response.put("instanceName", instanceName);
                    response.put("blueprintName", model.name());
                    response.put("blueprintId", model.id());
                    response.put("objectType", instance.type().name());
                    response.put("templateId", model.name());
                    response.put("variableCount", instance.variables().size());
                    response.put("attachmentId", result.attachment().id());
                    if (!result.warnings().isEmpty()) {
                        response.put("warnings", result.warnings());
                    }
                    if (instance.type() == ObjectType.DEVICE) {
                        response.put("nextSteps", "configure_driver + driver_control start, then list_variables");
                    }
                    return response;
                } catch (Exception ex) {
                    return Map.of("status", "ERROR", "error", ex.getMessage());
                }
            }
        };
    }

    private static PlatformAgentTool ensureSingletonInstanceTool(
            BlueprintRegistry blueprintRegistry,
            BlueprintApplicationService blueprintApplicationService,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "ensure_singleton_instance";
            }

            @Override
            public String description() {
                return "Ensure the SINGLETON live node exists (default: root.platform.singleton-blueprints.{name}). "
                        + "That node holds application logic. Args: blueprintName or blueprintId. Idempotent.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                Optional<BlueprintDefinition> modelOpt = resolveBlueprint(blueprintRegistry, arguments, visibleTo(tenantScopeService, context));
                if (modelOpt.isEmpty()) {
                    return Map.of("status", "ERROR", "error", "blueprintName or blueprintId is required");
                }
                BlueprintDefinition model = modelOpt.get();
                if (model.type() != BlueprintType.SINGLETON) {
                    return AgentToolErrors.error(
                            "TOOL_ERROR",
                            model.name() + " is " + model.type()
                                    + ". ensure_singleton_instance requires SINGLETON model.",
                            "",
                            ""
                    );
                }
                String instancePath = BlueprintEngine.singletonInstancePath(model);
                var auth = context.authentication();
                int lastDot = instancePath.lastIndexOf('.');
                String parentPath = lastDot > 0 ? instancePath.substring(0, lastDot) : instancePath;
                if (!tenantScopeService.isPathVisible(parentPath, auth)) {
                    return Map.of("status", "ERROR", "error", "Tenant scope denied for " + parentPath);
                }
                objectAccessService.requireWrite(parentPath, auth);
                try {
                    PlatformObject instance = FunctionInvocationScope.callWithPrincipal(
                            auth,
                            parentPath,
                            null,
                            () -> blueprintApplicationService.ensureSingletonInstanceWithRules(model.id())
                    );
                    Map<String, Object> response = new LinkedHashMap<>();
                    response.put("status", "OK");
                    response.put("path", instance.path());
                    response.put("objectPath", instance.path());
                    response.put("blueprintName", model.name());
                    response.put("blueprintId", model.id());
                    response.put("objectType", instance.type().name());
                    response.put("variableCount", instance.variables().size());
                    response.put("nextSteps", "create_binding_rule / read(path/var) on hub variables, then list_variables");
                    return response;
                } catch (Exception ex) {
                    return Map.of("status", "ERROR", "error", ex.getMessage());
                }
            }
        };
    }

    /** Same visibility as the REST blueprint API: a tenant sees its own and unowned platform blueprints. */
    static Predicate<BlueprintDefinition> visibleTo(TenantScopeService tenantScopeService, AgentContext context) {
        String tenantId = tenantScopeService == null || context == null
                ? null
                : tenantScopeService.resolveTenantId(context.authentication()).orElse(null);
        return model -> BlueprintTenantOwnership.isVisibleTo(model, tenantId);
    }

    private static Optional<BlueprintDefinition> resolveBlueprint(
            BlueprintRegistry blueprintRegistry,
            Map<String, Object> arguments,
            Predicate<BlueprintDefinition> visible
    ) {
        String modelId = stringArg(arguments, "blueprintId");
        if (modelId.isBlank()) {
            modelId = stringArg(arguments, "id");
        }
        if (!modelId.isBlank()) {
            return findVisible(blueprintRegistry, modelId, true, visible);
        }
        String modelName = stringArg(arguments, "blueprintName");
        if (modelName.isBlank()) {
            modelName = stringArg(arguments, "name");
        }
        if (!modelName.isBlank()) {
            return findVisible(blueprintRegistry, modelName, false, visible);
        }
        String model = stringArg(arguments, "model");
        if (!model.isBlank()) {
            return findVisible(blueprintRegistry, model, false, visible);
        }
        String templateId = stringArg(arguments, "templateId");
        if (!templateId.isBlank()) {
            return findVisible(blueprintRegistry, templateId, false, visible);
        }
        return Optional.empty();
    }

    private static Optional<BlueprintDefinition> findVisible(
            BlueprintRegistry blueprintRegistry,
            String ref,
            boolean idFirst,
            Predicate<BlueprintDefinition> visible
    ) {
        if (idFirst) {
            return blueprintRegistry.findById(ref).filter(visible)
                    .or(() -> blueprintRegistry.findByName(ref).filter(visible));
        }
        return blueprintRegistry.findByName(ref).filter(visible)
                .or(() -> blueprintRegistry.findById(ref).filter(visible));
    }

    private static String firstBlueprintRef(Map<String, Object> arguments) {
        for (String key : List.of("blueprintName", "blueprintId", "name", "id", "model", "templateId")) {
            String value = stringArg(arguments, key);
            if (!value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private static Map<String, Object> blueprintSummary(BlueprintDefinition model) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("blueprintName", model.name());
        row.put("blueprintId", model.id());
        row.put("blueprintType", model.type().name());
        row.put("description", model.description());
        row.put("targetObjectType", model.targetObjectType() != null ? model.targetObjectType().name() : null);
        row.put("variableCount", model.variables().size());
        row.put("eventCount", model.events().size());
        row.put("functionCount", model.functions().size());
        if (model.type() == BlueprintType.SINGLETON) {
            row.put("singletonInstancePath", BlueprintEngine.singletonInstancePath(model));
        }
        String cel = model.suitabilityExpression();
        if (cel != null && !cel.isBlank()) {
            row.put("suitabilityExpression", cel.length() > 120 ? cel.substring(0, 119) + "…" : cel);
        }
        return row;
    }

    private static Map<String, Object> blueprintDetail(BlueprintDefinition model) {
        Map<String, Object> detail = blueprintSummary(model);
        detail.put("variables", model.variables().stream().map(v -> v.name()).toList());
        detail.put("events", model.events().stream().map(e -> e.name()).toList());
        detail.put("functions", model.functions().stream().map(f -> f.name()).toList());
        return detail;
    }

    private static String stringArg(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static Map<String, String> stringMapArg(Map<String, Object> args, String key) {
        Object raw = args.get(key);
        if (!(raw instanceof Map<?, ?> map) || map.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        map.forEach((k, v) -> {
            if (k != null && v != null) {
                out.put(String.valueOf(k), String.valueOf(v));
            }
        });
        return out;
    }
}
