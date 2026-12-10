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
import java.util.Objects;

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
        validate(model, null);
    }

    /**
     * On update, a field that still equals the stored value is left alone. A stored blueprint can
     * keep a value this check would now reject, and a later edit of another field still saves.
     */
    public void validate(BlueprintDefinition model, BlueprintDefinition existing) {
        if (model == null) {
            return;
        }
        if (existing == null || !Objects.equals(model.suitabilityExpression(), existing.suitabilityExpression())) {
            requireSuitability(model.suitabilityExpression());
        }
        requireRetention(model.variables(), existing);
        if (!sameReevaluation(model, existing)) {
            requireReevaluationParameters(model);
        }
        requireFunctions(model.functions(), existing);
        requireBindings(model.bindingRules(), existing);
        if (model.type() != BlueprintType.MIXIN) {
            requireSqlBindings(model.sqlBindings(), existing);
            requireAlerts(model.alertRules(), existing);
        }
    }

    private static boolean sameReevaluation(BlueprintDefinition model, BlueprintDefinition existing) {
        if (existing == null) {
            return false;
        }
        return Objects.equals(parameter(model, BlueprintReevaluation.PARAM_ENABLED), parameter(existing, BlueprintReevaluation.PARAM_ENABLED))
                && Objects.equals(parameter(model, BlueprintReevaluation.PARAM_TRIGGERS), parameter(existing, BlueprintReevaluation.PARAM_TRIGGERS));
    }

    private static String parameter(BlueprintDefinition model, String name) {
        if (model.parameters() == null) {
            return null;
        }
        return model.parameters().get(name);
    }

    private void requireSuitability(String expression) {
        if (expression == null || expression.isBlank()) {
            return;
        }
        expressionEngine.requireBooleanExpression(expression, "Suitability expression");
    }

    private static void requireRetention(List<BlueprintVariableDefinition> variables, BlueprintDefinition existing) {
        if (variables == null) {
            return;
        }
        for (BlueprintVariableDefinition variable : variables) {
            if (variable == null || variable.historyRetentionDays() == null || sameRetention(variable, existing)) {
                continue;
            }
            if (variable.historyRetentionDays() < 0) {
                throw new IllegalArgumentException("historyRetentionDays must not be negative");
            }
        }
    }

    private static boolean sameRetention(BlueprintVariableDefinition variable, BlueprintDefinition existing) {
        if (existing == null || existing.variables() == null) {
            return false;
        }
        for (BlueprintVariableDefinition stored : existing.variables()) {
            if (stored != null
                    && Objects.equals(stored.name(), variable.name())
                    && Objects.equals(stored.historyRetentionDays(), variable.historyRetentionDays())) {
                return true;
            }
        }
        return false;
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

    private void requireFunctions(List<FunctionDescriptor> functions, BlueprintDefinition existing) {
        if (functions == null) {
            return;
        }
        for (FunctionDescriptor function : functions) {
            if (function == null || function.sourceType() == null || unchangedFunction(function, existing)) {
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

    private static boolean unchangedFunction(FunctionDescriptor function, BlueprintDefinition existing) {
        if (existing == null || existing.functions() == null) {
            return false;
        }
        for (FunctionDescriptor stored : existing.functions()) {
            if (stored != null
                    && Objects.equals(stored.name(), function.name())
                    && Objects.equals(stored.sourceType(), function.sourceType())
                    && Objects.equals(stored.sourceBody(), function.sourceBody())) {
                return true;
            }
        }
        return false;
    }

    private void requireBindings(List<BlueprintBindingRule> bindings, BlueprintDefinition existing) {
        if (bindings == null) {
            return;
        }
        for (BlueprintBindingRule rule : bindings) {
            if (rule == null || unchangedBinding(rule, existing)) {
                continue;
            }
            if (rule.kind() != null && "historian".equalsIgnoreCase(rule.kind().trim())) {
                continue;
            }
            BindingExpressionValidator.validateOrThrow(rule.expression());
        }
    }

    private static boolean unchangedBinding(BlueprintBindingRule rule, BlueprintDefinition existing) {
        if (existing == null || existing.bindingRules() == null) {
            return false;
        }
        for (BlueprintBindingRule stored : existing.bindingRules()) {
            if (stored != null
                    && Objects.equals(stored.id(), rule.id())
                    && Objects.equals(stored.expression(), rule.expression())
                    && Objects.equals(stored.kind(), rule.kind())) {
                return true;
            }
        }
        return false;
    }

    private void requireSqlBindings(List<BlueprintSqlBindingTemplate> templates, BlueprintDefinition existing) {
        if (templates == null) {
            return;
        }
        for (BlueprintSqlBindingTemplate template : templates) {
            if (template == null || unchangedSql(template, existing)) {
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

    private static boolean unchangedSql(BlueprintSqlBindingTemplate template, BlueprintDefinition existing) {
        if (existing == null || existing.sqlBindings() == null) {
            return false;
        }
        for (BlueprintSqlBindingTemplate stored : existing.sqlBindings()) {
            if (Objects.equals(stored, template)) {
                return true;
            }
        }
        return false;
    }

    private void requireAlerts(List<BlueprintAlertTemplate> alerts, BlueprintDefinition existing) {
        if (alerts == null) {
            return;
        }
        for (BlueprintAlertTemplate alert : alerts) {
            if (alert == null) {
                continue;
            }
            BlueprintAlertTemplate stored = storedAlert(alert, existing);
            boolean sameCondition = stored != null && Objects.equals(alert.conditionExpr(), stored.conditionExpr());
            boolean sameTrigger = stored != null && Objects.equals(alert.triggerMessage(), stored.triggerMessage());
            if (!sameCondition) {
                String condition = alert.conditionExpr();
                if (condition == null || condition.isBlank()) {
                    throw new IllegalArgumentException("conditionExpr is required");
                }
                expressionEngine.requireBooleanExpression(condition, "Alert condition");
                if (formalVerificationService != null) {
                    formalVerificationService.requireSafeConditionForApply(condition);
                }
            }
            if (!sameTrigger) {
                String triggerMessage = alert.triggerMessage();
                if (triggerMessage != null && !triggerMessage.isBlank()) {
                    expressionEngine.validateCelCompile(triggerMessage);
                }
            }
        }
    }

    private static BlueprintAlertTemplate storedAlert(BlueprintAlertTemplate alert, BlueprintDefinition existing) {
        if (existing == null || existing.alertRules() == null) {
            return null;
        }
        for (BlueprintAlertTemplate stored : existing.alertRules()) {
            if (stored != null && Objects.equals(stored.name(), alert.name())) {
                return stored;
            }
        }
        return null;
    }
}
