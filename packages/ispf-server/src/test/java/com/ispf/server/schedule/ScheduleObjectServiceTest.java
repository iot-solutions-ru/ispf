package com.ispf.server.schedule;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.application.function.ApplicationFunctionHandler;
import com.ispf.server.application.function.ApplicationFunctionStore;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScheduleObjectServiceTest {

    @Mock
    private ObjectManager objectManager;

    @Mock
    private SystemObjectStructureService structureService;

    private ScheduleObjectService service;

    @BeforeEach
    void setUp() {
        service = new ScheduleObjectService(objectManager, structureService, new ObjectMapper());
    }

    @Test
    void listEnabledWhenCatalogMissingReturnsEmptyWithoutWrites() {
        ObjectTree tree = new ObjectTree();
        when(objectManager.tree()).thenReturn(tree);

        List<ScheduleObjectService.ScheduleDefinition> schedules = service.listEnabled();

        assertTrue(schedules.isEmpty());
        verify(objectManager, never()).ensureSystemCatalogFolder(any(), any(), any());
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void invalidCronAndTimeZoneDoNotCreateTheSchedule() {
        when(objectManager.tree()).thenReturn(new ObjectTree());

        IllegalArgumentException cron = assertThrows(IllegalArgumentException.class, () ->
                service.create("bad-cron", null, null, false, 60_000L, "not a cron", null, null, null));
        IllegalArgumentException zone = assertThrows(IllegalArgumentException.class, () ->
                service.create("bad-zone", null, null, false, 60_000L, null, "Not/AZone", null, null));

        assertTrue(cron.getMessage().startsWith("Invalid schedule cronExpression"));
        assertEquals("Invalid schedule timeZone: Not/AZone", zone.getMessage());
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void nonPositiveIntervalDoesNotCreateTheSchedule() {
        when(objectManager.tree()).thenReturn(new ObjectTree());

        IllegalArgumentException negative = assertThrows(IllegalArgumentException.class, () ->
                service.create("neg", null, null, false, -1L, null, null, null, null));
        IllegalArgumentException zero = assertThrows(IllegalArgumentException.class, () ->
                service.create("zero", null, null, false, 0L, null, null, null, null));

        assertEquals("intervalMs must be positive", negative.getMessage());
        assertEquals("intervalMs must be positive", zero.getMessage());
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void oversizedIntervalIsRejectedBeforeSave() {
        when(objectManager.tree()).thenReturn(new ObjectTree());

        IllegalArgumentException created = assertThrows(IllegalArgumentException.class, () ->
                service.create("sched-proof", null, null, false, 999_999_999_999L, null, null, null, null));
        IllegalArgumentException updated = assertThrows(IllegalArgumentException.class, () ->
                service.update("root.platform.schedules.sched-proof", null, null, null, 999_999_999_999L, null, null, null, null));

        assertEquals("intervalMs must not exceed 2147483647", created.getMessage());
        assertEquals("intervalMs must not exceed 2147483647", updated.getMessage());
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
        verify(objectManager, never()).require(any());
    }

    @Test
    void zeroEveryCronDoesNotCreateTheSchedule() {
        when(objectManager.tree()).thenReturn(new ObjectTree());

        for (String cron : List.of("every:0m", "every:0", "every:000m")) {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                    service.create("sched-proof", null, null, false, 60_000L, cron, null, null, null));
            assertEquals("cronExpression every: minutes must be positive", ex.getMessage());
        }
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void missingObjectDoesNotCreateTheSchedule() {
        when(objectManager.tree()).thenReturn(new ObjectTree());

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () ->
                service.create(
                        "sched-proof",
                        null,
                        null,
                        false,
                        60_000L,
                        null,
                        null,
                        "root.platform.devices.missing",
                        "noSuchFn"
                ));

        assertEquals("Unknown object: root.platform.devices.missing", missing.getMessage());
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void missingFunctionDoesNotCreateTheSchedule() {
        ObjectTree tree = new ObjectTree();
        tree.register(new PlatformObject(
                "dev",
                "root.platform.devices.dev",
                ObjectType.DEVICE,
                "dev",
                "",
                null
        ));
        when(objectManager.tree()).thenReturn(tree);

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () ->
                service.create(
                        "sched-proof",
                        null,
                        null,
                        false,
                        60_000L,
                        null,
                        null,
                        "root.platform.devices.dev",
                        "noSuchFn"
                ));

        assertEquals("Unknown function: noSuchFn", missing.getMessage());
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void existingObjectAndFunctionCreatesTheScheduleAndStoresTrimmedName() {
        ObjectTree tree = new ObjectTree();
        PlatformObject device = device("root.platform.devices.dev");
        device.addFunction(new FunctionDescriptor("doWork", "", null, null));
        tree.register(device);
        when(objectManager.tree()).thenReturn(tree);
        PlatformObject schedule = schedule("root.platform.schedules.sched-ok");
        when(objectManager.create(any(), any(), any(), any(), any(), any())).thenReturn(schedule);
        when(objectManager.require("root.platform.schedules.sched-ok")).thenReturn(schedule);

        service.create(
                "sched-ok",
                null,
                null,
                false,
                60_000L,
                null,
                null,
                "root.platform.devices.dev",
                " doWork "
        );

        assertEquals(
                "{\"objectPath\":\"root.platform.devices.dev\",\"functionName\":\"doWork\"}",
                savedActionJson("root.platform.schedules.sched-ok")
        );
    }

    @Test
    void blankObjectAndFunctionStillCreateTheSchedule() {
        when(objectManager.tree()).thenReturn(new ObjectTree());
        PlatformObject schedule = schedule("root.platform.schedules.sched-empty");
        when(objectManager.create(any(), any(), any(), any(), any(), any())).thenReturn(schedule);
        when(objectManager.require("root.platform.schedules.sched-empty")).thenReturn(schedule);

        service.create("sched-empty", null, null, false, 60_000L, null, null, "", "");

        assertEquals(
                "{\"objectPath\":\"\",\"functionName\":\"\"}",
                savedActionJson("root.platform.schedules.sched-empty")
        );
    }

    @Test
    void updateKeepsStoredObjectAndStoresTrimmedFunction() {
        ObjectTree tree = new ObjectTree();
        PlatformObject device = device("root.platform.devices.dev");
        device.addFunction(new FunctionDescriptor("doWork", "", null, null));
        tree.register(device);
        when(objectManager.tree()).thenReturn(tree);
        PlatformObject schedule = schedule("root.platform.schedules.sched-ok");
        DataSchema schema = DataSchema.builder("stringValue").field("value", FieldType.STRING).build();
        schedule.addVariable(new Variable(
                "actionType",
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of("value", "invoke_function"))
        ));
        schedule.addVariable(new Variable(
                "actionJson",
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of(
                        "value",
                        "{\"objectPath\":\"root.platform.devices.dev\",\"functionName\":\"keep\"}"
                ))
        ));
        when(objectManager.require("root.platform.schedules.sched-ok")).thenReturn(schedule);

        service.update(
                "root.platform.schedules.sched-ok",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                " doWork "
        );

        assertEquals(
                "{\"objectPath\":\"root.platform.devices.dev\",\"functionName\":\"doWork\"}",
                savedActionJson("root.platform.schedules.sched-ok")
        );
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void deployedApplicationFunctionWithoutTreeDescriptorIsAccepted() {
        ObjectTree tree = new ObjectTree();
        tree.register(device("root.platform.devices.dev"));
        when(objectManager.tree()).thenReturn(tree);
        ApplicationFunctionStore store = org.mockito.Mockito.mock(ApplicationFunctionStore.class);
        when(store.findLatest("root.platform.devices.dev", "deployed")).thenReturn(Optional.of(
                new ApplicationFunctionHandler.DeployedFunction(
                        UUID.randomUUID(),
                        "app",
                        "root.platform.devices.dev",
                        "deployed",
                        "1",
                        "expression",
                        "1",
                        null,
                        null
                )
        ));
        service.setApplicationFunctionStore(store);
        PlatformObject schedule = schedule("root.platform.schedules.sched-app");
        when(objectManager.create(any(), any(), any(), any(), any(), any())).thenReturn(schedule);
        when(objectManager.require("root.platform.schedules.sched-app")).thenReturn(schedule);

        service.create(
                "sched-app",
                null,
                null,
                false,
                60_000L,
                null,
                null,
                "root.platform.devices.dev",
                "deployed"
        );

        verify(objectManager).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void objectMissingFromMemoryIsLoadedBeforeCreate() {
        when(objectManager.tree()).thenReturn(new ObjectTree());
        PlatformObject device = device("root.platform.devices.dev");
        device.addFunction(new FunctionDescriptor("doWork", "", null, null));
        when(objectManager.require("root.platform.devices.dev")).thenReturn(device);
        PlatformObject schedule = schedule("root.platform.schedules.sched-ok");
        when(objectManager.require("root.platform.schedules.sched-ok")).thenReturn(schedule);
        when(objectManager.create(any(), any(), any(), any(), any(), any())).thenReturn(schedule);

        service.create(
                "sched-ok",
                null,
                null,
                false,
                60_000L,
                null,
                null,
                "root.platform.devices.dev",
                "doWork"
        );

        verify(objectManager).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void objectMissingFromMemoryAndDatabaseDoesNotCreateTheSchedule() {
        when(objectManager.tree()).thenReturn(new ObjectTree());
        when(objectManager.require("root.platform.devices.missing"))
                .thenThrow(new ObjectNotFoundException("root.platform.devices.missing"));

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () ->
                service.create(
                        "sched-proof",
                        null,
                        null,
                        false,
                        60_000L,
                        null,
                        null,
                        "root.platform.devices.missing",
                        "noSuchFn"
                ));

        assertEquals("Unknown object: root.platform.devices.missing", missing.getMessage());
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
    }

    private static PlatformObject device(String path) {
        return new PlatformObject("dev", path, ObjectType.DEVICE, "dev", "", null);
    }

    private static PlatformObject schedule(String path) {
        return new PlatformObject("sched", path, ObjectType.SCHEDULE, "sched", "", null);
    }

    private String savedActionJson(String path) {
        ArgumentCaptor<DataRecord> records = ArgumentCaptor.forClass(DataRecord.class);
        verify(objectManager).setVariableValue(eq(path), eq("actionJson"), records.capture());
        return String.valueOf(records.getValue().firstRow().get("value"));
    }
}
