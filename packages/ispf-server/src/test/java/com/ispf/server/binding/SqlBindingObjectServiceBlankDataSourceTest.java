package com.ispf.server.binding;

import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SqlBindingObjectServiceBlankDataSourceTest {

    private final ObjectManager objectManager = mock(ObjectManager.class);

    @Test
    void blankDataSourceIsRejectedBeforeWrite() {
        SqlBindingObjectService service = new SqlBindingObjectService(
                objectManager, null, null, null, null);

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
    void missingDataSourceIsRejectedAfterTenantCheck() {
        TenantLocalDataAccessGuard guard = guardReturningInput();
        when(objectManager.tree()).thenReturn(new ObjectTree());
        SqlBindingObjectService service = new SqlBindingObjectService(
                objectManager, null, null, guard, null);

        IllegalArgumentException missing = assertThrows(
                IllegalArgumentException.class,
                () -> service.create(definition("root.platform.data-sources.ds-missing"))
        );

        assertEquals("Unknown data source: root.platform.data-sources.ds-missing", missing.getMessage());
        InOrder order = inOrder(guard, objectManager);
        order.verify(guard).requireAllowedDataSourcePath("root.platform.data-sources.ds-missing");
        order.verify(objectManager).tree();
    }

    @Test
    void wrongTypeIsRejected() {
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
        SqlBindingObjectService service = new SqlBindingObjectService(
                objectManager, null, null, guardReturningInput(), null);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service.requireDataSource("root.platform.data-sources.ds-proof")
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
        SqlBindingObjectService service = new SqlBindingObjectService(
                objectManager, null, null, guardReturningInput(), null);

        assertEquals(
                "root.platform.data-sources.ds-proof",
                service.requireDataSource(" root.platform.data-sources.ds-proof ")
        );
    }

    private static TenantLocalDataAccessGuard guardReturningInput() {
        return mock(TenantLocalDataAccessGuard.class);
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
