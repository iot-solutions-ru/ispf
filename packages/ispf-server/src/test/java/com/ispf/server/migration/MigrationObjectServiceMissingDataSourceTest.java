package com.ispf.server.migration;

import com.ispf.core.object.ObjectTree;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MigrationObjectServiceMissingDataSourceTest {

    private final ObjectManager objectManager = mock(ObjectManager.class);

    @Test
    void rejectsBlankDataSourceBeforeWrite() {
        MigrationObjectService service = new MigrationObjectService(objectManager, null, null, null, null);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service.create("mg-proof", "1.0.0", " ", "SELECT 1 AS value")
        );

        assertEquals(
                "dataSourcePath is required — set root.platform.data-sources.* on the object",
                error.getMessage()
        );
        verifyNoInteractions(objectManager);
    }

    @Test
    void rejectsMissingDataSourceBeforeWrite() {
        when(objectManager.tree()).thenReturn(new ObjectTree());
        MigrationObjectService service = new MigrationObjectService(objectManager, null, null, null, null);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service.create(
                        "mg-proof",
                        "1.0.0",
                        "root.platform.data-sources.ds-missing",
                        "SELECT 1 AS value"
                )
        );

        assertEquals(
                "Unknown data source: root.platform.data-sources.ds-missing",
                error.getMessage()
        );
    }
}
