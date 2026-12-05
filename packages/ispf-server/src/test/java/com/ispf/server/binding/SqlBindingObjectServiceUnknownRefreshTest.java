package com.ispf.server.binding;

import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectManager;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
        assertEquals(unknown.getMessage(), SqlBindingObjectService.refreshModeRejection("NO_SUCH"));
        assertEquals(unknown.getMessage(), SqlBindingObjectService.refreshModeRejection("MANUAL"));
        assertEquals(unknown.getMessage(), SqlBindingObjectService.refreshModeRejection(" manual "));
        assertEquals(unknown.getMessage(), SqlBindingObjectService.refreshModeRejection("foo"));
        verifyNoInteractions(objectManager);
    }

    @Test
    void acceptedRefreshModesAreTheSaveAllowList() {
        assertEquals(
                List.of("manual", "on_schedule", "on_event", "on_function_success", "interval"),
                SqlBindingObjectService.acceptedRefreshModes()
        );
        for (String mode : SqlBindingObjectService.acceptedRefreshModes()) {
            assertNull(SqlBindingObjectService.refreshModeRejection(mode));
            assertDoesNotThrow(() -> SqlBindingObjectService.requireRefreshMode(mode));
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "manual", "on_schedule", "on_event", "on_function_success", "interval"})
    void acceptedRefreshPassesSaveCheck(String refresh) {
        assertDoesNotThrow(() -> SqlBindingObjectService.requireRefreshMode(refresh));
        assertNull(SqlBindingObjectService.refreshModeRejection(refresh));
    }

    @Test
    void intervalAliasReadsAsSchedule() {
        assertEquals("on_schedule", SqlBindingObjectService.normalizeRefreshMode("interval"));
        assertEquals("on_schedule", SqlBindingObjectService.normalizeRefreshMode("NO_SUCH"));
    }

    @Test
    void bundleBindingRefreshModeMatchesDeploy() {
        assertEquals("manual", SqlBindingObjectService.bundleRefreshArgument(null));
        assertEquals("", SqlBindingObjectService.bundleRefreshArgument(""));
        assertEquals("  ", SqlBindingObjectService.bundleRefreshArgument("  "));
        assertEquals("manual", SqlBindingObjectService.bundleRefreshArgument("manual"));

        assertEquals("manual", SqlBindingObjectService.bundleBindingRefreshMode(null));
        assertEquals("manual", SqlBindingObjectService.bundleBindingRefreshMode("manual"));
        assertEquals("on_schedule", SqlBindingObjectService.bundleBindingRefreshMode(""));
        assertEquals("on_schedule", SqlBindingObjectService.bundleBindingRefreshMode("  "));
        assertEquals("on_schedule", SqlBindingObjectService.bundleBindingRefreshMode("on_schedule"));
        assertEquals("on_schedule", SqlBindingObjectService.normalizeRefreshMode(null));
        assertEquals("on_schedule", SqlBindingObjectService.normalizeRefreshMode(""));
        assertEquals("on_schedule", SqlBindingObjectService.normalizeRefreshMode("  "));
        // Save accepts only the exact token. Other casings are not stored as manual.
        assertEquals("on_schedule", SqlBindingObjectService.bundleBindingRefreshMode("MANUAL"));
        assertEquals("on_schedule", SqlBindingObjectService.bundleBindingRefreshMode("Manual"));
    }

    @Test
    void updateRejectsUnknownRefresh() {
        PlatformObject node = mock(PlatformObject.class);
        when(node.type()).thenReturn(ObjectType.BINDING);
        when(objectManager.require("root.platform.bindings.refresh-proof")).thenReturn(node);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service.update("root.platform.bindings.refresh-proof", definition("NO_SUCH"))
        );

        assertEquals(
                "SQL binding refresh must be manual, on_schedule, on_event, or on_function_success",
                error.getMessage()
        );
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
