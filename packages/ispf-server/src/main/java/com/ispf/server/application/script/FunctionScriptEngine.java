package com.ispf.server.application.script;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.FieldDefinition;
import com.ispf.core.model.FieldType;
import com.ispf.core.model.DataSchema;
import com.ispf.server.application.budget.ApplicationExecutionBudgets;
import com.ispf.server.application.data.ApplicationMessageRelay;
import com.ispf.server.application.function.ApplicationFunctionRuntime;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import com.ispf.server.workflow.WorkflowInstanceCancelService;
import com.ispf.server.audit.AuditChainStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import java.util.Locale;
/**
 * Executes JSON step scripts for application-deployed functions (REQ-PF-01).
 */
@Component
public class FunctionScriptEngine {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final WorkflowInstanceCancelService workflowCancelService;
    private final PlatformScriptBridge platformScriptBridge;
    private final ApplicationMessageRelay outboxRelay;
    private final AuditEventService auditEventService;
    private final TenantLocalDataAccessGuard tenantLocalDataAccessGuard;
    private final com.ispf.server.relational.RelationalDialect relationalDialect;

    public FunctionScriptEngine(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            WorkflowInstanceCancelService workflowCancelService,
            PlatformScriptBridge platformScriptBridge
    ) {
        this(jdbcTemplate, objectMapper, workflowCancelService, platformScriptBridge, null, null, null, null);
    }

    public FunctionScriptEngine(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            WorkflowInstanceCancelService workflowCancelService,
            PlatformScriptBridge platformScriptBridge,
            ApplicationMessageRelay outboxRelay,
            AuditEventService auditEventService,
            TenantLocalDataAccessGuard tenantLocalDataAccessGuard
    ) {
        this(
                jdbcTemplate,
                objectMapper,
                workflowCancelService,
                platformScriptBridge,
                outboxRelay,
                auditEventService,
                tenantLocalDataAccessGuard,
                null
        );
    }

    @Autowired
    public FunctionScriptEngine(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            WorkflowInstanceCancelService workflowCancelService,
            PlatformScriptBridge platformScriptBridge,
            ApplicationMessageRelay outboxRelay,
            AuditEventService auditEventService,
            TenantLocalDataAccessGuard tenantLocalDataAccessGuard,
            com.ispf.server.relational.RelationalDialect relationalDialect
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.workflowCancelService = workflowCancelService;
        this.platformScriptBridge = platformScriptBridge;
        this.outboxRelay = outboxRelay;
        this.auditEventService = auditEventService;
        this.tenantLocalDataAccessGuard = tenantLocalDataAccessGuard;
        this.relationalDialect = relationalDialect;
    }

    public DataRecord execute(
            String sourceBody,
            DataRecord input,
            DataSchema outputSchema,
            ScriptExecutionContext context
    ) {
        try {
            JsonNode root = objectMapper.readTree(sourceBody);
            JsonNode steps = root.get("steps");
            if (steps == null || !steps.isArray()) {
                throw new IllegalArgumentException("Script must contain steps array");
            }
            Map<String, Object> inputMap = input != null && input.rowCount() > 0
                    ? new LinkedHashMap<>(input.firstRow())
                    : new LinkedHashMap<>();
            Map<String, Object> vars = new LinkedHashMap<>();
            vars.put("input", inputMap);
            vars.put("app", Map.of("id", context == null || context.appId() == null ? "" : context.appId()));
            // Sibling of input, not a field of it: an input property named caller cannot replace this.
            vars.put("caller", ScriptCaller.current());
            TimestampZone timestampZone = containsSql(steps) ? alignPlatformTimestampZone() : TimestampZone.UNCHANGED;
            try {
                return executeSteps(steps, vars, outputSchema, context, true);
            } finally {
                restorePlatformTimestampZone(timestampZone);
            }
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Script execution failed: " + ex.getMessage(), ex);
        }
    }

    private DataRecord executeSteps(
            JsonNode steps,
            Map<String, Object> vars,
            DataSchema outputSchema,
            ScriptExecutionContext context,
            boolean requireReturn
    ) {
        for (JsonNode step : steps) {
            DataRecord early = executeStep(step, vars, outputSchema, context);
            if (early != null) {
                return early;
            }
        }
        if (requireReturn) {
            throw new IllegalStateException("Script must end with return step");
        }
        return null;
    }

    private DataRecord executeStep(
            JsonNode step,
            Map<String, Object> vars,
            DataSchema outputSchema,
            ScriptExecutionContext context
    ) {
        ApplicationExecutionBudgets.checkpoint();
        String type = step.path("type").asText();
        return switch (type) {
            case "selectOne" -> {
                String var = step.path("var").asText();
                String sql = step.path("sql").asText();
                List<Object> params = resolveParams(step.get("params"), vars);
                List<Map<String, Object>> rows = normalizeRows(jdbc().queryForList(sql, params.toArray()));
                vars.put(var, rows.isEmpty() ? null : rows.get(0));
                yield null;
            }
            case "selectMany" -> {
                String var = step.path("var").asText();
                String sql = step.path("sql").asText();
                List<Object> params = resolveParams(step.get("params"), vars);
                vars.put(var, normalizeRows(jdbc().queryForList(sql, params.toArray())));
                yield null;
            }
            case "selectForUpdate" -> {
                String var = step.path("var").asText();
                String sql = step.path("sql").asText();
                if (!sql.toLowerCase(Locale.ROOT).contains("for update")) {
                    sql = sql + " FOR UPDATE";
                }
                List<Object> params = resolveParams(step.get("params"), vars);
                List<Map<String, Object>> rows = normalizeRows(jdbc().queryForList(sql, params.toArray()));
                vars.put(var, rows.isEmpty() ? null : rows.get(0));
                yield null;
            }
            case "advisoryLock" -> {
                String key = resolveStepValue(step.get("key"), vars).toString();
                acquireAdvisoryLock(key);
                yield null;
            }
            case "expectRowCount" -> {
                String var = step.path("var").asText();
                int expected = step.path("count").asInt();
                Object value = vars.get(var);
                int actual = value instanceof List<?> list ? list.size() : value == null ? 0 : 1;
                if (actual != expected) {
                    throw new IllegalStateException("expected " + expected + " rows in " + var + ", got " + actual);
                }
                yield null;
            }
            case "exec" -> {
                String sql = step.path("sql").asText();
                List<Object> params = resolveParams(step.get("params"), vars);
                jdbc().update(sql, params.toArray());
                yield null;
            }
            case "enqueueOutbox" -> {
                if (outboxRelay == null) {
                    throw new IllegalStateException("enqueueOutbox is not available");
                }
                if (tenantLocalDataAccessGuard != null) {
                    tenantLocalDataAccessGuard.requireExternalDataAccess();
                }
                String appId = outboxAppId(step, vars, context);
                String connectorId = requiredOutboxText(step.get("connectorId"), vars, "connectorId");
                String messageId = outboxMessageId(step, vars);
                Object bodyValue = step.has("body") ? resolveStepValue(step.get("body"), vars) : "{}";
                String body = outboxBody(bodyValue);
                String id = outboxRelay.enqueue(appId, connectorId, messageId, body);
                if (step.has("var") && !step.get("var").asText("").isBlank()) {
                    vars.put(step.get("var").asText(), id);
                }
                auditOutboxEnqueue(appId, connectorId, messageId);
                yield null;
            }
            case "setVar" -> {
                String varName = step.path("var").asText();
                if (step.has("expression")) {
                    vars.put(varName, evaluateSetVarExpression(step.path("expression").asText(), vars));
                } else {
                    vars.put(varName, resolveStepValue(step.get("value"), vars));
                }
                yield null;
            }
            case "buildRecord" -> {
                vars.put(step.path("var").asText(), resolveFields(step.get("fields"), vars));
                yield null;
            }
            case "map" -> {
                vars.put(step.path("var").asText(), mapCollection(step, vars));
                yield null;
            }
            case "when", "if" -> {
                if (evaluateWhenCondition(step, vars)) {
                    JsonNode thenSteps = step.get("then");
                    if (thenSteps != null && thenSteps.isArray()) {
                        DataRecord result = executeSteps(thenSteps, vars, outputSchema, context, false);
                        if (result != null) {
                            yield result;
                        }
                    }
                } else {
                    JsonNode elseSteps = step.get("else");
                    if (elseSteps != null && elseSteps.isArray()) {
                        DataRecord result = executeSteps(elseSteps, vars, outputSchema, context, false);
                        if (result != null) {
                            yield result;
                        }
                    }
                }
                yield null;
            }
            case "invoke_function", "invoke" -> {
                // "invoke" is a common LLM alias for invoke_function (Studio agent course calculators).
                com.ispf.core.ref.PlatformRef fnRef = resolveStepRef(
                        step,
                        com.ispf.core.ref.PlatformRefKind.FUNCTION,
                        context
                );
                Map<String, Object> nestedInput = resolveInputObject(step.get("input"), vars);
                String fnPath = fnRef.isCurrentObject() ? context.callerObjectPath() : fnRef.object();
                DataRecord nestedOutput = context.invokeFunction(
                        fnPath,
                        fnRef.name(),
                        nestedInput
                );
                Map<String, Object> nestedRow = ApplicationFunctionRuntime.rowAsMap(nestedOutput);
                if (!"OK".equals(ApplicationFunctionRuntime.errorCode(nestedRow))) {
                    yield toOutputRecord(outputSchema, nestedRow);
                }
                String var = step.path("var").asText("");
                if (!var.isBlank()) {
                    vars.put(var, nestedRow);
                }
                yield null;
            }
            case "cancel_workflows" -> {
                List<String> statusIn = readStringList(step.get("statusIn"));
                Map<String, Object> detail = resolveInputObject(step.get("detail"), vars);
                String detailJson;
                try {
                    detailJson = objectMapper.writeValueAsString(detail);
                } catch (Exception ex) {
                    throw new IllegalStateException("Failed to serialize cancel detail", ex);
                }
                String workflowPath = step.path("workflowPath").asText();
                platformScriptBridge.requireWorkflowCancelAccess(workflowPath);
                int cancelled = workflowCancelService.cancelByWorkflowPath(
                        workflowPath,
                        statusIn,
                        step.path("reason").asText("cancelled"),
                        detailJson,
                        "application-script"
                );
                Map<String, Object> cancelResult = Map.of("cancelledCount", cancelled);
                String var = step.path("var").asText("");
                if (!var.isBlank()) {
                    vars.put(var, cancelResult);
                }
                yield null;
            }
            case "failIfNull" -> {
                String var = step.path("var").asText();
                if (resolvePath(vars, var) == null) {
                    yield wireError(outputSchema, step);
                }
                yield null;
            }
            case "failIfNotEquals" -> {
                Object actual = resolvePath(vars, step.path("var").asText());
                String expected = step.path("equals").asText();
                if (!textEquals(actual, expected)) {
                    yield wireError(outputSchema, step);
                }
                yield null;
            }
            case "jsonParse" -> {
                String source = String.valueOf(resolveStepValue(step.get("source"), vars));
                List<String> fields = PlatformScriptBridge.readStringFields(step.get("fields"));
                if (fields.isEmpty()) {
                    throw new IllegalArgumentException("jsonParse requires non-empty fields array");
                }
                vars.put(step.path("var").asText(), platformScriptBridge.jsonParse(source, fields));
                yield null;
            }
            case "readVariable" -> {
                String objectPath;
                String variableName;
                String fieldName;
                JsonNode refNode = step.get("ref");
                if (refNode != null && refNode.isTextual() && !refNode.asText("").isBlank()) {
                    com.ispf.core.ref.PlatformRef varRef = resolveStepRef(
                            step,
                            com.ispf.core.ref.PlatformRefKind.VARIABLE,
                            context
                    );
                    objectPath = varRef.isCurrentObject()
                            ? context.callerObjectPath()
                            : varRef.object();
                    variableName = varRef.name();
                    fieldName = varRef.field();
                } else {
                    objectPath = resolveObjectPath(interpolated(step.get("objectPath"), vars, "self"), context);
                    variableName = interpolated(step.get("variable"), vars, "");
                    fieldName = interpolated(step.get("field"), vars, "value");
                }
                String value = platformScriptBridge.readVariableField(objectPath, variableName, fieldName);
                vars.put(step.path("var").asText(), value);
                yield null;
            }
            case "writeVariable" -> {
                String objectPath = resolveObjectPath(interpolated(step.get("objectPath"), vars, ""), context);
                platformScriptBridge.writeVariableFields(
                        objectPath,
                        interpolated(step.get("variable"), vars, ""),
                        resolveFields(step.get("fields"), vars)
                );
                yield null;
            }
            case "instantiateModelIfMissing" -> {
                String blueprintName = resolveBlueprintName(step, vars);
                String instancePath = platformScriptBridge.instantiateModelIfMissing(
                        blueprintName,
                        String.valueOf(resolveStepValue(step.get("parentPath"), vars)),
                        String.valueOf(resolveStepValue(step.get("instanceName"), vars))
                );
                vars.put(step.path("var").asText(), instancePath);
                yield null;
            }
            case "setDriverTelemetry" -> {
                String objectPath = String.valueOf(resolveStepValue(step.get("objectPath"), vars));
                platformScriptBridge.setDriverTelemetry(
                        objectPath,
                        step.path("variable").asText(""),
                        resolveFields(step.get("fields"), vars)
                );
                yield null;
            }
            case "queryRows", "scan_objects" -> {
                String spec = String.valueOf(resolveStepValue(step.get("spec"), vars));
                List<Map<String, Object>> rows = platformScriptBridge.queryRows(spec, context.callerObjectPath());
                vars.put(step.path("var").asText("rows"), rows);
                yield null;
            }
            case "for_each_row" -> {
                Object source = resolveStepValue(step.get("source"), vars);
                if (!(source instanceof List<?> list)) {
                    throw new IllegalArgumentException("for_each_row source must be a list");
                }
                String rowVar = step.path("rowVar").asText("row");
                JsonNode body = step.get("steps");
                if (body == null || !body.isArray()) {
                    throw new IllegalArgumentException("for_each_row requires steps array");
                }
                for (Object element : list) {
                    Map<String, Object> scoped = new LinkedHashMap<>(vars);
                    if (element instanceof Map<?, ?> row) {
                        scoped.put(rowVar, normalizeRow(toStringKeyMap(row)));
                    } else {
                        scoped.put(rowVar, element);
                    }
                    DataRecord early = executeSteps(body, scoped, outputSchema, context, false);
                    if (early != null) {
                        yield early;
                    }
                }
                yield null;
            }
            case "apply_query_patch" -> {
                Object patchesRaw = resolveStepValue(step.get("patches"), vars);
                List<Map<String, Object>> patches = toPatchList(patchesRaw);
                int applied = platformScriptBridge.applyQueryPatch(patches, context.callerObjectPath());
                String var = step.path("var").asText("");
                if (!var.isBlank()) {
                    vars.put(var, applied);
                }
                yield null;
            }
            case "return" -> toOutputRecord(outputSchema, resolveFields(step.get("fields"), vars));
            default -> throw new IllegalArgumentException("Unknown script step type: " + type);
        };
    }

    /** Java null is not the four characters {@code null}. Missing values use {@code notNull} / {@code failIfNull}. */
    private static boolean textEquals(Object actual, String expected) {
        if (actual == null) {
            return false;
        }
        return Objects.equals(String.valueOf(actual), expected);
    }

    private boolean evaluateWhenCondition(JsonNode step, Map<String, Object> vars) {
        if (step.has("notNull")) {
            String var = step.path("var").asText();
            boolean expectNotNull = step.path("notNull").asBoolean(true);
            boolean isNull = resolvePath(vars, var) == null;
            return expectNotNull != isNull;
        }
        if (step.has("equals")) {
            Object actual = resolvePath(vars, step.path("var").asText());
            String expected = step.path("equals").asText();
            return textEquals(actual, expected);
        }
        if (step.has("notEquals")) {
            Object actual = resolvePath(vars, step.path("var").asText());
            String expected = step.path("notEquals").asText();
            return !textEquals(actual, expected);
        }
        if (step.has("gt") || step.has("lt") || step.has("gte") || step.has("lte")) {
            Object actual = resolvePath(vars, step.path("var").asText());
            double left = toNumber(actual);
            double right = toNumber(step.has("gt") ? step.path("gt").asText()
                    : step.has("lt") ? step.path("lt").asText()
                    : step.has("gte") ? step.path("gte").asText()
                    : step.path("lte").asText());
            if (step.has("gt")) {
                return left > right;
            }
            if (step.has("lt")) {
                return left < right;
            }
            if (step.has("gte")) {
                return left >= right;
            }
            return left <= right;
        }
        if (step.has("var")) {
            Object value = resolvePath(vars, step.path("var").asText());
            if (value instanceof Boolean bool) {
                return bool;
            }
            if (value instanceof Number number) {
                return number.doubleValue() != 0;
            }
            return value != null && !"false".equalsIgnoreCase(String.valueOf(value)) && !String.valueOf(value).isBlank();
        }
        return false;
    }

    private static DataRecord toOutputRecord(DataSchema outputSchema, Map<String, Object> row) {
        Map<String, Object> normalized = new LinkedHashMap<>();
        for (FieldDefinition field : outputSchema.fields()) {
            Object value = row.get(field.name());
            normalized.put(field.name(), ScriptFieldCoercion.coerce(field, value));
        }
        return DataRecord.single(outputSchema, normalized);
    }

    private static DataRecord wireError(DataSchema outputSchema, JsonNode step) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("error_code", step.path("error_code").asText(step.path("code").asText("ERROR")));
        row.put("error_message", step.path("error_message").asText(step.path("message").asText("Script validation failed")));
        return toOutputRecord(outputSchema, row);
    }

    private List<Map<String, Object>> mapCollection(JsonNode step, Map<String, Object> vars) {
        Object source = resolveStepValue(step.get("source"), vars);
        if (!(source instanceof List<?> list)) {
            throw new IllegalArgumentException("map source must be a list");
        }
        List<Map<String, Object>> mapped = new ArrayList<>();
        for (Object element : list) {
            Map<String, Object> scoped = new LinkedHashMap<>(vars);
            if (element instanceof Map<?, ?> row) {
                scoped.put("item", normalizeRow(toStringKeyMap(row)));
            } else {
                scoped.put("item", element);
            }
            mapped.add(resolveFields(step.get("fields"), scoped));
        }
        return mapped;
    }

    private static Map<String, Object> toStringKeyMap(Map<?, ?> row) {
        Map<String, Object> normalized = new LinkedHashMap<>();
        row.forEach((key, value) -> normalized.put(String.valueOf(key), value));
        return normalized;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> toPatchList(Object patchesRaw) {
        if (!(patchesRaw instanceof List<?> list)) {
            throw new IllegalArgumentException("apply_query_patch patches must be a list");
        }
        List<Map<String, Object>> patches = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                patches.add(toStringKeyMap(map));
            }
        }
        return patches;
    }

    private Map<String, Object> resolveFields(JsonNode fieldsNode, Map<String, Object> vars) {
        Map<String, Object> row = new LinkedHashMap<>();
        if (fieldsNode == null || !fieldsNode.isObject()) {
            return row;
        }
        fieldsNode.forEachEntry((key, value) ->
                row.put(key, resolveStepValue(value, vars))
        );
        return row;
    }

    private Map<String, Object> resolveInputObject(JsonNode inputNode, Map<String, Object> vars) {
        Map<String, Object> input = new LinkedHashMap<>();
        if (inputNode == null || !inputNode.isObject()) {
            return input;
        }
        inputNode.forEachEntry((key, value) ->
                input.put(key, resolveStepValue(value, vars))
        );
        return input;
    }

    private String resolveBlueprintName(JsonNode step, Map<String, Object> vars) {
        JsonNode blueprintNode = step.has("blueprintName") ? step.get("blueprintName") : step.get("modelName");
        return String.valueOf(resolveStepValue(blueprintNode, vars));
    }

    private String interpolated(JsonNode node, Map<String, Object> vars, String fallback) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return fallback;
        }
        Object resolved = resolveStepValue(node, vars);
        if (resolved == null) {
            return fallback;
        }
        String text = String.valueOf(resolved);
        return text.isBlank() ? fallback : text;
    }

    private Object resolveStepValue(JsonNode valueNode, Map<String, Object> vars) {
        if (valueNode == null || valueNode.isNull()) {
            return null;
        }
        if (valueNode.isObject() || valueNode.isArray()) {
            return objectMapper.convertValue(valueNode, Object.class);
        }
        String text = valueNode.asText();
        if ("true".equalsIgnoreCase(text)) {
            return true;
        }
        if ("false".equalsIgnoreCase(text)) {
            return false;
        }
        if (text.matches("-?\\d+")) {
            try {
                return Long.parseLong(text);
            } catch (NumberFormatException ignored) {
                // fall through
            }
        }
        if (text.matches("-?\\d+(\\.\\d+)?")) {
            try {
                return Double.parseDouble(text);
            } catch (NumberFormatException ignored) {
                // fall through
            }
        }
        return resolveValue(text, vars);
    }

    private List<Object> resolveParams(JsonNode paramsNode, Map<String, Object> vars) {
        List<Object> params = new ArrayList<>();
        if (paramsNode == null || !paramsNode.isArray()) {
            return params;
        }
        for (JsonNode node : paramsNode) {
            params.add(resolveStepValue(node, vars));
        }
        return params;
    }

    private Object resolveValue(String token, Map<String, Object> vars) {
        if (token == null) {
            return null;
        }
        if (token.startsWith("${") && token.endsWith("}")) {
            return resolvePath(vars, token.substring(2, token.length() - 1));
        }
        if (token.startsWith("$")) {
            return resolvePath(vars, token.substring(1));
        }
        return token;
    }

    @SuppressWarnings("unchecked")
    private Object resolvePath(Map<String, Object> vars, String path) {
        String[] parts = path.split("\\.");
        Object current = vars;
        for (String part : parts) {
            if (current == null) {
                return null;
            }
            if (current instanceof Map<?, ?> map) {
                current = map.get(part);
            } else {
                return null;
            }
        }
        return current;
    }

    private JdbcTemplate jdbc() {
        return FunctionScriptJdbcScope.activeOr(jdbcTemplate);
    }

    /**
     * {@code variable_samples.sampled_at} is a timestamp without a zone, written as a UTC wall time.
     * A function parameter with a zone is compared in the session zone, so a JVM zone of UTC+3
     * selects the previous hour. Platform script SQL uses UTC for that comparison.
     */
    private TimestampZone alignPlatformTimestampZone() {
        JdbcTemplate target = jdbc();
        if (target != jdbcTemplate && !FunctionScriptJdbcScope.isPlatformDatabase()) {
            return TimestampZone.UNCHANGED;
        }
        return target.execute((Connection connection) -> {
            String product = connection.getMetaData().getDatabaseProductName();
            String sql = timestampZoneSql(product);
            if (sql == null) {
                return TimestampZone.UNCHANGED;
            }
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
            return product.toLowerCase(Locale.ROOT).contains("h2") ? TimestampZone.H2 : TimestampZone.UNCHANGED;
        });
    }

    private void restorePlatformTimestampZone(TimestampZone timestampZone) {
        if (timestampZone != TimestampZone.H2) {
            return;
        }
        jdbc().execute("SET TIME ZONE LOCAL");
    }

    static String timestampZoneSql(String productName) {
        String product = productName == null ? "" : productName.toLowerCase(Locale.ROOT);
        if (product.contains("postgresql")) {
            return "SET LOCAL TIME ZONE 'UTC'";
        }
        if (product.contains("h2")) {
            return "SET TIME ZONE 'UTC'";
        }
        return null;
    }

    private static boolean containsSql(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return false;
        }
        if (node.isObject()) {
            String type = node.path("type").asText("");
            if (type.equals("selectOne") || type.equals("selectMany")
                    || type.equals("selectForUpdate") || type.equals("exec")) {
                return true;
            }
        }
        if (node.isObject() || node.isArray()) {
            for (JsonNode child : node) {
                if (containsSql(child)) {
                    return true;
                }
            }
        }
        return false;
    }

    private enum TimestampZone {
        UNCHANGED,
        H2
    }

    private void acquireAdvisoryLock(String key) {
        // The lock table is a platform table; an application-schema login cannot reach it.
        JdbcTemplate lockJdbc = FunctionScriptJdbcScope.isPlatformDatabase() ? jdbcTemplate : jdbc();
        lockJdbc.execute((Connection connection) -> {
            try {
                if (relationalDialect != null) {
                    relationalDialect.acquireTransactionLock(
                            connection, key, AuditChainStore.advisoryLockId(key)
                    );
                    return null;
                }
                String product = connection.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
                if (product.contains("postgresql")) {
                    try (PreparedStatement lock = connection.prepareStatement("SELECT pg_advisory_xact_lock(?)")) {
                        lock.setLong(1, AuditChainStore.advisoryLockId(key));
                        lock.execute();
                    }
                    return null;
                }
                String locksTable = AuditChainStore.platformScriptLocksTable(connection);
                AuditChainStore.ensureLockRow(connection, key, locksTable);
                try (PreparedStatement rowLock = connection.prepareStatement(
                        "SELECT lock_key FROM " + locksTable + " WHERE lock_key = ? FOR UPDATE"
                )) {
                    rowLock.setString(1, key);
                    rowLock.executeQuery();
                }
            } catch (SQLException ex) {
                throw new IllegalStateException("advisoryLock failed for key " + key, ex);
            }
            return null;
        });
    }

    private static List<Map<String, Object>> normalizeRows(List<Map<String, Object>> rows) {
        return rows.stream().map(FunctionScriptEngine::normalizeRow).toList();
    }

    private static List<String> readStringList(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return values;
        }
        for (JsonNode item : node) {
            values.add(item.asText());
        }
        return values;
    }

    private static Map<String, Object> normalizeRow(Map<String, Object> row) {
        Map<String, Object> normalized = new LinkedHashMap<>();
        row.forEach((key, value) -> normalized.put(key.toLowerCase(Locale.ROOT), value));
        return normalized;
    }

    private static com.ispf.core.ref.PlatformRef resolveStepRef(
            JsonNode step,
            com.ispf.core.ref.PlatformRefKind kind,
            ScriptExecutionContext context
    ) {
        try {
            return resolveStepRefUnchecked(step, kind, context);
        } catch (com.ispf.core.ref.PlatformRefParseException ex) {
            throw new IllegalArgumentException(ex.getMessage(), ex);
        }
    }

    private static com.ispf.core.ref.PlatformRef resolveStepRefUnchecked(
            JsonNode step,
            com.ispf.core.ref.PlatformRefKind kind,
            ScriptExecutionContext context
    ) {
        JsonNode refNode = step.get("ref");
        String ref = refNode != null && refNode.isTextual() ? refNode.asText("") : null;
        if (ref != null && !ref.isBlank()) {
            com.ispf.core.ref.PlatformRef parsed = com.ispf.core.ref.PlatformRefParser.parse(ref.trim());
            if (parsed.kind() != kind) {
                throw new IllegalArgumentException("Step ref kind mismatch: " + ref);
            }
            return parsed.isCurrentObject()
                    ? parsed.resolveObject(context.callerObjectPath())
                    : parsed;
        }
        if (kind == com.ispf.core.ref.PlatformRefKind.FUNCTION) {
            String objectPathRaw = step.path("objectPath").asText("");
            if (objectPathRaw.isBlank()) {
                objectPathRaw = step.path("path").asText("self");
            }
            String functionName = step.path("functionName").asText("");
            if (functionName.isBlank()) {
                functionName = step.path("function").asText("");
            }
            return com.ispf.core.ref.PlatformRefConfig.requireFunction(
                    null,
                    resolveObjectPath(objectPathRaw, context),
                    functionName
            );
        }
        if (kind == com.ispf.core.ref.PlatformRefKind.VARIABLE) {
            return com.ispf.core.ref.PlatformRefConfig.requireVariable(
                    null,
                    resolveObjectPath(step.path("objectPath").asText("self"), context),
                    step.path("variable").asText(),
                    step.path("field").asText("value")
            );
        }
        throw new IllegalArgumentException("Unsupported step ref kind: " + kind);
    }

    private static String resolveObjectPath(String objectPath, ScriptExecutionContext context) {
        if ("self".equalsIgnoreCase(objectPath)) {
            String caller = context.callerObjectPath();
            if (caller == null || caller.isBlank()) {
                throw new IllegalArgumentException("readVariable self requires caller object path");
            }
            return caller;
        }
        return objectPath;
    }

    private static final Pattern ADD_EXPRESSION = Pattern.compile("^(.+?)\\s*\\+\\s*(.+)$");
    private static final Pattern COMPARE_EXPRESSION = Pattern.compile("^(.+?)\\s*(==|!=|<=|>=|<|>)\\s*(.+)$");

    private Object evaluateSetVarExpression(String expression, Map<String, Object> vars) {
        String trimmed = expression.trim();
        Matcher compare = COMPARE_EXPRESSION.matcher(trimmed);
        if (compare.matches()) {
            Object left = resolveExpressionOperand(compare.group(1).trim(), vars);
            Object right = resolveExpressionOperand(compare.group(3).trim(), vars);
            return evaluateComparison(left, right, compare.group(2));
        }
        Matcher add = ADD_EXPRESSION.matcher(trimmed);
        if (add.matches()) {
            Object left = resolveExpressionOperand(add.group(1).trim(), vars);
            Object right = resolveExpressionOperand(add.group(2).trim(), vars);
            if (left instanceof String || right instanceof String) {
                return String.valueOf(left) + String.valueOf(right);
            }
            return toNumber(left) + toNumber(right);
        }
        return resolveValue(trimmed, vars);
    }

    private static boolean evaluateComparison(Object left, Object right, String operator) {
        if ("==".equals(operator)) {
            return Objects.equals(String.valueOf(left), String.valueOf(right));
        }
        if ("!=".equals(operator)) {
            return !Objects.equals(String.valueOf(left), String.valueOf(right));
        }
        double leftNum = toNumber(left);
        double rightNum = toNumber(right);
        return switch (operator) {
            case "<" -> leftNum < rightNum;
            case ">" -> leftNum > rightNum;
            case "<=" -> leftNum <= rightNum;
            case ">=" -> leftNum >= rightNum;
            default -> false;
        };
    }

    private Object resolveExpressionOperand(String token, Map<String, Object> vars) {
        if (token.matches("-?\\d+(\\.\\d+)?")) {
            return Double.parseDouble(token);
        }
        return resolveValue(token, vars);
    }

    private static double toNumber(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value == null) {
            return 0.0;
        }
        return Double.parseDouble(String.valueOf(value));
    }

    private String outboxAppId(JsonNode step, Map<String, Object> vars, ScriptExecutionContext context) {
        String contextAppId = context == null || context.appId() == null ? "" : context.appId().trim();
        String fromStep = step.has("appId") ? requiredOutboxText(step.get("appId"), vars, "appId") : "";
        if (!contextAppId.isEmpty()) {
            if (!fromStep.isBlank() && !fromStep.equals(contextAppId)) {
                throw new IllegalArgumentException("enqueueOutbox appId must match caller appId");
            }
            return contextAppId;
        }
        if (!fromStep.isBlank()) {
            return fromStep;
        }
        Object app = vars.get("app");
        if (app instanceof Map<?, ?> map && map.get("id") != null && !String.valueOf(map.get("id")).isBlank()) {
            return String.valueOf(map.get("id"));
        }
        throw new IllegalArgumentException("enqueueOutbox appId is empty");
    }

    private String requiredOutboxText(JsonNode node, Map<String, Object> vars, String name) {
        Object value = resolveStepValue(node, vars);
        if (value == null || String.valueOf(value).isBlank() || "null".equals(String.valueOf(value))) {
            throw new IllegalArgumentException("enqueueOutbox " + name + " is empty");
        }
        return String.valueOf(value);
    }

    private String outboxBody(Object bodyValue) {
        if (bodyValue == null) {
            return "{}";
        }
        if (bodyValue instanceof CharSequence || bodyValue instanceof Number || bodyValue instanceof Boolean) {
            return String.valueOf(bodyValue);
        }
        try {
            return objectMapper.writeValueAsString(bodyValue);
        } catch (Exception ex) {
            throw new IllegalArgumentException("enqueueOutbox body is not JSON", ex);
        }
    }

    private String outboxMessageId(JsonNode step, Map<String, Object> vars) {
        JsonNode parts = step.get("messageParts");
        if (parts != null && parts.isArray() && !parts.isEmpty()) {
            List<String> resolved = new ArrayList<>();
            for (JsonNode part : parts) {
                Object value = resolveStepValue(part, vars);
                if (value == null || String.valueOf(value).isBlank()) {
                    throw new IllegalArgumentException("enqueueOutbox message part is empty");
                }
                resolved.add(String.valueOf(value));
            }
            return String.join(":", resolved);
        }
        Object messageId = resolveStepValue(step.get("messageId"), vars);
        if (messageId == null || String.valueOf(messageId).isBlank()) {
            throw new IllegalArgumentException("enqueueOutbox messageId is empty");
        }
        return String.valueOf(messageId);
    }

    private void auditOutboxEnqueue(String appId, String connectorId, String messageId) {
        if (auditEventService == null) {
            return;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String actor = "system";
        if (authentication != null
                && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken)) {
            actor = authentication.getName();
        }
        try {
            auditEventService.logInNewTransaction(
                    "integration",
                    "outbox.enqueue",
                    actor,
                    "outbox",
                    messageId,
                    Map.of("appId", appId, "connectorId", connectorId)
            );
        } catch (RuntimeException ex) {
            // The outbox row is already stored. A failed audit sink must not enqueue again.
        }
    }
}
