package com.ispf.server.binding;

import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class SqlBindingObjectServiceUnknownRefreshTest {

    private final ObjectManager objectManager = mock(ObjectManager.class);
    private final SqlBindingObjectService service = new SqlBindingObjectService(
            objectManager, null, null, null, null);

    @Test
    void unknownRefreshIsRejectedBeforeWrite() {
        IllegalArgumentException unknown = assertThrows(
                IllegalArgumentException.class,
                () -> service.create(definition("NO_SUCH"))
        );
        IllegalArgumentException manual = assertThrows(
                IllegalArgumentException.class,
                () -> service.create(definition("MANUAL"))
        );

        assertEquals(
                "SQL binding refresh must be manual, on_schedule, on_event, or on_function_success",
                unknown.getMessage()
        );
        assertEquals(unknown.getMessage(), manual.getMessage());
        assertEquals("on_schedule", SqlBindingObjectService.normalizeRefreshMode("interval"));
        verifyNoInteractions(objectManager);
    }

    private static SqlBindingObjectService.BindingDefinition definition(String refresh) {
        return new SqlBindingObjectService.BindingDefinition(
                "root.platform.bindings.refresh-proof",
                "refresh-proof",
                "",
                "value",
                "",
                "SELECT 1 AS value",
                "value",
                refresh,
                30_000L,
                "",
                "",
                false,
                null
        );
    }
}
