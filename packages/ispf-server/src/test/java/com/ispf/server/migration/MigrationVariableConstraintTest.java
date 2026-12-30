package com.ispf.server.migration;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MigrationVariableConstraintTest {

    private static final DataSchema TEXT = DataSchema.builder("value")
            .field("value", FieldType.STRING)
            .build();

    private final ObjectManager objectManager = mock(ObjectManager.class);
    private final MigrationVariableConstraint constraint;

    MigrationVariableConstraintTest() {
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
        TenantLocalDataAccessGuard guard = mock(TenantLocalDataAccessGuard.class);
        when(guard.requireAllowedDataSourceLookupPath(anyString()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        MigrationObjectService migrations = new MigrationObjectService(
                objectManager, null, null, guard, null);
        constraint = new MigrationVariableConstraint(migrations);
    }

    @Test
    void missingDataSourceIsRejected() {
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> constraint.validateAndNormalize(
                        migration(),
                        "dataSourcePath",
                        text("root.platform.data-sources.missing"))
        );
        assertEquals("Unknown data source: root.platform.data-sources.missing", error.getMessage());
    }

    @Test
    void existingDataSourceIsStoredTrimmed() {
        DataRecord written = constraint.validateAndNormalize(
                migration(),
                "dataSourcePath",
                text(" root.platform.data-sources.ds-proof "));
        assertEquals("root.platform.data-sources.ds-proof", written.firstRow().get("value"));
    }

    @Test
    void reservedTableSqlIsRejected() {
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> constraint.validateAndNormalize(
                        migration(),
                        "sql",
                        text("CREATE TABLE applications (id int)"))
        );
        assertEquals("Migration creates reserved platform table: applications", error.getMessage());
    }

    @Test
    void ordinarySqlIsUnchanged() {
        DataRecord sql = text("SELECT 1 AS probe");
        assertSame(sql, constraint.validateAndNormalize(migration(), "sql", sql));
    }

    @Test
    void blankVersionIsRejected() {
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> constraint.validateAndNormalize(migration(), "version", text("   "))
        );
        assertEquals("version must not be blank", error.getMessage());
    }

    @Test
    void presentVersionIsUnchanged() {
        DataRecord version = text("1.0.0");
        assertSame(version, constraint.validateAndNormalize(migration(), "version", version));
    }

    private static PlatformObject migration() {
        PlatformObject node = mock(PlatformObject.class);
        when(node.type()).thenReturn(ObjectType.MIGRATION);
        return node;
    }

    private static DataRecord text(String value) {
        return DataRecord.single(TEXT, Map.of("value", value));
    }
}
