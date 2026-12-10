package com.ispf.server.plugin.blueprint;

import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.expression.BindingExpressionValidator;
import com.ispf.expression.ExpressionEngine;
import com.ispf.plugin.blueprint.BlueprintAlertTemplate;
import com.ispf.plugin.blueprint.BlueprintBindingRule;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintReevaluation;
import com.ispf.plugin.blueprint.BlueprintSqlBindingTemplate;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.plugin.blueprint.BlueprintVariableDefinition;
import com.ispf.server.application.data.ApplicationSchemaSupport;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.expression.ExpressionFormalVerificationService;
import com.ispf.server.function.FunctionExpressionBody;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Checks a blueprint before it is stored. The messages match object save for the same field.
 */
@Component
public class BlueprintSaveValidator {

    private final ExpressionEngine expressionEngine;
    private final FunctionScriptValidator scriptValidator;
    private final ObjectManager objectManager;
    private final TenantLocalDataAccessGuard tenantLocalDataAccessGuard;
    private final ExpressionFormalVerificationService formalVerificationService;

    public BlueprintSaveValidator(
            ExpressionEngine expressionEngine,
            FunctionScriptValidator scriptValidator,
            ObjectManager objectManager,
            TenantLocalDataAccessGuard tenantLocalDataAccessGuard,
            ExpressionFormalVerificationService formalVerificationService
    ) {
        this.expressionEngine = expressionEngine;
        this.scriptValidator = scriptValidator;
        this.objectManager = objectManager;
        this.tenantLocalDataAccessGuard = tenantLocalDataAccessGuard;
        this.formalVerificationService = formalVerificationService;
    }

    public void validate(BlueprintDefinition model) {
        if (model == null) {
            return;
        }
        requireSuitability(model.suitabilityExpression());
        requireRetention(model.variables());
        requireReevaluationParameters(model);
        requireFunctions(model.functions());
        requireBindings(model.bindingRules());
        if (model.type() != BlueprintType.MIXIN) {
            requireSqlBindings(model.sqlBindings());
            requireAlerts(model.alertRules());
        }
    }

    private void requireSuitability(String expression) {
        if (expression == null || expression.isBlank()) {
            return;
        }
        expressionEngine.requireBooleanExpression(expression, "Suitability expression");
    }

    private static void requireRetention(List<BlueprintVariableDefinition> variables) {
        if (variables == null) {
            return;
        }
        for (BlueprintVariableDefinition variable : variables) {
            if (variable == null || variable.historyRetentionDays() == null) {
                continue;
            }
            if (variable.historyRetentionDays() < 0) {
                throw new IllegalArgumentException("historyRetentionDays must not be negative");
            }
        }
    }

    /**
     * A raw parameter map can enable reevaluation without the DTO. An empty trigger list is rejected
     * here. Reading an already stored empty list still uses the historical default.
     */
    private static void requireReevaluationParameters(BlueprintDefinition model) {
        if (model.parameters() == null) {
            return;
        }
        String enabled = model.parameters().get(BlueprintReevaluation.PARAM_ENABLED);
        if (!"true".equalsIgnoreCase(enabled)) {
            return;
        }
        String triggers = model.parameters().get(BlueprintReevaluation.PARAM_TRIGGERS);
        if (triggers == null || triggers.isBlank()) {
            throw new IllegalArgumentException(
                    "Reevaluation triggers are required when reevaluation is enabled"
            );
        }
    }

    private void requireFunctions(List<FunctionDescriptor> functions) {
        if (functions == null) {
            return;
        }
        for (FunctionDescriptor function : functions) {
            if (function == null || function.sourceType() == null) {
                continue;
            }
            String sourceType = function.sourceType().trim();
            try {
                if ("expression".equalsIgnoreCase(sourceType)) {
                    FunctionExpressionBody body = FunctionExpressionBody.parse(function.sourceBody());
                    BindingExpressionValidator.validateOrThrow(body.expression());
                } else if (function.hasScriptBody()) {
                    scriptValidator.validate(function.sourceBody());
                }
            } catch (RuntimeException ex) {
                String name = function.name() != null ? function.name() : "";
                throw new IllegalArgumentException("Function " + name + ": " + ex.getMessage(), ex);
            }
        }
    }

    private void requireBindings(List<BlueprintBindingRule> bindings) {
        if (bindings == null) {
            return;
        }
        for (BlueprintBindingRule rule : bindings) {
            if (rule == null) {
                continue;
            }
            if (rule.kind() != null && "historian".equalsIgnoreCase(rule.kind().trim())) {
                continue;
            }
            BindingExpressionValidator.validateOrThrow(rule.expression());
        }
    }

    private void requireSqlBindings(List<BlueprintSqlBindingTemplate> templates) {
        if (templates == null) {
            return;
        }
        for (BlueprintSqlBindingTemplate template : templates) {
            if (template == null) {
                continue;
            }
            ApplicationSchemaSupport.validateSelectQuery(template.query(), "Binding query");
            requireDataSource(template.dataSourcePath());
            if (template.valueField() != null && template.valueField().isBlank()) {
                throw new IllegalArgumentException("valueField must not be blank");
            }
        }
    }

    private void requireDataSource(String dataSourcePath) {
        if (dataSourcePath == null || dataSourcePath.isBlank()) {
            throw new IllegalArgumentException(
                    "dataSourcePath is required — set root.platform.data-sources.* on the object"
            );
        }
        String trimmed = dataSourcePath.trim();
        tenantLocalDataAccessGuard.requireAllowedDataSourcePath(trimmed);
        PlatformObject source = objectManager.tree().findByPath(trimmed)
                .orElseThrow(() -> new IllegalArgumentException("Unknown data source: " + trimmed));
        if (source.type() != ObjectType.DATA_SOURCE) {
            throw new IllegalArgumentException("Not a data source object: " + trimmed);
        }
    }

    private void requireAlerts(List<BlueprintAlertTemplate> alerts) {
        if (alerts == null) {
            return;
        }
        for (BlueprintAlertTemplate alert : alerts) {
            if (alert == null) {
                continue;
            }
            String condition = alert.conditionExpr();
            if (condition == null || condition.isBlank()) {
                throw new IllegalArgumentException("conditionExpr is required when anomalyModelId is empty");
            }
            expressionEngine.requireBooleanExpression(condition, "Alert condition");
            if (formalVerificationService != null) {
                formalVerificationService.requireSafeConditionForApply(condition);
            }
            String triggerMessage = alert.triggerMessage();
            if (triggerMessage != null && !triggerMessage.isBlank()) {
                expressionEngine.validateCelCompile(triggerMessage);
            }
        }
    }
}
