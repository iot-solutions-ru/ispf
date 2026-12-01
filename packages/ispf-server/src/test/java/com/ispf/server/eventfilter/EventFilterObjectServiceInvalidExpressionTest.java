package com.ispf.server.eventfilter;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.expression.ExpressionException;
import com.ispf.server.eventfilter.EventFilterObjectService.EventFilterDefinition;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventFilterObjectServiceInvalidExpressionTest {

    @Mock
    private ObjectManager objectManager;

    @Mock
    private SystemObjectStructureService structureService;

    @Mock
    private EventFilterMatcher eventFilterMatcher;

    @Mock
    private PlatformObject filter;

    @Test
    void unreadableVariableExpressionIsRejected() {
        when(filter.type()).thenReturn(ObjectType.EVENT_FILTER);
        doThrow(new ExpressionException("Invalid expression: 1 +"))
                .when(eventFilterMatcher)
                .validateExpression("1 +");

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().validateExternalExpression(filter, "filterExpression", text("1 +"))
        );

        assertEquals("filterExpression: Invalid expression: 1 +", exception.getMessage());
        verify(objectManager, never()).setVariableValue(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()
        );
    }

    @Test
    void blankVariableExpressionStaysAllowed() {
        when(filter.type()).thenReturn(ObjectType.EVENT_FILTER);

        assertDoesNotThrow(() -> service().validateExternalExpression(filter, "filterExpression", text("")));

        verify(eventFilterMatcher).validateExpression("");
    }

    @Test
    void unreadableExpressionIsRejectedBeforeSave() {
        doThrow(new ExpressionException("Invalid expression: 1 +"))
                .when(eventFilterMatcher)
                .validateExpression("1 +");

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().upsert(definition("1 +"))
        );

        assertEquals("filterExpression: Invalid expression: 1 +", exception.getMessage());
        verify(eventFilterMatcher).validateExpression("1 +");
        verify(objectManager, never()).create(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(objectManager, never()).setVariableValue(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    private EventFilterObjectService service() {
        return new EventFilterObjectService(objectManager, structureService, eventFilterMatcher);
    }

    private static EventFilterDefinition definition(String filterExpression) {
        return new EventFilterDefinition(
                "",
                "expr-proof",
                "Expr",
                "",
                "*",
                "root.platform.**",
                0L,
                100L,
                0L,
                filterExpression,
                false
        );
    }

    private static DataRecord text(String value) {
        DataSchema schema = DataSchema.builder("filterExpression")
                .field("value", FieldType.STRING)
                .build();
        return DataRecord.single(schema, Map.of("value", value));
    }
}
