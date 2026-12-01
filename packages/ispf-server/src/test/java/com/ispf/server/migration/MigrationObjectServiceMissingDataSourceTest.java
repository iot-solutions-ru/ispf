package com.ispf.server.migration;

import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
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
    void rejectsMissingDataSourceAfterTenantCheck() {
        TenantLocalDataAccessGuard guard = guardReturningInput();
        when(objectManager.tree()).thenReturn(new ObjectTree());
        MigrationObjectService service = new MigrationObjectService(objectManager, null, null, guard, null);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service.create(
                        "mg-proof",
                        "1.0.0",
                        "root.platform.data-sources.ds-missing",
                        "SELECT 1 AS value"
                )
        );

        assertEquals("Unknown data source: root.platform.data-sources.ds-missing", error.getMessage());
        InOrder order = inOrder(guard, objectManager);
        order.verify(guard).requireAllowedDataSourceLookupPath("root.platform.data-sources.ds-missing");
        order.verify(objectManager).tree();
    }

    @Test
    void rejectsWrongType() {
        ObjectTree tree = new ObjectTree();
        tree.register(new PlatformObject(
                "report-1",
                "root.platform.data-sources.ds-proof",
                ObjectType.REPORT,
                "not a source",
                "",
                null
        ));
        when(objectManager.tree()).thenReturn(tree);
        MigrationObjectService service = new MigrationObjectService(
                objectManager, null, null, guardReturningInput(), null);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service.requireExistingDataSource("root.platform.data-sources.ds-proof")
        );

        assertEquals("Not a data source object: root.platform.data-sources.ds-proof", error.getMessage());
    }

    @Test
    void existingSourceIsStoredTrimmed() {
        ObjectTree tree = new ObjectTree();
        tree.register(new PlatformObject(
                "ds-1",
                "root.platform.data-sources.ds-proof",
                ObjectType.DATA_SOURCE,
                "ds-proof",
                "",
                null
        ));
        when(objectManager.tree()).thenReturn(tree);
        MigrationObjectService service = new MigrationObjectService(
                objectManager, null, null, guardReturningInput(), null);

        assertEquals(
                "root.platform.data-sources.ds-proof",
                service.requireExistingDataSource(" root.platform.data-sources.ds-proof ")
        );
    }

    @Test
    void bundleNodeIsNotWrittenWhenDataSourceIsMissing() {
        TenantLocalDataAccessGuard guard = guardReturningInput();
        when(objectManager.tree()).thenReturn(new ObjectTree());
        MigrationObjectService service = new MigrationObjectService(objectManager, null, null, guard, null);

        assertThrows(
                IllegalArgumentException.class,
                () -> service.recordBundleMigrationNode(new MigrationObjectService.MigrationDefinition(
                        "",
                        "mg-proof",
                        "1.0.0",
                        "root.platform.data-sources.ds-missing",
                        "SELECT 1 AS value"
                ))
        );
        verify(objectManager, never()).create(anyString(), anyString(), any(), anyString(), anyString(), any());
    }

    private static TenantLocalDataAccessGuard guardReturningInput() {
        TenantLocalDataAccessGuard guard = mock(TenantLocalDataAccessGuard.class);
        when(guard.requireAllowedDataSourceLookupPath(anyString()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        return guard;
    }
}
