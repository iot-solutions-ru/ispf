package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.expression.ExpressionEngine;
import com.ispf.expression.ExpressionException;
import com.ispf.server.expression.ExpressionFormalVerificationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ObjectVariableServiceAlertConditionTest {

    @Mock
    private PlatformObject alert;

    @Mock
    private ExpressionEngine expressionEngine;

    @Mock
    private ExpressionFormalVerificationService formalVerificationService;

    @Test
    void unreadableConditionIsRejected() {
        when(alert.type()).thenReturn(ObjectType.ALERT);
        when(alert.getVariable("anomalyModelId")).thenReturn(Optional.empty());
        doThrow(new ExpressionException("Invalid expression: {"))
                .when(expressionEngine).requireBooleanAlertCondition("{");

        ExpressionException rejected = assertThrows(
                ExpressionException.class,
                () -> service().validateExternalAlertVariable(alert, "conditionExpr", text("{"))
        );

        assertEquals("Invalid expression: {", rejected.getMessage());
        verify(formalVerificationService, never()).requireSafeConditionForApply(any());
    }

    @Test
    void blankConditionIsRejectedWhenNoAnomalyModel() {
        when(alert.type()).thenReturn(ObjectType.ALERT);
        when(alert.getVariable("anomalyModelId")).thenReturn(Optional.empty());

        IllegalArgumentException rejected = assertThrows(
                IllegalArgumentException.class,
                () -> service().validateExternalAlertVariable(alert, "conditionExpr", text(" "))
        );

        assertEquals("conditionExpr is required when anomalyModelId is empty", rejected.getMessage());
        verify(expressionEngine, never()).requireBooleanAlertCondition(any());
    }

    @Test
    void readableConditionPassesTheSameChecksAsCreate() {
        when(alert.type()).thenReturn(ObjectType.ALERT);
        when(alert.getVariable("anomalyModelId")).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> service().validateExternalAlertVariable(alert, "conditionExpr", text("true")));

        verify(expressionEngine).requireBooleanAlertCondition("true");
        verify(formalVerificationService).requireSafeConditionForApply("true");
    }

    @Test
    void anomalyRuleKeepsConditionUnchecked() {
        Variable anomaly = org.mockito.Mockito.mock(Variable.class);
        when(anomaly.value()).thenReturn(Optional.of(text("model-1")));
        when(alert.type()).thenReturn(ObjectType.ALERT);
        when(alert.getVariable("anomalyModelId")).thenReturn(Optional.of(anomaly));

        assertDoesNotThrow(() -> service().validateExternalAlertVariable(alert, "conditionExpr", text("{")));

        verify(expressionEngine, never()).requireBooleanAlertCondition(any());
        verify(formalVerificationService, never()).requireSafeConditionForApply(any());
    }

    @Test
    void unreadableDeactivateIsRejected() {
        when(alert.type()).thenReturn(ObjectType.ALERT);
        doThrow(new ExpressionException("Invalid expression: {"))
                .when(expressionEngine).requireBooleanAlertDeactivate("{");

        ExpressionException rejected = assertThrows(
                ExpressionException.class,
                () -> service().validateExternalAlertVariable(alert, "deactivateExpr", text("{"))
        );

        assertEquals("Invalid expression: {", rejected.getMessage());
        verify(formalVerificationService, never()).requireSafeConditionForApply(any());
    }

    private ObjectVariableService service() {
        return new ObjectVariableService(
                null, null, null, null, null, null, null, null,
                expressionEngine, formalVerificationService
        );
    }

    private static DataRecord text(String value) {
        DataSchema schema = DataSchema.builder("conditionExpr")
                .field("value", FieldType.STRING)
                .build();
        return DataRecord.single(schema, Map.of("value", value));
    }
}
