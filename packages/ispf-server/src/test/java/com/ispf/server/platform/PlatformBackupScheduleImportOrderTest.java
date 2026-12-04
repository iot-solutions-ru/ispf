package com.ispf.server.platform;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.plugin.blueprint.BlueprintPersistenceService;
import com.ispf.server.schedule.ScheduleObjectService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * A schedule may appear in the export before the device it calls. Format is checked while
 * the nodes are created; the target is required only after the tree is complete.
 */
@ExtendWith(MockitoExtension.class)
class PlatformBackupScheduleImportOrderTest {

    @Mock
    private ObjectManager objectManager;
    @Mock
    private ObjectEntityMapper entityMapper;
    @Mock
    private BlueprintEngine blueprintEngine;
    @Mock
    private BlueprintRegistry blueprintRegistry;
    @Mock
    private BlueprintPersistenceService blueprintPersistence;

    private ObjectTree tree;
    private PlatformBackupService backup;

    @BeforeEach
    void setUp() {
        tree = new ObjectTree();
        tree.register(new PlatformObject(
                "schedules", "root.platform.schedules", ObjectType.SCHEDULES, "schedules", "", null));
        tree.register(new PlatformObject(
                "devices", "root.platform.devices", ObjectType.DEVICES, "devices", "", null));
        lenient().when(objectManager.tree()).thenReturn(tree);
        lenient().when(objectManager.require(anyString())).thenAnswer(invocation -> tree.require(invocation.getArgument(0)));
        lenient().when(objectManager.create(
                anyString(), anyString(), any(), nullable(String.class), nullable(String.class), nullable(String.class)
        )).thenAnswer(invocation -> {
            String parent = invocation.getArgument(0);
            String name = invocation.getArgument(1);
            PlatformObject created = new PlatformObject(
                    name, parent + "." + name, invocation.getArgument(2), name, "", null);
            tree.register(created);
            return created;
        });
        lenient().doAnswer(invocation -> {
            PlatformObject node = tree.require(invocation.getArgument(0));
            @SuppressWarnings("unchecked")
            Map<String, DataRecord> values = invocation.getArgument(1);
            for (Map.Entry<String, DataRecord> entry : values.entrySet()) {
                if (node.getVariable(entry.getKey()).isEmpty()) {
                    node.addVariable(new Variable(entry.getKey(), entry.getValue().schema(), true, true, entry.getValue()));
                } else {
                    node.setVariableValue(entry.getKey(), entry.getValue());
                }
            }
            return null;
        }).when(objectManager).applyPreparedVariableValues(anyString(), any(), anyBoolean());
        lenient().when(objectManager.setSystemVariableValue(anyString(), anyString(), any(DataRecord.class))).thenAnswer(invocation -> {
            PlatformObject node = tree.require(invocation.getArgument(0));
            String name = invocation.getArgument(1);
            DataRecord value = invocation.getArgument(2);
            if (node.getVariable(name).isEmpty()) {
                node.addVariable(new Variable(name, value.schema(), true, true, value));
            } else {
                node.setVariableValue(name, value);
            }
            return node.getVariable(name).orElseThrow();
        });
        lenient().when(entityMapper.readDataRecord(anyString())).thenAnswer(invocation -> {
            DataSchema schema = DataSchema.builder("value").field("value", FieldType.STRING).build();
            return DataRecord.single(schema, Map.of("value", invocation.getArgument(0)));
        });
        lenient().doAnswer(invocation -> {
            Runnable body = invocation.getArgument(1);
            body.run();
            return null;
        }).when(objectManager).runWithScheduleActionLocks(anyString(), any());
        ScheduleObjectService schedules = new ScheduleObjectService(objectManager, null, new ObjectMapper());
        backup = new PlatformBackupService(
                objectManager,
                entityMapper,
                new ObjectMapper(),
                blueprintEngine,
                blueprintRegistry,
                blueprintPersistence,
                schedules
        );
    }

    @Test
    void scheduleImportedBeforeItsTargetIsAcceptedAndCanonicalized() {
        String action = "{\"objectPath\":\" root.platform.devices.demo \",\"functionName\":\" tick \"}";
        String json = document(
                scheduleNode("invoke_function", action),
                deviceNode()
        );

        backup.importSubtree(json, false);

        String stored = storedAction("root.platform.schedules.job");
        assertTrue(stored.contains("\"objectPath\":\"root.platform.devices.demo\""));
        assertTrue(stored.contains("\"functionName\":\"tick\""));
        assertTrue(!stored.contains(" tick "));
        verify(objectManager, never()).setVariableValue(anyString(), anyString(), any());
    }

    @Test
    void missingTargetAfterTheTreeIsBuiltIsRejected() {
        String action = "{\"objectPath\":\"root.platform.devices.missing\",\"functionName\":\"tick\"}";
        String json = document(scheduleNode("invoke_function", action));

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> backup.importSubtree(json, false)
        );
        assertEquals("Unknown object: root.platform.devices.missing", error.getMessage());
    }

    @Test
    void unreadableActionJsonIsRejectedWhileTheNodesAreCreated() {
        String json = document(scheduleNode("invoke_function", "{"));

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> backup.importSubtree(json, false)
        );
        assertEquals("Invalid schedule actionJson", error.getMessage());
    }

    private String storedAction(String path) {
        return String.valueOf(tree.require(path).getVariable("actionJson").orElseThrow()
                .value().orElseThrow().firstRow().get("value"));
    }

    private static String document(String... nodes) {
        return """
                {"formatVersion":1,"nodes":[%s]}
                """.formatted(String.join(",", nodes));
    }

    private static String scheduleNode(String actionType, String actionJson) {
        return """
                {"path":"root.platform.schedules.job","type":"SCHEDULE","displayName":"job","description":"",
                "events":[],"functions":[],"variables":[
                {"name":"actionType","schemaJson":"{}","valueJson":"%s"},
                {"name":"actionJson","schemaJson":"{}","valueJson":"%s"}]}
                """.formatted(actionType, actionJson.replace("\"", "\\\""));
    }

    private static String deviceNode() {
        return """
                {"path":"root.platform.devices.demo","type":"DEVICE","displayName":"demo","description":"",
                "events":[],"functions":[{"name":"tick","description":"tick","runAs":false}],"variables":[]}
                """;
    }
}
