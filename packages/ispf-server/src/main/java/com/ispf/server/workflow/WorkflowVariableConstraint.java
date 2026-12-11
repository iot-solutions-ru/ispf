package com.ispf.server.workflow;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.workflow.WorkflowEngine;
import com.ispf.plugin.workflow.WorkflowException;
import com.ispf.plugin.workflow.WorkflowLifecycleStatus;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.object.ObjectVariableConstraint;
import com.ispf.server.operator.OperatorAppUiStore;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Workflow variable writes use the same checks as workflow save for retry, error path,
 * operator app, status, webhook slug, and BPMN.
 */
@Component
public class WorkflowVariableConstraint implements ObjectVariableConstraint {

    private static final Set<String> NAMES = Set.of(
            "retryMaxAttempts",
            "retryBackoffSeconds",
            "errorWorkflowPath",
            "operatorAppId",
            "status",
            "webhookSlug",
            "bpmnXml"
    );
    private static final Pattern WEBHOOK_SLUG = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    private final ObjectManager objectManager;
    private final OperatorAppUiStore operatorApps;
    private final WorkflowEngine workflowEngine = new WorkflowEngine();

    public WorkflowVariableConstraint(ObjectManager objectManager, OperatorAppUiStore operatorApps) {
        this.objectManager = objectManager;
        this.operatorApps = operatorApps;
    }

    @Override
    public boolean applies(PlatformObject node, String variableName) {
        return node != null
                && node.type() == ObjectType.WORKFLOW
                && NAMES.contains(variableName);
    }

    @Override
    public DataRecord validateAndNormalize(PlatformObject node, String variableName, DataRecord value) {
        Object raw = rawValue(value);
        return switch (variableName) {
            case "retryMaxAttempts", "retryBackoffSeconds" -> requireNonNegative(variableName, raw, value);
            case "errorWorkflowPath" -> requireErrorWorkflow(raw, value);
            case "operatorAppId" -> requireOperatorApp(raw, value);
            case "status" -> requireStatus(raw, value);
            case "webhookSlug" -> requireWebhookSlug(raw, value);
            case "bpmnXml" -> requireBpmn(raw, value);
            default -> value;
        };
    }

    private static DataRecord requireNonNegative(String name, Object raw, DataRecord value) {
        Long parsed = integer(name, raw);
        if (parsed != null && parsed < 0) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
        return value;
    }

    private DataRecord requireErrorWorkflow(Object raw, DataRecord value) {
        if (!(raw instanceof String text)) {
            if (raw == null) {
                return value;
            }
            throw new IllegalArgumentException("errorWorkflowPath must be an existing workflow");
        }
        String path = text.trim();
        if (path.isEmpty()) {
            return value;
        }
        PlatformObject target = objectManager.tree().findByPath(path).orElse(null);
        if (target == null || target.type() != ObjectType.WORKFLOW) {
            throw new IllegalArgumentException("errorWorkflowPath must be an existing workflow");
        }
        return storeText(value, text, path);
    }

    private DataRecord requireOperatorApp(Object raw, DataRecord value) {
        if (!(raw instanceof String text)) {
            if (raw == null) {
                return value;
            }
            throw new IllegalArgumentException("operatorAppId not found");
        }
        String appId = text.trim();
        if (appId.isEmpty()) {
            return value;
        }
        if (operatorApps.findByAppId(appId).isEmpty()) {
            throw new IllegalArgumentException("operatorAppId not found: " + appId);
        }
        return storeText(value, text, appId);
    }

    private static DataRecord requireStatus(Object raw, DataRecord value) {
        if (!(raw instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException("Unknown workflow status: " + raw);
        }
        String name = text.trim();
        try {
            WorkflowLifecycleStatus.valueOf(name);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unknown workflow status: " + name, ex);
        }
        return storeText(value, text, name);
    }

    private static DataRecord requireWebhookSlug(Object raw, DataRecord value) {
        if (!(raw instanceof String text)) {
            if (raw == null) {
                return value;
            }
            throw new IllegalArgumentException("webhookSlug must be a path token");
        }
        String slug = text.trim();
        if (slug.isEmpty()) {
            return value;
        }
        if (!WEBHOOK_SLUG.matcher(slug).matches()) {
            throw new IllegalArgumentException("webhookSlug must be a path token");
        }
        return storeText(value, text, slug);
    }

    private DataRecord requireBpmn(Object raw, DataRecord value) {
        if (!(raw instanceof String text) || text.isBlank()) {
            return value;
        }
        try {
            workflowEngine.parse(text);
        } catch (WorkflowException ex) {
            String detail = ex.getMessage() != null ? ex.getMessage() : "Failed to parse BPMN XML";
            throw new IllegalArgumentException("Invalid bpmnXml: " + detail, ex);
        }
        return value;
    }

    private static Long integer(String name, Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw instanceof CharSequence text) {
            String trimmed = text.toString().trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            try {
                return Long.parseLong(trimmed);
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException(name + " must be an integer", ex);
            }
        }
        throw new IllegalArgumentException(name + " must be an integer");
    }

    private static DataRecord storeText(DataRecord value, String original, String stored) {
        if (stored.equals(original)) {
            return value;
        }
        return DataRecord.single(value.schema(), Map.of("value", stored));
    }

    private static Object rawValue(DataRecord value) {
        if (value == null || value.rowCount() == 0) {
            return null;
        }
        return value.firstRow().get("value");
    }
}
