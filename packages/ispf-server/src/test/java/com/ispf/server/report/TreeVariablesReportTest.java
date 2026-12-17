package com.ispf.server.report;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldDefinition;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.security.acl.VariableMemberAccessService;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import static org.mockito.Mockito.*;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.bootstrap.LabBlueprintBootstrap;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TreeVariablesReportTest {

    private static final DataSchema TABLE_ROW_SCHEMA = DataSchema.builder("tableRow")
            .field("int", FieldType.INTEGER)
            .field("string", FieldType.STRING)
            .build();

    private static final DataSchema TABLE_SCHEMA = DataSchema.builder("table")
            .field(new FieldDefinition("rows", FieldType.RECORD_LIST, "", true, TABLE_ROW_SCHEMA))
            .build();

    private static PlatformObject device(String suffix) {
        return new PlatformObject(suffix, "root.platform.devices." + suffix, ObjectType.DEVICE,
                suffix, "", LabBlueprintBootstrap.VIRTUAL_LAB_MODEL);
    }

    private static void addTable(PlatformObject device) {
        var items = List.of(Map.of("int", 1, "string", "first"), Map.of("int", 2, "string", "second"));
        device.addVariable(new Variable("table", TABLE_SCHEMA, true, true,
                DataRecord.single(TABLE_SCHEMA, Map.of("rows", items)), false, 0));
    }

    @Test
    void skipsUnreadableDevicesAndStopsInsideNestedTable() {
        var tree = new ObjectTree();
        var manager = mock(ObjectManager.class);
        when(manager.tree()).thenReturn(tree);
        var acl = mock(VariableMemberAccessService.class);
        var auth = new UsernamePasswordAuthenticationToken("reader", null, List.of());
        for (String id : List.of("c", "a", "b")) addTable(tree.register(device(id)));
        when(acl.canRead("root.platform.devices.b", "table", auth)).thenReturn(true);
        var source = new TreeVariablesReportRows(manager, acl);
        var page = VariableAclRequestContext.callAsMember(auth,
                () -> source.collect("root.platform.devices.*", "table", 1));
        assertTrue(page.truncated());
        assertEquals(1, page.rows().size());
        assertEquals("first", page.rows().getFirst().get("string"));
        assertEquals("root.platform.devices.b", page.rows().getFirst().get("devicepath"));
        verify(acl, never()).canRead("root.platform.devices.c", "table", auth);
        var exact = VariableAclRequestContext.callAsMember(auth,
                () -> source.collect("root.platform.devices.*", "table", 2));
        assertFalse(exact.truncated());
        assertEquals(2, exact.rows().size());
    }

    @Test
    void sparseTreePreservesOrderAndLimitsMaterializedRows() {
        var tree = new ObjectTree();
        var manager = mock(ObjectManager.class);
        when(manager.tree()).thenReturn(tree);
        for (int i = 0; i < 100_000; i++) {
            var node = tree.register(device("d" + (100_000 + i)));
            if (i % 25_000 == 24_999) addTable(node);
        }
        var source = new TreeVariablesReportRows(manager, mock(VariableMemberAccessService.class));
        var bean = java.lang.management.ManagementFactory.getThreadMXBean();
        var metrics = bean instanceof com.sun.management.ThreadMXBean mx && mx.isThreadAllocatedMemoryEnabled() ? mx : null;
        long before = metrics == null ? 0 : metrics.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        var page = source.collect("root.platform.devices.d*999", "table", 5);
        long elapsed = System.nanoTime() - start;
        if (metrics != null) {
            long bytes = metrics.getCurrentThreadAllocatedBytes() - before;
            System.out.printf("100000 devices: %d ms, %d bytes allocated on query thread%n", elapsed / 1_000_000, bytes);
        }
        assertTrue(page.truncated());
        assertEquals(5, page.rows().size());
        assertEquals("root.platform.devices.d174999", page.rows().getLast().get("devicepath"));
        ObjectTreeTenantContext.runWithTenant("other", () ->
                assertTrue(source.collect("root.platform.devices.*", "table", 5).rows().isEmpty()));
    }

    @Test
    void matchesPrefixAndGlobPatterns() {
        assertTrue(TreeVariablesReportRows.matchesDevicePathPattern(
                "root.platform.devices.lab-userA-01",
                "root.platform.devices.lab-"
        ));
        assertTrue(TreeVariablesReportRows.matchesDevicePathPattern(
                "root.platform.devices.lab-userB-01",
                "root.platform.devices.lab-*"
        ));
        assertFalse(TreeVariablesReportRows.matchesDevicePathPattern(
                "root.platform.devices.demo-sensor-01",
                "root.platform.devices.lab-*"
        ));
    }

    @Test
    void flattenRecordListTableRows() {
        PlatformObject device = new PlatformObject(
                "dev-a",
                "root.platform.devices.lab-userA-01",
                ObjectType.DEVICE,
                "Lab A",
                "",
                LabBlueprintBootstrap.VIRTUAL_LAB_MODEL
        );
        List<Map<String, Object>> tableRows = List.of(
                Map.of("int", 1, "string", "alpha"),
                Map.of("int", 2, "string", "beta")
        );
        device.addVariable(new Variable(
                "table",
                TABLE_SCHEMA,
                true,
                true, DataRecord.single(TABLE_SCHEMA, Map.of("rows", tableRows)),
                false,
                0
        ));

        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        device.getVariable("table")
                .flatMap(Variable::value)
                .ifPresent(record -> flatten(device.path(), record, rows));

        assertEquals(2, rows.size());
        assertEquals("root.platform.devices.lab-userA-01", rows.get(0).get("devicepath"));
        assertEquals(1, rows.get(0).get("int"));
        assertEquals("alpha", rows.get(0).get("string"));
    }

    @Test
    void flattenScalarDoubleValue() {
        DataSchema valueSchema = DataSchema.builder("doubleValue")
                .field("value", FieldType.DOUBLE)
                .build();
        PlatformObject device = new PlatformObject(
                "dev-a",
                "root.platform.devices.lab-userA-01",
                ObjectType.DEVICE,
                "Lab A",
                "",
                LabBlueprintBootstrap.VIRTUAL_LAB_MODEL
        );
        device.addVariable(new Variable(
                "sineWave",
                valueSchema,
                true,
                true,
                DataRecord.single(valueSchema, Map.of("value", 7.5)),
                false,
                0
        ));

        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        device.getVariable("sineWave")
                .flatMap(Variable::value)
                .ifPresent(record -> flattenScalar(device.path(), record, rows));

        assertEquals(1, rows.size());
        assertEquals("root.platform.devices.lab-userA-01", rows.get(0).get("devicepath"));
        assertEquals(7.5, rows.get(0).get("value"));
    }

    private static void flattenScalar(String devicePath, DataRecord record, List<Map<String, Object>> rows) {
        for (Map<String, Object> row : record.rows()) {
            Map<String, Object> mapped = new LinkedHashMap<>();
            mapped.put("devicepath", devicePath);
            for (Map.Entry<String, Object> entry : row.entrySet()) {
                mapped.put(entry.getKey(), entry.getValue());
            }
            rows.add(mapped);
        }
    }

    private static void flatten(String devicePath, DataRecord record, List<Map<String, Object>> rows) {
        var listField = record.schema().fields().stream()
                .filter(field -> field.type() == FieldType.RECORD_LIST)
                .map(FieldDefinition::name)
                .findFirst();
        if (listField.isPresent() && record.rowCount() > 0) {
            Object tableRowsObject = record.firstRow().get(listField.get());
            if (tableRowsObject instanceof List<?> tableRows) {
                for (Object rowObject : tableRows) {
                    if (rowObject instanceof Map<?, ?> row) {
                        Map<String, Object> mapped = new LinkedHashMap<>();
                        mapped.put("devicepath", devicePath);
                        mapped.put("int", row.get("int"));
                        mapped.put("string", row.get("string"));
                        rows.add(mapped);
                    }
                }
            }
        }
    }
}
