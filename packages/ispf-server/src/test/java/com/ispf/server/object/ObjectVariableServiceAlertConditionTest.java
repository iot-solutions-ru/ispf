package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTree;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ObjectVariableServiceAlertConditionTest {

    private static final String ALERT = "root.platform.alert-rules.condition-proof";

    @Mock
    private ObjectManager objectManager;

    @Mock
    private ObjectTree objectTree;

    @Mock
    private PlatformObject alert;

    @Mock
    private ExpressionEngine expressionEngine;

    @Mock
    private ExpressionFormalVerificationService formalVerificationService;

    @Test
    void unreadableConditionIsRejectedBeforeSave() {
        when(objectManager.tree()).thenReturn(objectTree);
        when(objectTree.require(ALERT)).thenReturn(alert);
        when(alert.type()).thenReturn(ObjectType.ALERT);
        when(alert.getVariable("anomalyModelId")).thenReturn(Optional.empty());
        doThrow(new ExpressionException("Invalid expression: {"))
                .when(expressionEngine).requireBooleanAlertCondition("{");
        ObjectVariableService service = service();

        ExpressionException rejected = assertThrows(
                ExpressionException.class,
                () -> service.setVariableValue(ALERT, "conditionExpr", text("{"))
        );

        assertEquals("Invalid expression: {", rejected.getMessage());
        verify(alert, never()).setVariableValue(any(), any());
        verify(formalVerificationService, never()).requireSafeConditionForApply(any());
        verify(objectManager, never()).persistVariable(any(), any());
    }

    @Test
    void blankConditionIsRejectedWhenNoAnomalyModel() {
        when(objectManager.tree()).thenReturn(objectTree);
        when(objectTree.require(ALERT)).thenReturn(alert);
        when(alert.type()).thenReturn(ObjectType.ALERT);
        when(alert.getVariable("anomalyModelId")).thenReturn(Optional.empty());
        ObjectVariableService service = service();

        IllegalArgumentException rejected = assertThrows(
                IllegalArgumentException.class,
                () -> service.setVariableValue(ALERT, "conditionExpr", text(" "))
        );

        assertEquals("conditionExpr is required when anomalyModelId is empty", rejected.getMessage());
        verify(expressionEngine, never()).requireBooleanAlertCondition(any());
        verify(alert, never()).setVariableValue(any(), any());
    }

    @Test
    void readableConditionReachesTheSameChecksAsCreate() {
        when(objectManager.tree()).thenReturn(objectTree);
        when(objectTree.require(ALERT)).thenReturn(alert);
        when(alert.type()).thenReturn(ObjectType.ALERT);
        when(alert.getVariable(any())).thenReturn(Optional.empty());
        ObjectVariableService service = service();

        assertThrows(
                java.util.NoSuchElementException.class,
                () -> service.setVariableValue(ALERT, "conditionExpr", text("true"))
        );

        verify(expressionEngine).requireBooleanAlertCondition("true");
        verify(formalVerificationService).requireSafeConditionForApply("true");
        verify(alert).setVariableValue(org.mockito.ArgumentMatchers.eq("conditionExpr"), any());
    }

    @Test
    void anomalyRuleKeepsConditionUnchecked() {
        Variable anomaly = org.mockito.Mockito.mock(Variable.class);
        when(anomaly.value()).thenReturn(Optional.of(text("model-1")));
        when(objectManager.tree()).thenReturn(objectTree);
        when(objectTree.require(ALERT)).thenReturn(alert);
        when(alert.type()).thenReturn(ObjectType.ALERT);
        when(alert.getVariable("anomalyModelId")).thenReturn(Optional.of(anomaly));
        when(alert.getVariable("conditionExpr")).thenReturn(Optional.empty());
        ObjectVariableService service = service();

        assertThrows(
                java.util.NoSuchElementException.class,
                () -> service.setVariableValue(ALERT, "conditionExpr", text("{"))
        );

        verify(expressionEngine, never()).requireBooleanAlertCondition(any());
        verify(alert).setVariableValue(org.mockito.ArgumentMatchers.eq("conditionExpr"), any());
    }

    private ObjectVariableService service() {
        return new ObjectVariableService(
                objectManager, null, null, null, null, null, null, null,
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
