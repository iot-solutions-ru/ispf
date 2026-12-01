package com.ispf.server.eventfilter;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventFilterObjectServiceNegativeWindowTest {

    @Mock
    private ObjectManager objectManager;

    @Mock
    private SystemObjectStructureService structureService;

    @Mock
    private EventFilterMatcher eventFilterMatcher;

    @Mock
    private PlatformObject filter;

    @Test
    void negativeWindowVariableIsRejected() {
        when(filter.type()).thenReturn(ObjectType.EVENT_FILTER);

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().validateExternalTimeWindow(filter, "timeWindowMs", window(-3))
        );

        assertEquals("timeWindowMs must not be negative", exception.getMessage());
    }

    @Test
    void zeroWindowVariableStaysAllowed() {
        when(filter.type()).thenReturn(ObjectType.EVENT_FILTER);

        assertDoesNotThrow(() -> service().validateExternalTimeWindow(filter, "timeWindowMs", window(0)));
    }

    @Test
    void negativeWindowIsRejectedBeforeSave() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().upsert(definition(-10))
        );

        assertEquals("timeWindowMs must not be negative", exception.getMessage());
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
        verify(objectManager, never()).setVariableValue(any(), any(), any());
    }

    private EventFilterObjectService service() {
        return new EventFilterObjectService(objectManager, structureService, eventFilterMatcher);
    }

    private static EventFilterDefinition definition(long timeWindowMs) {
        return new EventFilterDefinition(
                "",
                "wave-filter",
                "Wave",
                "proof",
                "*",
                "root.platform.**",
                0L,
                100L,
                timeWindowMs,
                "",
                false
        );
    }

    private static DataRecord window(int value) {
        DataSchema schema = DataSchema.builder("timeWindowMs")
                .field("value", FieldType.INTEGER)
                .build();
        return DataRecord.single(schema, Map.of("value", value));
    }
}
