package com.ispf.server.migration;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MigrationObjectServiceWriteTest {

    private static final DataSchema TEXT = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();

    private final ObjectManager objectManager = mock(ObjectManager.class);

    @Test
    void blankVersionIsRejectedBeforeWrite() {
        MigrationObjectService service = serviceWithSource(new ObjectTree());

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service.create(
                        "mg-proof",
                        "   ",
                        "root.platform.data-sources.ds-proof",
                        "SELECT 1 AS value")
        );

        assertEquals("version must not be blank", error.getMessage());
        verify(objectManager, never()).create(anyString(), anyString(), any(), anyString(), anyString(), any());
    }

    @Test
    void reservedTableSqlIsRejectedBeforeWrite() {
        MigrationObjectService service = serviceWithSource(new ObjectTree());

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service.create(
                        "mg-proof",
                        "1.0.0",
                        "root.platform.data-sources.ds-proof",
                        "CREATE TABLE applications (id int)")
        );

        assertEquals("Migration creates reserved platform table: applications", error.getMessage());
        verify(objectManager, never()).create(anyString(), anyString(), any(), anyString(), anyString(), any());
    }

    @Test
    void differentScriptIdDoesNotOverwriteSanitizedPath() {
        ObjectTree tree = new ObjectTree();
        PlatformObject existing = new PlatformObject(
                "mig-1",
                "root.platform.migrations.ccprobeSeam_a",
                ObjectType.MIGRATION,
                "ccprobeSeam.a",
                "",
                null
        );
        existing.addVariable(new Variable(
                "scriptId",
                TEXT,
                true,
                true,
                DataRecord.single(TEXT, Map.of("value", "ccprobeSeam.a"))
        ));
        tree.register(existing);
        MigrationObjectService service = serviceWithSource(tree);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service.create(
                        "ccprobeSeam_a",
                        "9.9.9",
                        "root.platform.data-sources.ds-proof",
                        "SELECT 2 AS probe_b")
        );

        assertEquals(
                "scriptId ccprobeSeam_a does not match stored scriptId ccprobeSeam.a",
                error.getMessage()
        );
        verify(objectManager, never()).setVariableValue(anyString(), anyString(), any());
    }

    @Test
    void bundleScriptIdCollisionIsRejectedBeforeSql() {
        ObjectTree tree = new ObjectTree();
        PlatformObject existing = new PlatformObject(
                "mig-1",
                "root.platform.migrations.kitBundle_a",
                ObjectType.MIGRATION,
                "kitBundle.a",
                "",
                null
        );
        existing.addVariable(new Variable(
                "scriptId",
                TEXT,
                true,
                true,
                DataRecord.single(TEXT, Map.of("value", "kitBundle.a"))
        ));
        tree.register(existing);
        MigrationObjectService service = serviceWithSource(tree);

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service.requireAvailableScriptIds(List.of(definition("kitBundle_a")))
        );

        assertEquals(
                "scriptId kitBundle_a does not match stored scriptId kitBundle.a",
                error.getMessage()
        );
    }

    @Test
    void sameBundleScriptIdStaysAvailable() {
        ObjectTree tree = new ObjectTree();
        PlatformObject existing = new PlatformObject(
                "mig-1",
                "root.platform.migrations.kitBundle_a",
                ObjectType.MIGRATION,
                "kitBundle.a",
                "",
                null
        );
        existing.addVariable(new Variable(
                "scriptId",
                TEXT,
                true,
                true,
                DataRecord.single(TEXT, Map.of("value", "kitBundle.a"))
        ));
        tree.register(existing);
        MigrationObjectService service = serviceWithSource(tree);

        service.requireAvailableScriptIds(List.of(definition("kitBundle.a")));
        service.requireAvailableScriptIds(List.of(definition("kitFresh")));
    }

    @Test
    void twoBundleIdsWithTheSameSanitizedNameAreRejected() {
        MigrationObjectService service = serviceWithSource(new ObjectTree());

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service.requireAvailableScriptIds(List.of(
                        definition("kitBundle.a"),
                        definition("kitBundle_a")
                ))
        );

        assertEquals(
                "scriptId kitBundle_a does not match stored scriptId kitBundle.a",
                error.getMessage()
        );
    }

    private static MigrationObjectService.MigrationDefinition definition(String scriptId) {
        return new MigrationObjectService.MigrationDefinition(
                "",
                scriptId,
                "1.0.0",
                "root.platform.data-sources.ds-proof",
                "SELECT 1 AS probe"
        );
    }

    private MigrationObjectService serviceWithSource(ObjectTree tree) {
        tree.register(new PlatformObject(
                "ds-1",
                "root.platform.data-sources.ds-proof",
                ObjectType.DATA_SOURCE,
                "ds-proof",
                "",
                null
        ));
        when(objectManager.tree()).thenReturn(tree);
        TenantLocalDataAccessGuard guard = mock(TenantLocalDataAccessGuard.class);
        when(guard.requireAllowedDataSourceLookupPath(anyString()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        return new MigrationObjectService(objectManager, null, null, guard, null);
    }
}
