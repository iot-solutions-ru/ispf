package com.ispf.server.migration;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectVariableConstraint;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Direct writes of migration {@code dataSourcePath}, {@code sql}, and {@code version}
 * use the same checks as {@link MigrationObjectService#upsert}.
 */
@Component
public class MigrationVariableConstraint implements ObjectVariableConstraint {

    private final MigrationObjectService migrations;

    public MigrationVariableConstraint(@Lazy MigrationObjectService migrations) {
        this.migrations = migrations;
    }

    @Override
    public boolean applies(PlatformObject node, String variableName) {
        return node != null
                && node.type() == ObjectType.MIGRATION
                && ("dataSourcePath".equals(variableName)
                || "sql".equals(variableName)
                || "version".equals(variableName));
    }

    @Override
    public DataRecord validateAndNormalize(PlatformObject node, String variableName, DataRecord value) {
        String text = textValue(value);
        return switch (variableName) {
            case "dataSourcePath" -> store(value, migrations.requireExistingDataSource(text));
            case "sql" -> {
                MigrationObjectService.requireMigrationSql(text);
                yield value;
            }
            case "version" -> {
                MigrationObjectService.requireVersion(text);
                yield value;
            }
            default -> value;
        };
    }

    private static DataRecord store(DataRecord value, String stored) {
        if (value != null && stored.equals(textValue(value))) {
            return value;
        }
        if (value == null) {
            throw new IllegalArgumentException(
                    "dataSourcePath is required — set root.platform.data-sources.* on the object");
        }
        return DataRecord.single(value.schema(), Map.of("value", stored));
    }

    private static String textValue(DataRecord value) {
        if (value == null || value.rowCount() == 0 || value.firstRow().get("value") == null) {
            return null;
        }
        return String.valueOf(value.firstRow().get("value"));
    }
}
