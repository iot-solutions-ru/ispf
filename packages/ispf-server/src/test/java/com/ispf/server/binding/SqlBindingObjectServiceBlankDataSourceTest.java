package com.ispf.server.binding;

import com.ispf.core.object.ObjectTree;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SqlBindingObjectServiceBlankDataSourceTest {

    private final ObjectManager objectManager = mock(ObjectManager.class);
    private final SqlBindingObjectService service = new SqlBindingObjectService(
            objectManager, null, null, null, null);

    @Test
    void blankDataSourceIsRejectedBeforeWrite() {
        IllegalArgumentException blank = assertThrows(
                IllegalArgumentException.class,
                () -> service.create(definition(" "))
        );

        assertEquals(
                "dataSourcePath is required — set root.platform.data-sources.* on the object",
                blank.getMessage()
        );
        verifyNoInteractions(objectManager);
    }

    @Test
    void missingDataSourceIsRejectedBeforeWrite() {
        when(objectManager.tree()).thenReturn(new ObjectTree());

        IllegalArgumentException missing = assertThrows(
                IllegalArgumentException.class,
                () -> service.create(definition("root.platform.data-sources.ds-missing"))
        );

        assertEquals("Unknown data source: root.platform.data-sources.ds-missing", missing.getMessage());
    }

    private static SqlBindingObjectService.BindingDefinition definition(String dataSourcePath) {
        return new SqlBindingObjectService.BindingDefinition(
                "root.platform.bindings.ds-proof",
                "ds-proof",
                "",
                "value",
                dataSourcePath,
                "SELECT 1 AS value",
                "value",
                "manual",
                30_000L,
                "",
                "",
                false,
                null
        );
    }
}
