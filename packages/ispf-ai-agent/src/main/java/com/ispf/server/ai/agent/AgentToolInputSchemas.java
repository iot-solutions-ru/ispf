package com.ispf.server.ai.agent;

import com.ispf.core.object.ObjectType;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import static com.ispf.server.ai.agent.AgentToolSchemas.*;

/**
 * Canonical {@code inputSchema} catalog for platform agent tools (ADR-0051).
 * <p>
 * Every registered tool name has an entry. Prefer declared properties and enums;
 * {@code additionalProperties=true} is soft allowance for optional extras, not an MCP stub.
 */
public final class AgentToolInputSchemas {

    private static final Map<String, Map<String, Object>> BY_NAME = buildCatalog();

    private AgentToolInputSchemas() {
    }

    public static Map<String, Object> forTool(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return openObject("Unknown tool arguments");
        }
        Map<String, Object> schema = BY_NAME.get(toolName.trim().toLowerCase(Locale.ROOT));
        if (schema != null) {
            return schema;
        }
        return openObject("Arguments for " + toolName + " (see tool description)");
    }

    public static boolean hasCatalogEntry(String toolName) {
        return toolName != null && BY_NAME.containsKey(toolName.trim().toLowerCase(Locale.ROOT));
    }

    public static int catalogSize() {
        return BY_NAME.size();
    }

    private static Map<String, Map<String, Object>> buildCatalog() {
        Map<String, Map<String, Object>> catalog = new LinkedHashMap<>();
        List<String> objectTypes = Arrays.stream(ObjectType.values())
                .map(Enum::name)
                .collect(Collectors.toList());
        List<String> widgetTypes = AgentWidgetCatalog.allTypes();

        catalog.put("add_dashboard_widget", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "widget", widgetObject(widgetTypes)
                ),
                req("path", "widget"),
                true
        ));
        catalog.put("add_mimic_elements", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "elements", arrayProp("Elements to append")
                ),
                req("path", "elements"),
                true
        ));
        catalog.put("application_data_migrate", objectSchema(
                props(
                        "appId", stringProp("Application id")
                ),
                req("appId"),
                true
        ));
        catalog.put("application_data_seed", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "seedJson", stringProp("JSON string payload")
                ),
                req("appId"),
                true
        ));
        catalog.put("application_data_status", objectSchema(
                props(
                        "appId", stringProp("Application id")
                ),
                req("appId"),
                true
        ));
        catalog.put("apply_mixin_blueprint", objectSchema(
                props(
                        "objectPath", stringProp("Object tree path (alias: path)"),
                        "path", stringProp("Alias for objectPath"),
                        "blueprintId", stringProp("Blueprint id (alias: blueprintName)"),
                        "blueprintName", stringProp("Alias for blueprintId — list_mixin_blueprints name")
                ),
                req("objectPath", "blueprintId"),
                true
        ));
        catalog.put("cancel_workflow_instance", objectSchema(
                props(
                        "instanceId", stringProp("Workflow instance id")
                ),
                req("instanceId"),
                true
        ));
        catalog.put("compare_periods", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "name", stringProp("Node or resource name"),
                        "periodA", stringProp("Period A"),
                        "periodB", stringProp("Period B")
                ),
                req("path", "name"),
                true
        ));
        catalog.put("configure_alert", objectSchema(
                props(
                        "path", stringProp("ALERT path (root.platform.alert-rules.<id>)"),
                        "name", stringProp("Creates under alert-rules when path omitted"),
                        "alertId", stringProp("Short id; path = root.platform.alert-rules.<alertId> when path omitted"),
                        "targetObjectPath", stringProp("Device/hub path the condition watches"),
                        "watchVariable", stringProp("Variable name on targetObjectPath"),
                        "conditionExpr", stringProp(
                                "CEL that discriminates (self.<watch>[\"value\"] > 0 or == true; never true/1==1)"),
                        "eventName", stringProp("Event fired on the ALERT node"),
                        "configJson", stringProp("JSON string payload")
                ),
                List.of(),
                true
        ));
        catalog.put("configure_correlator", objectSchema(
                props(
                        "path", stringProp("CORRELATOR path (root.platform.correlators.<id>)"),
                        "name", stringProp("Creates under correlators when path omitted"),
                        "correlatorId", stringProp("Short id; path = root.platform.correlators.<id> when path omitted"),
                        "targetObjectPath", stringProp("Object that emits the watched events"),
                        "patternType", stringProp("COUNT|SEQUENCE|EVENT_CHAIN|..."),
                        "eventName", stringProp("Primary event name"),
                        "configJson", stringProp("JSON string payload")
                ),
                List.of(),
                true
        ));
        catalog.put("configure_driver", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "driverId", stringProp("Driver id"),
                        "driverConfigJson", stringProp("JSON string payload"),
                        "pollIntervalMs", integerProp("Poll interval"),
                        "autoStart", booleanProp("Auto-start")
                ),
                req("path"),
                true
        ));
        catalog.put("configure_operator_ui", objectSchema(
                props(
                        "appId", stringProp("Operator app id (not a tree path); creates record if new"),
                        "title", stringProp("HMI title shown in operator launcher"),
                        "defaultDashboard", stringProp("Dashboard object path opened on login"),
                        "dashboards", arrayProp("Menu entries: [{path, title}, ...]")
                ),
                req("title", "defaultDashboard", "dashboards"),
                true
        ));
        catalog.put("configure_platform_context_rule", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "ruleJson", stringProp("JSON string payload")
                ),
                req("path"),
                true
        ));
        catalog.put("configure_platform_schedule", objectSchema(
                props(
                        "scheduleId", stringProp("Schedule id"),
                        "intervalMs", integerProp("Interval ms"),
                        "objectPath", stringProp("Object tree path"),
                        "functionName", stringProp("Function name"),
                        "path", stringProp("Object tree path"),
                        "displayName", stringProp("Display name"),
                        "enabled", booleanProp("Enabled"),
                        "actionType", stringProp("invoke_function or write_point; stored with actionJson in one call"),
                        "actionJson", stringProp("Action JSON object; stored with actionType in one call")
                ),
                List.of(),
                true
        ));
        catalog.put("configure_report", objectSchema(
                props(
                        "path", stringProp("REPORT object path (root.platform.reports.<id>)"),
                        "reportId", stringProp("Short id; path = root.platform.reports.<reportId> when path omitted"),
                        "reportType", stringProp("sql|tree-variables"),
                        "title", stringProp("Report title"),
                        "devicePathPattern", stringProp("tree-variables: device path glob"),
                        "variableName", stringProp("tree-variables: variable id"),
                        "configJson", stringProp("JSON string payload")
                ),
                List.of(),
                true
        ));
        catalog.put("configure_variable_history", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "name", stringProp("Node or resource name"),
                        "historyEnabled", booleanProp("Enable historian")
                ),
                req("path", "name"),
                true
        ));
        catalog.put("create_binding_rule", objectSchema(
                props(
                        "path", stringProp("Object that owns the rule (hub/device path)"),
                        "id", stringProp("Stable rule id, e.g. cluster-status"),
                        "expression", stringProp("CEL or historian expression"),
                        "targetVariable", stringProp("Local variable name to write (targetKind=variable)"),
                        "targetRef", stringProp("Slash ref for cross-object target"),
                        "targetKind", stringProp("variable|action|context|event (default variable)"),
                        "ruleKind", stringProp("reactive|historian (default reactive)"),
                        "windowBucket", stringProp("Historian bucket, e.g. 1m"),
                        "condition", stringProp("Optional CEL gate"),
                        "eventName", stringProp("Required when targetKind=event")
                ),
                req("path", "id", "expression"),
                true
        ));
        catalog.put("create_object", objectSchema(
                props(
                        "parentPath", stringProp("Parent folder path"),
                        "name", stringProp("Node or resource name"),
                        "type", enumProp("ObjectType", objectTypes),
                        "displayName", stringProp("Display name"),
                        "description", stringProp("Optional description"),
                        "templateId", stringProp("Relative blueprint / template id"),
                        "driverId", stringProp("Driver id for DEVICE"),
                        "driverPollIntervalMs", integerProp("Driver poll interval"),
                        "autoStartDriver", booleanProp("Auto-start driver after create"),
                        "password", stringProp("USER only: login password (default ChangeMe!123)"),
                        "roles", stringProp("USER only: roles list or comma string (default operator; ids: admin|developer|operator; lowercase)")
                ),
                req("parentPath", "name", "type", "displayName"),
                true
        ));
        catalog.put("list_object_acl", objectSchema(
                props(
                        "path", stringProp("Object tree path")
                ),
                req("path"),
                true
        ));
        catalog.put("set_object_acl", objectSchema(
                props(
                        "path", stringProp("Object path to protect (e.g. DEVICE owned by user2)"),
                        "entries", arrayProp("ACL rows [{principalType, principalId, permission}]")
                ),
                req("path", "entries"),
                true
        ));
        catalog.put("create_variable", objectSchema(
                props(
                        "path", stringProp("Object tree path (prefer SINGLETON/INSTANCE hub, not DEVICE)"),
                        "name", stringProp("Variable name"),
                        "valueType", enumProp("Value type", List.of("DOUBLE", "BOOLEAN", "STRING", "INTEGER")),
                        "initialValue", stringProp("Optional scalar. JSON text stays the string value"),
                        "value", stringProp("Alias of initialValue"),
                        "writable", booleanProp("Writable (default false)"),
                        "historyEnabled", booleanProp("Enable historian (default false)")
                ),
                req("path", "name", "valueType"),
                true
        ));
        catalog.put("create_virtual_device", objectSchema(
                props(
                        "parentPath", stringProp("Parent folder path"),
                        "name", stringProp("Node or resource name"),
                        "displayName", stringProp("Display name"),
                        "profileId", stringProp("Virtual profile id"),
                        "templateId", stringProp("Relative blueprint id")
                ),
                req("parentPath", "name"),
                true
        ));
        catalog.put("delete_object", objectSchema(
                props(
                        "path", stringProp("Object tree path")
                ),
                req("path"),
                true
        ));
        catalog.put("deploy_app_binding", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "bindingJson", stringProp("JSON string payload")
                ),
                req("appId"),
                true
        ));
        catalog.put("deploy_app_function", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "objectPath", stringProp(
                                "Host path — SINGLETON hub (prefer root.platform.singleton-blueprints.*) "
                                        + "or INSTANCE twin; never DEVICE (ADR-0060)"
                        ),
                        "hostKind", enumProp(
                                "Logic host kind. DEVICE is not a valid value and is not the default.",
                                LogicHostGuard.HOST_KINDS
                        ),
                        "functionName", stringProp("Function name"),
                        "sourceType", stringProp("Must be script for application BFF"),
                        "sourceBody", stringProp("JSON steps string")
                ),
                req("appId", "objectPath", "hostKind", "functionName", "sourceBody"),
                true
        ));
        catalog.put("deploy_step_dry_run", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "manifestJson", stringProp("JSON string payload")
                ),
                List.of(),
                true
        ));
        catalog.put("deploy_step_import", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "manifestJson", stringProp("JSON string payload")
                ),
                List.of(),
                true
        ));
        catalog.put("deploy_step_operator_ui", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "uiJson", stringProp("JSON string payload")
                ),
                req("appId"),
                true
        ));
        catalog.put("deploy_step_validate", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "manifestJson", stringProp("JSON string payload")
                ),
                List.of(),
                true
        ));
        catalog.put("deploy_step_verify", objectSchema(
                props(
                        "appId", stringProp("Application id")
                ),
                req("appId"),
                true
        ));
        catalog.put("deploy_step_finish", objectSchema(
                props(
                        "appId", stringProp("Application id")
                ),
                List.of(),
                true
        ));
        catalog.put("deploy_step_discover", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "query", stringProp("Discovery query")
                ),
                List.of(),
                true
        ));
        catalog.put("deploy_step_blueprint", objectSchema(
                props(
                        "appId", stringProp("Application id")
                ),
                List.of(),
                true
        ));
        catalog.put("deploy_step_automation", objectSchema(
                props(
                        "appId", stringProp("Application id")
                ),
                List.of(),
                true
        ));
        catalog.put("deploy_tree_function", objectSchema(
                props(
                        "path", stringProp(
                                "Host object path — SINGLETON hub or INSTANCE twin; "
                                        + "do not host solution logic on DEVICE"
                        ),
                        "hostKind", enumProp(
                                "Logic host kind. DEVICE is not a valid value and is not the default.",
                                LogicHostGuard.HOST_KINDS
                        ),
                        "functionName", stringProp("Function name"),
                        "sourceType", stringProp("script or java"),
                        "sourceBody", stringProp("JSON steps string or Java source"),
                        "inputSchema", objectProp(
                                "Input schema object. Field nullable and nestedSchema are kept. A JSON string is rejected."
                        ),
                        "outputSchema", objectProp(
                                "Output schema object. Field nullable and nestedSchema are kept. A JSON string is rejected."
                        )
                ),
                req("path", "hostKind", "functionName", "sourceType", "sourceBody"),
                true
        ));
        catalog.put("describe_variables", objectSchema(
                props(
                        "path", stringProp("Object tree path")
                ),
                req("path"),
                true
        ));
        catalog.put("describe_agent_tool", objectSchema(
                props(
                        "name", stringProp("Exact snake_case tool name")
                ),
                req("name"),
                true
        ));
        catalog.put("detect_anomalies", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "name", stringProp("Node or resource name")
                ),
                req("path", "name"),
                true
        ));
        catalog.put("driver_control", objectSchema(
                props(
                        "devicePath", stringProp("Device object path"),
                        "path", stringProp("Alias for devicePath"),
                        "action", enumProp("Driver action", List.of("status", "start", "stop", "poll"))
                ),
                req("action"),
                true
        ));
        catalog.put("dry_run_deploy", objectSchema(
                props(
                        "manifestJson", stringProp("JSON string payload"),
                        "appId", stringProp("Application id")
                ),
                List.of(),
                true
        ));
        catalog.put("ensure_singleton_instance", objectSchema(
                props(
                        "blueprintId", stringProp("Singleton blueprint id (alias: blueprintName)"),
                        "blueprintName", stringProp("Alias for blueprintId — list_singleton_blueprints name")
                ),
                req("blueprintId"),
                true
        ));
        catalog.put("enable_agent_tool_pack", objectSchema(
                props(
                        "pack", stringProp(
                                "Tool pack: core|discovery|devices|dashboards|automation|bundles|scada|analytics|security|misc"
                        )
                ),
                req("pack"),
                true
        ));
        catalog.put("evaluate_analytics_expression", objectSchema(
                props(
                        "expression", stringProp("Analytics expression"),
                        "objectPath", stringProp("Object path for historian context"),
                        "mode", stringProp("validate|evaluate")
                ),
                req("expression"),
                true
        ));
        catalog.put("verify_cel_condition", objectSchema(
                props(
                        "expression", stringProp("Boolean CEL condition to formally verify"),
                        "equivalentTo", stringProp("Optional second expression for equivalence proof")
                ),
                req("expression"),
                true
        ));
        catalog.put("export_application_bundle", objectSchema(
                props(
                        "appId", stringProp("Application id")
                ),
                req("appId"),
                true
        ));
        catalog.put("export_haystack", objectSchema(
                props(
                        "rootPath", stringProp("Object tree path"),
                        "includePoints", booleanProp("Include points")
                ),
                List.of(),
                true
        ));
        catalog.put("fire_event", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "eventType", stringProp("Event type"),
                        "payload", objectProp("Payload")
                ),
                req("path", "eventType"),
                true
        ));
        catalog.put("get_analytics_tag", objectSchema(
                props(
                        "tagId", stringProp("Analytics tag id"),
                        "path", stringProp("Object tree path")
                ),
                List.of(),
                true
        ));
        catalog.put("get_automation_schema", objectSchema(
                props(
                        "topic", stringProp("Schema topic"),
                        "offset", integerProp("Offset"),
                        "limit", integerProp("Limit")
                ),
                List.of(),
                true
        ));
        catalog.put("get_dashboard_layout", objectSchema(
                props(
                        "path", stringProp("Dashboard object path (alias: dashboardPath)"),
                        "dashboardPath", stringProp("Alias for path"),
                        "template", stringProp("Layout template id when path omitted (e.g. snmp-host-monitoring)")
                ),
                List.of(),
                true
        ));
        catalog.put("get_deploy_playbook", objectSchema(
                props(
                        "playbookId", stringProp("Playbook id")
                ),
                List.of(),
                true
        ));
        catalog.put("get_driver_help", objectSchema(
                props(
                        "driverId", stringProp("Driver id")
                ),
                req("driverId"),
                true
        ));
        catalog.put("get_event_schema", objectSchema(
                props(
                        "objectPath", stringProp("Device/object path that owns the event"),
                        "eventName", stringProp("Event name on that object (e.g. Event1)"),
                        "appId", stringProp("Optional application id for catalog merge")
                ),
                req("objectPath", "eventName"),
                true
        ));
        catalog.put("get_example_bundle", objectSchema(
                props(
                        "appId", stringProp("Reference example appId (e.g. mes-reference)"),
                        "exampleId", stringProp("Alias of appId"),
                        "name", stringProp("Alias of appId"),
                        "sections", arrayProp("Optional manifest section names (functions, objects, …)")
                ),
                List.of(),
                true
        ));
        catalog.put("list_drivers", objectSchema(
                props(
                        "query", stringProp("Optional substring filter on id/name/description"),
                        "maturity", stringProp("Optional PRODUCTION|BETA|STUB")
                ),
                List.of(),
                true
        ));
        catalog.put("get_function", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "appId", stringProp("Application id"),
                        "functionName", stringProp("Function name")
                ),
                List.of(),
                true
        ));
        catalog.put("get_function_template", objectSchema(
                props(
                        "templateId", stringProp("Template id")
                ),
                List.of(),
                true
        ));
        catalog.put("get_mimic_diagram", objectSchema(
                props(
                        "path", stringProp("Object tree path")
                ),
                req("path"),
                true
        ));
        catalog.put("get_object", objectSchema(
                props(
                        "path", stringProp("Object tree path")
                ),
                req("path"),
                true
        ));
        catalog.put("get_object_blueprint", objectSchema(
                props(
                        "blueprintName", stringProp("Blueprint name (e.g. virtual-lab-v1)"),
                        "blueprintId", stringProp("Blueprint id when name is unknown")
                ),
                List.of(),
                true
        ));
        catalog.put("get_operator_link", objectSchema(
                props(
                        "kind", stringProp("Link kind"),
                        "path", stringProp("Object tree path")
                ),
                List.of(),
                true
        ));
        catalog.put("get_operator_scope", emptyObject());
        catalog.put("get_report_schema", objectSchema(
                props(
                        "path", stringProp("Object tree path")
                ),
                req("path"),
                false
        ));
        catalog.put("get_variable_history", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "name", stringProp("Node or resource name"),
                        "from", stringProp("ISO start"),
                        "to", stringProp("ISO end"),
                        "limit", integerProp("Max points")
                ),
                req("path", "name"),
                true
        ));
        catalog.put("get_variable_trend", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "name", stringProp("Node or resource name"),
                        "window", stringProp("Window")
                ),
                req("path", "name"),
                true
        ));
        catalog.put("get_widget_catalog", objectSchema(
                props(
                        "type", enumProp("Widget type filter", widgetTypes),
                        "binding", stringProp("Binding class filter")
                ),
                List.of(),
                true
        ));
        catalog.put("get_workflow", objectSchema(
                props(
                        "path", stringProp("Object tree path")
                ),
                req("path"),
                true
        ));
        catalog.put("import_package", objectSchema(
                props(
                        "manifestJson", stringProp("JSON string payload"),
                        "appId", stringProp("Application id")
                ),
                List.of(),
                true
        ));
        catalog.put("instantiate_instance_type", objectSchema(
                props(
                        "parentPath", stringProp("Parent folder path"),
                        "path", stringProp("Parent folder path (alias for parentPath)"),
                        "instanceName", stringProp("New instance name"),
                        "name", stringProp("New instance name (alias for instanceName)"),
                        "blueprintName", stringProp("INSTANCE blueprint name"),
                        "blueprintId", stringProp("INSTANCE blueprint id"),
                        "parameters", objectProp("Optional instantiation parameters")
                ),
                List.of(),
                true
        ));
        catalog.put("invoke_bff", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "functionName", stringProp("Function name"),
                        "input", objectProp("Input record")
                ),
                req("appId", "functionName"),
                true
        ));
        catalog.put("invoke_tree_function", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "functionName", stringProp("Function name"),
                        "input", objectProp("One input row, or {rows:[...]} for several")
                ),
                req("path", "functionName"),
                true
        ));
        catalog.put("invoke_workflow_tool", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "input", objectProp("Typed workflow input")
                ),
                req("path"),
                true
        ));
        catalog.put("list_singleton_blueprints", emptyObject());
        catalog.put("list_analytics_catalog", emptyObject());
        catalog.put("list_app_bindings", objectSchema(
                props(
                        "appId", stringProp("Application id")
                ),
                req("appId"),
                false
        ));
        catalog.put("list_app_documents", objectSchema(
                props(
                        "limit", integerProp("Max documents (default 30)")
                ),
                List.of(),
                true
        ));
        catalog.put("list_app_memory", objectSchema(
                props(
                        "query", stringProp("Optional search query"),
                        "limit", integerProp("Max entries (default 20)")
                ),
                List.of(),
                true
        ));
        catalog.put("list_applications", emptyObject());
        catalog.put("list_agent_tools", objectSchema(
                props(
                        "pack", stringProp("Optional pack filter"),
                        "query", stringProp("Optional name/description filter")
                ),
                List.of(),
                true
        ));
        catalog.put("list_automation", objectSchema(
                props(
                        "parent", stringProp("Parent folder path")
                ),
                List.of(),
                true
        ));
        catalog.put("list_binding_rules", objectSchema(
                props(
                        "path", stringProp("Object tree path")
                ),
                req("path"),
                false
        ));
        catalog.put("list_event_catalog", objectSchema(
                props(
                        "appId", stringProp("Application id")
                ),
                List.of(),
                true
        ));
        catalog.put("list_events", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "limit", integerProp("Max events")
                ),
                List.of(),
                true
        ));
        catalog.put("list_examples", emptyObject());
        catalog.put("list_functions", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "path", stringProp("Object tree path")
                ),
                List.of(),
                true
        ));
        catalog.put("list_instance_types", emptyObject());
        catalog.put("list_mimic_symbols", objectSchema(
                props(
                        "category", stringProp("Optional: process|pipe|sensor|electrical|annotation|all")
                ),
                List.of(),
                true
        ));
        catalog.put("list_object_blueprints", objectSchema(
                props(
                        "objectType", stringProp("Filter by ObjectType")
                ),
                List.of(),
                true
        ));
        catalog.put("list_objects", objectSchema(
                props(
                        "parent", stringProp("Parent folder path"),
                        "parentPath", stringProp("Parent folder path"),
                        "lite", booleanProp("Lite DTOs (default true)")
                ),
                List.of(),
                true
        ));
        catalog.put("list_platform_schedules", emptyObject());
        catalog.put("list_mixin_blueprints", objectSchema(
                props(
                        "objectType", stringProp("Filter by ObjectType")
                ),
                List.of(),
                true
        ));
        catalog.put("list_reports", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "parent", stringProp("Parent folder path")
                ),
                List.of(),
                true
        ));
        catalog.put("list_variables", objectSchema(
                props(
                        "path", stringProp("Object tree path")
                ),
                req("path"),
                true
        ));
        catalog.put("list_virtual_profiles", emptyObject());
        catalog.put("list_work_queue", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "limit", integerProp("Max tasks")
                ),
                List.of(),
                true
        ));
        catalog.put("list_workflow_instances", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "limit", integerProp("Max rows")
                ),
                List.of(),
                true
        ));
        catalog.put("list_workflow_steps", objectSchema(
                props(
                        "instanceId", stringProp("Workflow instance id"),
                        "path", stringProp("Object tree path")
                ),
                List.of(),
                true
        ));
        catalog.put("pull_application_from_tree", objectSchema(
                props(
                        "appId", stringProp("Application id")
                ),
                req("appId"),
                true
        ));
        catalog.put("query_analytics_tags", objectSchema(
                props(
                        "query", stringProp("Search query"),
                        "limit", integerProp("Max tags")
                ),
                List.of(),
                true
        ));
        catalog.put("read_app_document", objectSchema(
                props(
                        "path", stringProp("Document path"),
                        "id", stringProp("Document id")
                ),
                List.of(),
                true
        ));
        catalog.put("register_application", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "displayName", stringProp("Display name"),
                        "schemaName", stringProp("SQL schema")
                ),
                req("appId"),
                true
        ));
        catalog.put("remember_app_memory", objectSchema(
                props(
                        "content", stringProp("Durable knowledge to store"),
                        "kind", enumProp(
                                "Memory kind",
                                List.of("fact", "glossary", "preference", "playbook", "correction")
                        ),
                        "topic", stringProp("Short topic / title (defaults from content)")
                ),
                req("content"),
                true
        ));
        catalog.put("resolve_timezone", objectSchema(
                props(
                        "objectPath", stringProp("Object tree path")
                ),
                req("objectPath"),
                true
        ));
        catalog.put("rollback_application_deploy", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "snapshotId", stringProp("Snapshot id")
                ),
                req("appId"),
                true
        ));
        catalog.put("run_deploy_playbook", objectSchema(
                props(
                        "playbookId", stringProp("Playbook id"),
                        "step", stringProp("Step id")
                ),
                List.of(),
                true
        ));
        catalog.put("run_report", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "parameters", objectProp("Report parameters")
                ),
                req("path"),
                true
        ));
        catalog.put("run_workflow", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "input", objectProp("Workflow input map")
                ),
                req("path"),
                true
        ));
        catalog.put("save_mimic_diagram", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "diagramJson", stringProp("JSON string payload"),
                        "elements", arrayProp("Mimic elements")
                ),
                req("path"),
                true
        ));
        catalog.put("save_workflow_bpmn", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "bpmnXml", stringProp("BPMN XML"),
                        "bpmnJson", stringProp("JSON string payload")
                ),
                req("path"),
                true
        ));
        catalog.put("search_app_documents", objectSchema(
                props(
                        "query", stringProp("Search query")
                ),
                req("query"),
                true
        ));
        catalog.put("search_by_haystack_tags", objectSchema(
                props(
                        "tags", stringProp("Comma-separated or JSON tags"),
                        "rootPath", stringProp("Object tree path")
                ),
                List.of(),
                true
        ));
        catalog.put("search_context", objectSchema(
                props(
                        "query", stringProp("Search query (or omit when topic is a specific id — defaults to topic)"),
                        "topic", stringProp("ContextPack topic id; topic-only OK (not topic=all)"),
                        "mode", stringProp("hybrid|lexical|vector (default hybrid)"),
                        "limit", integerProp("Max slices")
                ),
                List.of(),
                true
        ));
        catalog.put("search_objects", objectSchema(
                props(
                        "query", stringProp("Search query"),
                        "parent", stringProp("Parent folder path"),
                        "limit", integerProp("Max results")
                ),
                List.of(),
                true
        ));
        catalog.put("search_platform_recipes", objectSchema(
                props(
                        "query", stringProp("Search query"),
                        "category", stringProp("Category"),
                        "industry", stringProp("Industry"),
                        "archetype", stringProp("Archetype")
                ),
                List.of(),
                true
        ));
        catalog.put("search_session_context", objectSchema(
                props(
                        "query", stringProp("Search query")
                ),
                List.of(),
                true
        ));
        catalog.put("set_dashboard_layout", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "layoutJson", stringProp("JSON string payload"),
                        "template", stringProp("Layout template name")
                ),
                req("path"),
                true
        ));
        catalog.put("set_variable", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "name", stringProp("Node or resource name"),
                        "value", stringProp("Variable value"),
                        "quality", stringProp("Quality flag")
                ),
                req("path", "name"),
                true
        ));
        catalog.put("signal_workflow_instance", objectSchema(
                props(
                        "instanceId", stringProp("Instance id"),
                        "signal", stringProp("Signal name"),
                        "payload", objectProp("Payload")
                ),
                req("instanceId", "signal"),
                true
        ));
        catalog.put("summarize_trend", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "name", stringProp("Node or resource name"),
                        "summary", stringProp("Server summary payload")
                ),
                List.of(),
                true
        ));
        catalog.put("test_function", objectSchema(
                props(
                        "objectPath", stringProp("Object tree path hosting the function"),
                        "path", stringProp("Alias for objectPath"),
                        "functionName", stringProp("Function name"),
                        "id", stringProp("Optional test id"),
                        "input", objectProp("Function input fields"),
                        "fixtureSql", arrayProp("SQL statements before invoke"),
                        "expect", objectProp("Expectations: errorCode, rowCount, fields"),
                        "rollback", booleanProp("Mark transaction rollback-only (default true)")
                ),
                req("functionName"),
                true
        ));
        catalog.put("simulate_telemetry", objectSchema(
                props(
                        "objectPath", stringProp("Device or object path"),
                        "path", stringProp("Alias for objectPath"),
                        "variable", stringProp("Variable name"),
                        "name", stringProp("Alias for variable"),
                        "fields", objectProp("Telemetry fields (e.g. value, unit)"),
                        "series", arrayProp("Sequence of field maps"),
                        "eventName", stringProp("Optional event name to poll from journal")
                ),
                req("variable"),
                true
        ));
        catalog.put("assert_variable", objectSchema(
                props(
                        "objectPath", stringProp("Object tree path"),
                        "path", stringProp("Alias for objectPath"),
                        "variable", stringProp("Variable name"),
                        "name", stringProp("Alias for variable"),
                        "field", stringProp("Field name inside the variable record"),
                        "op", enumProp("Comparison", List.of("eq", "neq", "gt", "gte", "lt", "lte", "contains")),
                        "expected", objectProp("Expected value")
                ),
                req("variable", "field", "expected"),
                true
        ));
        catalog.put("run_bundle_tests", objectSchema(
                props(
                        "appId", stringProp("Application id"),
                        "packageId", stringProp("Alias for appId")
                ),
                req("appId"),
                true
        ));
        catalog.put("sim_map_live_state", objectSchema(
                props(
                        "modelPath", stringProp("Sim-model path (tree bindings are the live-state source)"),
                        "document", objectProp("Optional inline sim-model-v1 document override"),
                        "snapshot", objectProp("Optional object-tree snapshot; requires import:true (thin write into tree vars)"),
                        "import", booleanProp("Required true when snapshot is present (explicit thin tree import)")
                ),
                req("modelPath"),
                true
        ));
        catalog.put("sim_run_rolling_horizon", objectSchema(
                props(
                        "plan", objectProp("RollingHorizonPlan document (windows, baseSeed)"),
                        "modelPath", stringProp("Sim-model object path (tree bindings supply live inputs)"),
                        "document", objectProp("Inline sim-model-v1 document"),
                        "warmStart", booleanProp("Carry store/resource state between windows (default true)"),
                        "preferLive", booleanProp("When true, live tree inputs win warm-start collisions (LIVE_WINS)"),
                        "warmStartCollision", stringProp("CARRY_WINS (default) or LIVE_WINS; overrides preferLive when set")
                ),
                req("plan", "modelPath"),
                true
        ));
        catalog.put("sim_compare_plan_fact", objectSchema(
                props(
                        "forecast", arrayProp("Planned KPI rows [{kpiId, value, uom?}]"),
                        "fact", arrayProp("Actual KPI rows [{kpiId, value, uom?}]"),
                        "spec", objectProp("Optional {relativeTolerance, absoluteTolerance}"),
                        "modelPath", stringProp("Optional sim-model path for ACL")
                ),
                req("forecast", "fact"),
                true
        ));
        catalog.put("sim_bind_preview", objectSchema(
                props(
                        "modelPath", stringProp("Sim-model object path (ACL + Object Query context)"),
                        "document", objectProp("Optional sim-model-v1 document override (bindings/population)")
                ),
                req("modelPath"),
                true
        ));
        catalog.put("update_workflow_status", objectSchema(
                props(
                        "path", stringProp("Object tree path"),
                        "status", enumProp("Workflow status", List.of("DRAFT", "ACTIVE", "DISABLED"))
                ),
                req("path", "status"),
                true
        ));
        catalog.put("validate_bundle", objectSchema(
                props(
                        "manifestJson", stringProp("JSON string payload"),
                        "appId", stringProp("Application id")
                ),
                List.of(),
                true
        ));
        return Map.copyOf(catalog);
    }

    private static Map<String, Object> widgetObject(List<String> widgetTypes) {
        Map<String, Map<String, Object>> properties = new LinkedHashMap<>();
        properties.put("type", enumProp("Widget type", widgetTypes));
        for (var field : AgentWidgetPropertiesGuide.closedWidgetFieldTypes().entrySet()) {
            properties.put(field.getKey(), switch (field.getValue()) {
                case "integer" -> integerProp(field.getKey());
                case "number" -> numberProp(field.getKey());
                case "boolean" -> booleanProp(field.getKey());
                default -> stringProp(field.getKey());
            });
        }
        Map<String, Object> widget = objectSchema(properties, List.of("type"), false);
        widget.put("description", "Widget object. Unknown keys are rejected.");
        return widget;
    }
}
