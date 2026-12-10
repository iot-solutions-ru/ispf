package com.ispf.server.plugin.blueprint;

import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.expression.ExpressionEngine;
import com.ispf.plugin.blueprint.BlueprintAlertTemplate;
import com.ispf.plugin.blueprint.BlueprintBindingRule;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintReevaluation;
import com.ispf.plugin.blueprint.BlueprintSqlBindingTemplate;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.plugin.blueprint.BlueprintVariableDefinition;
import com.ispf.plugin.blueprint.MixinReevaluationTrigger;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.plugin.blueprint.dto.BlueprintDto;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class BlueprintSaveValidatorTest {

    private static final String SOURCE = "root.platform.data-sources.kit-ds";

    @Mock
    private ObjectManager objectManager;
    @Mock
    private TenantLocalDataAccessGuard tenantLocalDataAccessGuard;

    private BlueprintSaveValidator validator;

    @BeforeEach
    void setUp() {
        ObjectTree tree = new ObjectTree();
        tree.register(new PlatformObject("kit-ds", SOURCE, ObjectType.DATA_SOURCE, "kit-ds", "", null));
        lenient().when(objectManager.tree()).thenReturn(tree);
        validator = new BlueprintSaveValidator(
                new ExpressionEngine(),
                new FunctionScriptValidator(new ObjectMapper()),
                objectManager,
                tenantLocalDataAccessGuard,
                null
        );
    }

    @Test
    void unreadableOrNonBooleanSuitabilityIsRejected() {
        assertEquals("Invalid expression: {", message(mixin().suitability("{")));
        assertEquals("Invalid expression: nope +", message(mixin().suitability("nope +")));
        assertThrows(RuntimeException.class, () -> validator.validate(mixin().suitability("1")));
        assertThrows(RuntimeException.class, () -> validator.validate(mixin().suitability("1 / 0")));
        assertDoesNotThrow(() -> validator.validate(mixin().suitability("false")));
        assertDoesNotThrow(() -> validator.validate(mixin().suitability("")));
    }

    @Test
    void negativeRetentionIsRejected() {
        BlueprintDefinition negative = mixin().variable(-3);
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(negative)
        );
        assertEquals("historyRetentionDays must not be negative", exception.getMessage());
        assertDoesNotThrow(() -> validator.validate(mixin().variable(0)));
        assertDoesNotThrow(() -> validator.validate(mixin().variable(null)));
    }

    @Test
    void emptyReevaluationTriggersAreRejected() {
        IllegalArgumentException empty = assertThrows(
                IllegalArgumentException.class,
                () -> new BlueprintDto.BlueprintReevaluationDto(true, List.of()).toModel()
        );
        assertEquals("Reevaluation triggers are required when reevaluation is enabled", empty.getMessage());
        assertDoesNotThrow(() -> new BlueprintDto.BlueprintReevaluationDto(true, List.of("OBJECT_CREATED")).toModel());
        assertThrows(
                IllegalArgumentException.class,
                () -> new BlueprintDto.BlueprintReevaluationDto(true, List.of("NO_SUCH")).toModel()
        );
        assertDoesNotThrow(() -> validator.validate(mixin().build()));
        IllegalArgumentException raw = assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(mixin().parameters(Map.of(
                        BlueprintReevaluation.PARAM_ENABLED, "true"
                )))
        );
        assertEquals("Reevaluation triggers are required when reevaluation is enabled", raw.getMessage());
        assertEquals(
                "Reevaluation triggers are required when reevaluation is enabled",
                message(mixin().parameters(Map.of(
                        BlueprintReevaluation.PARAM_ENABLED, "true",
                        BlueprintReevaluation.PARAM_TRIGGERS, ","
                )))
        );
        assertEquals(
                "Reevaluation triggers are required when reevaluation is enabled",
                message(mixin().parameters(Map.of(
                        BlueprintReevaluation.PARAM_ENABLED, "true",
                        BlueprintReevaluation.PARAM_TRIGGERS, "NO_SUCH"
                )))
        );
        assertDoesNotThrow(() -> validator.validate(mixin().parameters(Map.of(
                BlueprintReevaluation.PARAM_ENABLED, "true",
                BlueprintReevaluation.PARAM_TRIGGERS, MixinReevaluationTrigger.OBJECT_CREATED.name()
        ))));
        assertDoesNotThrow(() -> validator.validate(mixin().parameters(Map.of(
                BlueprintReevaluation.PARAM_ENABLED, "true",
                BlueprintReevaluation.PARAM_TRIGGERS, "OBJECT_CREATED,NO_SUCH"
        ))));
    }

    @Test
    void unreadableFunctionBodyIsRejected() {
        IllegalArgumentException expression = assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(mixin().function("badExpr", "expression", "1 +"))
        );
        assertEquals(true, expression.getMessage().startsWith("Function badExpr:"));
        IllegalArgumentException script = assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(mixin().function("badScript", "script", "{"))
        );
        assertEquals(true, script.getMessage().startsWith("Function badScript:"));
        assertDoesNotThrow(() -> validator.validate(mixin().function("blank", "script", "")));
        assertDoesNotThrow(() -> validator.validate(mixin().function("ok", "expression", "false")));
        assertDoesNotThrow(() -> validator.validate(mixin().function("okJava", "java", "{")));
        IllegalArgumentException pulse = assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(mixin().function("badPulse", "pulse", "{"))
        );
        assertEquals(true, pulse.getMessage().startsWith("Function badPulse:"));
        assertDoesNotThrow(() -> validator.validate(mixin().function(
                "okPulse", "pulse", "{\"variable\":\"cmd\"}"
        )));
        IllegalArgumentException query = assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(mixin().function("badQuery", "object-query", "{"))
        );
        assertEquals(true, query.getMessage().startsWith("Function badQuery:"));
        IllegalArgumentException missingFrom = assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(mixin().function("badQuery", "object-query", "{\"from\":{}}"))
        );
        assertEquals(true, missingFrom.getMessage().contains("from.sourcePathPattern is required"));
        assertDoesNotThrow(() -> validator.validate(mixin().function(
                "okQuery",
                "object-query",
                "{\"from\":{\"sourcePathPattern\":\"root.platform.devices.*\"}}"
        )));
        IllegalArgumentException unknown = assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(mixin().function("badType", "nope", "1"))
        );
        assertEquals(true, unknown.getMessage().contains("Unknown source type: nope"));
    }

    @Test
    void unreadableAlertTemplateIsRejected() {
        assertThrows(RuntimeException.class, () -> validator.validate(instance().alert("{", "")));
        assertThrows(RuntimeException.class, () -> validator.validate(instance().alert("false", "{")));
        assertDoesNotThrow(() -> validator.validate(instance().alert("false", "")));
        IllegalArgumentException blank = assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(instance().alert("", ""))
        );
        assertEquals("conditionExpr is required", blank.getMessage());
    }

    @Test
    void unchangedStoredFieldDoesNotBlockAnotherEdit() {
        BlueprintDefinition stored = mixin().suitability("{");
        BlueprintDefinition renamed = new BlueprintDefinition(
                stored.id(),
                stored.name(),
                "renamed",
                stored.type(),
                stored.targetObjectType(),
                stored.suitabilityExpression(),
                stored.variables(),
                stored.events(),
                stored.functions(),
                stored.bindingRules(),
                stored.sqlBindings(),
                stored.alertRules(),
                stored.parameters(),
                stored.createdAt(),
                Instant.now()
        );
        assertDoesNotThrow(() -> validator.validate(renamed, stored));
        assertThrows(RuntimeException.class, () -> validator.validate(mixin().suitability("nope +"), stored));
    }

    @Test
    void invalidSqlTemplateIsRejected() {
        IllegalArgumentException query = assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(instance().sql("not a select", SOURCE, "value"))
        );
        assertEquals("Binding query must start with SELECT or WITH", query.getMessage());
        IllegalArgumentException missing = assertThrows(
                IllegalArgumentException.class,
                () -> validator.validate(instance().sql("SELECT 1 AS value", "root.platform.data-sources.missing", "NO_SUCH"))
        );
        assertEquals("Unknown data source: root.platform.data-sources.missing", missing.getMessage());
        assertDoesNotThrow(() -> validator.validate(instance().sql("SELECT 1 AS value", SOURCE, "value")));
    }

    @Test
    void unreadableBindingExpressionIsRejected() {
        assertThrows(RuntimeException.class, () -> validator.validate(instance().binding("1 +")));
        assertDoesNotThrow(() -> validator.validate(instance().binding("1")));
    }

    private String message(BlueprintDefinition model) {
        RuntimeException exception = assertThrows(RuntimeException.class, () -> validator.validate(model));
        return exception.getMessage();
    }

    private static Draft mixin() {
        return new Draft(BlueprintType.MIXIN);
    }

    private static Draft instance() {
        return new Draft(BlueprintType.INSTANCE);
    }

    private static final class Draft {
        private final BlueprintType type;
        private String suitability = "false";
        private List<BlueprintVariableDefinition> variables = List.of();
        private List<FunctionDescriptor> functions = List.of();
        private List<BlueprintBindingRule> bindings = List.of();
        private List<BlueprintSqlBindingTemplate> sql = List.of();
        private List<BlueprintAlertTemplate> alerts = List.of();
        private Map<String, String> parameters = Map.of();

        private Draft(BlueprintType type) {
            this.type = type;
        }

        private BlueprintDefinition suitability(String expression) {
            this.suitability = expression;
            return build();
        }

        private BlueprintDefinition variable(Integer days) {
            this.variables = List.of(new BlueprintVariableDefinition(
                    "temp", "", "default", null, true, true, null, false, days
            ));
            return build();
        }

        private BlueprintDefinition function(String name, String sourceType, String body) {
            this.functions = List.of(new FunctionDescriptor(
                    name, "", null, null, sourceType, body, null, null
            ));
            return build();
        }

        private BlueprintDefinition binding(String expression) {
            this.bindings = List.of(BlueprintBindingRule.of("b1", "temp", expression));
            return build();
        }

        private BlueprintDefinition sql(String query, String source, String valueField) {
            this.sql = List.of(new BlueprintSqlBindingTemplate("temp", query, source, 60000L, valueField));
            return build();
        }

        private BlueprintDefinition alert(String condition, String triggerMessage) {
            this.alerts = List.of(new BlueprintAlertTemplate(
                    "a1",
                    "temp",
                    condition,
                    "kitEvent",
                    null,
                    false,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    triggerMessage,
                    null
            ));
            return build();
        }

        private BlueprintDefinition parameters(Map<String, String> parameters) {
            this.parameters = parameters;
            return build();
        }

        private BlueprintDefinition build() {
            Instant now = Instant.now();
            return new BlueprintDefinition(
                    "id",
                    "kit",
                    "",
                    type,
                    ObjectType.DEVICE,
                    suitability,
                    variables,
                    List.of(),
                    functions,
                    bindings,
                    sql,
                    alerts,
                    parameters,
                    now,
                    now
            );
        }
    }
}
