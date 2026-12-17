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
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.mock;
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
        lenient().doAnswer(invocation -> {
            Runnable body = invocation.getArgument(1);
            body.run();
            return null;
        }).when(objectManager).runWithScheduleActionLocks(anyString(), any());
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
    void listEnabledSkipsApplicationCatalogCopiesAndKeepsRealSchedules() {
        ObjectTree tree = new ObjectTree();
        tree.register(new PlatformObject(
                "schedules", "root.platform.schedules", ObjectType.SCHEDULES, "schedules", "", null));
        tree.register(executableSchedule("root.platform.schedules.real", true));
        tree.register(executableSchedule("root.platform.schedules.paused", false));
        tree.register(new PlatformObject(
                "bare", "root.platform.schedules.bare", ObjectType.SCHEDULE, "bare", "", null));
        tree.register(executableSchedule("root.tenant.acme.platform.schedules.tenant-job", true));
        tree.register(executableSchedule("root.platform.applications.nmtp.schedules.real-job", true));
        tree.register(new PlatformObject(
                "nightly",
                "root.platform.applications.nmtp.schedules.nightly",
                ObjectType.SCHEDULE,
                "nightly",
                "intervalMs=60000, action=invoke_function",
                ScheduleObjectService.APPLICATION_SCHEDULE_TEMPLATE
        ));
        PlatformObject copyWithEnabled = new PlatformObject(
                "enabled-copy",
                "root.platform.applications.nmtp.schedules.enabled-copy",
                ObjectType.SCHEDULE,
                "enabled-copy",
                "",
                ScheduleObjectService.APPLICATION_SCHEDULE_TEMPLATE
        );
        copyWithEnabled.addVariable(variable("enabled", "true"));
        copyWithEnabled.addVariable(variable("scheduleId", "enabled-copy"));
        copyWithEnabled.addVariable(variable("lastTickAt", ""));
        tree.register(copyWithEnabled);
        PlatformObject halfBuilt = new PlatformObject(
                "half", "root.platform.schedules.half", ObjectType.SCHEDULE, "half", "", null);
        halfBuilt.addVariable(variable("enabled", "true"));
        tree.register(halfBuilt);
        tree.register(new PlatformObject(
                "legacy-copy",
                "root.tenant.acme.platform.applications.demo.schedules.legacy-copy",
                ObjectType.SCHEDULE,
                "legacy-copy",
                "",
                null
        ));
        when(objectManager.tree()).thenReturn(tree);

        Set<String> paths = service.listEnabled().stream()
                .map(ScheduleObjectService.ScheduleDefinition::path)
                .collect(Collectors.toSet());

        assertEquals(
                Set.of(
                        "root.platform.schedules.real",
                        "root.tenant.acme.platform.schedules.tenant-job",
                        "root.platform.applications.nmtp.schedules.real-job"
                ),
                paths
        );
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
    void missingObjectAndFunctionAreRejectedBeforeCreate() {
        when(objectManager.tree()).thenReturn(new ObjectTree());
        when(objectManager.require(anyString())).thenThrow(new ObjectNotFoundException("root.platform.devices.missing"));

        IllegalArgumentException missingObject = assertThrows(IllegalArgumentException.class, () ->
                service.create("sched", null, null, false, 60_000L, null, null, "root.platform.devices.missing", "doWork"));
        IllegalArgumentException missingFunction = assertThrows(IllegalArgumentException.class, () ->
                service.create("sched", null, null, false, 60_000L, null, null, "", "doWork"));

        assertEquals("Unknown object: root.platform.devices.missing", missingObject.getMessage());
        assertEquals("Unknown function: doWork", missingFunction.getMessage());
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), nullable(String.class));
    }

    @Test
    void blankActionAndTrimmedFunctionAreStored() {
        ObjectTree tree = new ObjectTree();
        PlatformObject device = new PlatformObject(
                "demo",
                "root.platform.devices.demo",
                ObjectType.DEVICE,
                "demo",
                "",
                null
        );
        device.addFunction(new FunctionDescriptor("doWork", "work", null, null));
        tree.register(device);
        when(objectManager.tree()).thenReturn(tree);
        when(objectManager.require(anyString())).thenAnswer(invocation -> tree.require(invocation.getArgument(0)));
        when(objectManager.create(anyString(), anyString(), any(), nullable(String.class), nullable(String.class), nullable(String.class)))
                .thenAnswer(invocation -> {
                    String parent = invocation.getArgument(0);
                    String name = invocation.getArgument(1);
                    PlatformObject created = new PlatformObject(
                            name,
                            parent + "." + name,
                            invocation.getArgument(2),
                            name,
                            "",
                            null
                    );
                    tree.register(created);
                    return created;
                });

        service.create("blank-action", null, null, false, 60_000L, null, null, "  ", "  ");
        service.create("trimmed", null, null, false, 60_000L, "every: 5M", "  ", "root.platform.devices.demo", " doWork ");

        ArgumentCaptor<String> names = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<DataRecord> records = ArgumentCaptor.forClass(DataRecord.class);
        verify(objectManager, atLeastOnce()).setVariableValue(anyString(), names.capture(), records.capture());
        assertEquals("every:5m", stored(names, records, "root.platform.schedules.trimmed", "cronExpression"));
        assertEquals("UTC", stored(names, records, "root.platform.schedules.trimmed", "timeZone"));
        assertEquals(60_000, stored(names, records, "root.platform.schedules.trimmed", "intervalMs"));
        String actionJson = (String) prepared("actionJson");
        assertTrue(actionJson.contains("\"functionName\":\"doWork\""));
        assertTrue(actionJson.contains("root.platform.devices.demo"));
        assertFalse(actionJson.contains(" doWork "));
    }

    @Test
    void directWriteMatchesCreateForTheSameInput() {
        when(objectManager.tree()).thenReturn(new ObjectTree());
        PlatformObject schedule = scheduleNode();
        DataRecord cron = service.validateAndNormalizeExternalScheduleField(
                schedule, "cronExpression", text("cronExpression", "every: 5M"));
        DataRecord zone = service.validateAndNormalizeExternalScheduleField(
                schedule, "timeZone", text("timeZone", "  "));
        DataRecord interval = service.validateAndNormalizeExternalScheduleField(
                schedule, "intervalMs", text("intervalMs", "60000"));
        IllegalArgumentException cronError = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "cronExpression", text("cronExpression", "every:0m")));
        IllegalArgumentException zoneError = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "timeZone", text("timeZone", "Not/AZone")));
        IllegalArgumentException intervalError = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "intervalMs", number("intervalMs", 0)));

        assertEquals("every:5m", cron.firstRow().get("value"));
        assertEquals("UTC", zone.firstRow().get("value"));
        assertEquals(60_000, interval.firstRow().get("value"));
        assertEquals("cronExpression every: minutes must be positive", cronError.getMessage());
        assertEquals("Invalid schedule timeZone: Not/AZone", zoneError.getMessage());
        assertEquals("intervalMs must be positive", intervalError.getMessage());

        IllegalArgumentException createdCron = assertThrows(IllegalArgumentException.class, () ->
                service.create("sched", null, null, false, 60_000L, "every:0m", null, null, null));
        IllegalArgumentException createdZone = assertThrows(IllegalArgumentException.class, () ->
                service.create("sched", null, null, false, 60_000L, null, "Not/AZone", null, null));
        IllegalArgumentException createdInterval = assertThrows(IllegalArgumentException.class, () ->
                service.create("sched", null, null, false, 0L, null, null, null, null));
        assertEquals(cronError.getMessage(), createdCron.getMessage());
        assertEquals(zoneError.getMessage(), createdZone.getMessage());
        assertEquals(intervalError.getMessage(), createdInterval.getMessage());
    }

    @Test
    void intervalStringsFractionsAndOverflowUseTheCreateMessages() {
        PlatformObject schedule = scheduleNode();
        assertEquals(60_000, service.validateAndNormalizeExternalScheduleField(
                schedule, "intervalMs", text("intervalMs", " 60000 ")).firstRow().get("value"));
        assertEquals(1, service.validateAndNormalizeExternalScheduleField(
                schedule, "intervalMs", number("intervalMs", 1.0d)).firstRow().get("value"));

        IllegalArgumentException fraction = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "intervalMs", number("intervalMs", 1.9d)));
        IllegalArgumentException text = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "intervalMs", text("intervalMs", "abc")));
        IllegalArgumentException flag = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "intervalMs", number("intervalMs", true)));
        IllegalArgumentException huge = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "intervalMs", number("intervalMs", 3_000_000_000L)));
        IllegalArgumentException hugeText = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "intervalMs", text("intervalMs", "3000000000")));

        assertEquals("intervalMs must be an integer", fraction.getMessage());
        assertEquals("intervalMs must be an integer", text.getMessage());
        assertEquals("intervalMs must be an integer", flag.getMessage());
        assertEquals("intervalMs must not exceed " + Integer.MAX_VALUE, huge.getMessage());
        assertEquals(huge.getMessage(), hugeText.getMessage());
    }

    @Test
    void cronAndActionJsonRejectTheReviewCasesAndLeaveOtherObjectsAlone() {
        PlatformObject schedule = scheduleNode();
        PlatformObject device = new PlatformObject("dev", "root.dev", ObjectType.DEVICE, "dev", "", null);

        assertEquals("", service.validateAndNormalizeExternalScheduleField(
                schedule, "cronExpression", text("cronExpression", "  ")).firstRow().get("value"));
        IllegalArgumentException zero = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "cronExpression", text("cronExpression", "every:0m")));
        IllegalArgumentException garbage = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "cronExpression", text("cronExpression", "not a cron")));
        IllegalArgumentException notString = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "cronExpression", number("cronExpression", 5)));
        DataRecord deviceCron = text("cronExpression", "not a cron");
        assertEquals(deviceCron, service.validateAndNormalizeExternalScheduleField(device, "cronExpression", deviceCron));
        assertEquals("cronExpression every: minutes must be positive", zero.getMessage());
        assertTrue(garbage.getMessage().startsWith("Invalid schedule cronExpression"));
        assertEquals("cronExpression must be a string", notString.getMessage());

        assertEquals("", service.validateAndNormalizeExternalScheduleField(
                schedule, "actionJson", text("actionJson", "  ")).firstRow().get("value"));
        IllegalArgumentException broken = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "actionJson", text("actionJson", "{")));
        IllegalArgumentException array = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "actionJson", text("actionJson", "[]")));
        assertEquals("{}", service.validateAndNormalizeExternalScheduleField(
                schedule, "actionJson", text("actionJson", "{}")).firstRow().get("value"));
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "actionJson", text("actionJson", "{\"foo\":1}")));
        IllegalArgumentException nonStringField = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(
                        schedule, "actionJson", text("actionJson", "{\"objectPath\":1,\"functionName\":\"ok\"}")));
        IllegalArgumentException nonStringJson = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(schedule, "actionJson", number("actionJson", 1)));
        DataRecord deviceJson = text("actionJson", "{");
        assertEquals(deviceJson, service.validateAndNormalizeExternalScheduleField(device, "actionJson", deviceJson));
        assertEquals("Invalid schedule actionJson", broken.getMessage());
        assertEquals("Invalid schedule actionJson", array.getMessage());
        assertEquals("actionJson requires string objectPath and functionName", missing.getMessage());
        assertEquals("actionJson requires string objectPath and functionName", nonStringField.getMessage());
        assertEquals("actionJson must be a string", nonStringJson.getMessage());
    }

    @Test
    void writePointActionJsonIsCheckedAndInvokeTargetMustExist() {
        ObjectTree tree = new ObjectTree();
        PlatformObject device = new PlatformObject(
                "demo", "root.platform.devices.demo", ObjectType.DEVICE, "demo", "", null);
        device.addFunction(new FunctionDescriptor("ok", "ok", null, null));
        tree.register(device);
        when(objectManager.require(anyString())).thenAnswer(invocation -> tree.require(invocation.getArgument(0)));
        PlatformObject schedule = scheduleNode();
        schedule.addVariable(new Variable(
                "actionType",
                textSchema("actionType"),
                true,
                true,
                text("actionType", ScheduleObjectService.ACTION_WRITE_POINT)
        ));

        String writePoint = """
                {"objectPath":"root.platform.devices.demo","pointId":"cmd","fields":{"command":"show"}}
                """;
        assertEquals(writePoint, service.validateAndNormalizeExternalScheduleField(
                schedule, "actionJson", text("actionJson", writePoint)).firstRow().get("value"));
        IllegalArgumentException noPoint = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(
                        schedule, "actionJson", text("actionJson", "{\"objectPath\":\"root.platform.devices.demo\"}")));
        assertEquals("actionJson does not match actionType write_point", noPoint.getMessage());
        IllegalArgumentException noFields = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(
                        schedule, "actionJson", text("actionJson",
                                "{\"objectPath\":\"root.platform.devices.demo\",\"pointId\":\"cmd\"}")));
        assertEquals("write_point requires fields or value", noFields.getMessage());

        schedule.addVariable(new Variable(
                "actionType",
                textSchema("actionType"),
                true,
                true,
                text("actionType", ScheduleObjectService.ACTION_INVOKE_FUNCTION)
        ));
        String invoke = "{\"objectPath\":\"root.platform.devices.demo\",\"functionName\":\" ok \"}";
        String stored = (String) service.validateAndNormalizeExternalScheduleField(
                schedule, "actionJson", text("actionJson", invoke)).firstRow().get("value");
        assertTrue(stored.contains("\"functionName\":\"ok\""));
        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(
                        schedule,
                        "actionJson",
                        text("actionJson", "{\"objectPath\":\"root.missing\",\"functionName\":\"ok\"}")));
        assertEquals("Unknown object: root.missing", unknown.getMessage());
    }

    @Test
    void writePointRequiresTheMatchingTypeAndALonePayloadIsRejected() {
        String writePoint = "{\"objectPath\":\"root.platform.devices.demo\",\"pointId\":\"cmd\",\"fields\":{\"command\":\"show\"}}";

        PlatformObject typeFirst = scheduleWithAction("{}", ScheduleObjectService.ACTION_INVOKE_FUNCTION);
        assertEquals(ScheduleObjectService.ACTION_WRITE_POINT, service.validateAndNormalizeExternalScheduleField(
                typeFirst, "actionType", text("actionType", ScheduleObjectService.ACTION_WRITE_POINT)).firstRow().get("value"));
        typeFirst.addVariable(variable("actionType", ScheduleObjectService.ACTION_WRITE_POINT));
        assertEquals(writePoint, service.validateAndNormalizeExternalScheduleField(
                typeFirst, "actionJson", text("actionJson", writePoint)).firstRow().get("value"));

        PlatformObject jsonFirst = scheduleWithAction("{}", ScheduleObjectService.ACTION_INVOKE_FUNCTION);
        IllegalArgumentException lonePayload = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(
                        jsonFirst, "actionJson", text("actionJson", writePoint)));
        assertEquals("actionJson write_point does not match actionType invoke_function", lonePayload.getMessage());

        PlatformObject blankType = scheduleNode();
        blankType.addVariable(variable("actionJson", "{}"));
        IllegalArgumentException defaultType = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(
                        blankType, "actionJson", text("actionJson", writePoint)));
        assertEquals("actionJson write_point does not match actionType invoke_function", defaultType.getMessage());

        jsonFirst.addVariable(variable("actionJson", writePoint));
        jsonFirst.addVariable(variable("actionType", ScheduleObjectService.ACTION_WRITE_POINT));
        IllegalArgumentException mismatch = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(
                        jsonFirst, "actionType", text("actionType", ScheduleObjectService.ACTION_INVOKE_FUNCTION)));
        assertEquals("actionType invoke_function does not match actionJson", mismatch.getMessage());

        assertEquals("{}", service.validateAndNormalizeExternalScheduleField(
                jsonFirst, "actionJson", text("actionJson", "{}")).firstRow().get("value"));
        jsonFirst.addVariable(variable("actionJson", "{}"));
        assertEquals(ScheduleObjectService.ACTION_INVOKE_FUNCTION, service.validateAndNormalizeExternalScheduleField(
                jsonFirst, "actionType", text("actionType", ScheduleObjectService.ACTION_INVOKE_FUNCTION)).firstRow().get("value"));

        PlatformObject invokeStored = scheduleWithAction(
                "{\"objectPath\":\"root.platform.devices.demo\",\"functionName\":\"ok\"}",
                ScheduleObjectService.ACTION_INVOKE_FUNCTION);
        IllegalArgumentException reverse = assertThrows(IllegalArgumentException.class, () ->
                service.validateAndNormalizeExternalScheduleField(
                        invokeStored, "actionType", text("actionType", ScheduleObjectService.ACTION_WRITE_POINT)));
        assertEquals("actionType write_point does not match actionJson", reverse.getMessage());
    }

    @Test
    void upsertStoresWritePointWithoutADeviceLookupAndChecksAnInvokeTargetOnce() {
        ObjectTree tree = new ObjectTree();
        PlatformObject device = new PlatformObject(
                "demo", "root.platform.devices.demo", ObjectType.DEVICE, "demo", "", null);
        device.addFunction(new FunctionDescriptor("tick", "tick", null, null));
        tree.register(device);
        when(objectManager.tree()).thenReturn(tree);
        when(objectManager.require(anyString())).thenAnswer(invocation -> tree.require(invocation.getArgument(0)));
        when(objectManager.create(anyString(), anyString(), any(), nullable(String.class), nullable(String.class), nullable(String.class)))
                .thenAnswer(invocation -> {
                    String parent = invocation.getArgument(0);
                    String name = invocation.getArgument(1);
                    PlatformObject created = new PlatformObject(name, parent + "." + name, invocation.getArgument(2), name, "", null);
                    tree.register(created);
                    return created;
                });
        String writePoint = "{\"objectPath\":\"root.platform.devices.demo\",\"pointId\":\"cmd\",\"fields\":{\"command\":\"show\"}}";

        service.upsert(new ScheduleObjectService.ScheduleDefinition(
                "", "backup", true, 86_400_000L, "", "UTC",
                ScheduleObjectService.ACTION_WRITE_POINT, writePoint, null, null));

        verify(objectManager, never()).require("root.platform.devices.demo");
        assertEquals(ScheduleObjectService.ACTION_WRITE_POINT, prepared("actionType"));
        assertEquals(writePoint, prepared("actionJson"));

        service.upsert(new ScheduleObjectService.ScheduleDefinition(
                "", "backup", true, 86_400_000L, "", "UTC",
                ScheduleObjectService.ACTION_INVOKE_FUNCTION,
                "{\"objectPath\":\"root.platform.devices.demo\",\"functionName\":\"tick\"}",
                null, null));

        verify(objectManager, times(1)).require("root.platform.devices.demo");
    }

    @Test
    void upsertWithABlankActionTypeValidatesAndCanonicalizesTheInvokeTarget() {
        ObjectTree tree = new ObjectTree();
        PlatformObject device = new PlatformObject(
                "demo", "root.platform.devices.demo", ObjectType.DEVICE, "demo", "", null);
        device.addFunction(new FunctionDescriptor("tick", "tick", null, null));
        tree.register(device);
        when(objectManager.tree()).thenReturn(tree);
        when(objectManager.require(anyString())).thenAnswer(invocation -> tree.require(invocation.getArgument(0)));
        when(objectManager.create(anyString(), anyString(), any(), nullable(String.class), nullable(String.class), nullable(String.class)))
                .thenAnswer(invocation -> {
                    String parent = invocation.getArgument(0);
                    String name = invocation.getArgument(1);
                    PlatformObject created = new PlatformObject(name, parent + "." + name, invocation.getArgument(2), name, "", null);
                    tree.register(created);
                    return created;
                });

        IllegalArgumentException broken = assertThrows(IllegalArgumentException.class, () ->
                service.upsert(new ScheduleObjectService.ScheduleDefinition(
                        "", "broken", true, 60_000L, "", "UTC",
                        "", "{", null, null)));
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () ->
                service.upsert(new ScheduleObjectService.ScheduleDefinition(
                        "", "missing", true, 60_000L, "", "UTC",
                        "  ",
                        "{\"objectPath\":\"root.missing\",\"functionName\":\"tick\"}",
                        null, null)));
        IllegalArgumentException writePoint = assertThrows(IllegalArgumentException.class, () ->
                service.upsert(new ScheduleObjectService.ScheduleDefinition(
                        "", "point", true, 60_000L, "", "UTC",
                        "",
                        "{\"objectPath\":\"root.platform.devices.demo\",\"pointId\":\"cmd\",\"fields\":{\"command\":\"show\"}}",
                        null, null)));
        assertEquals("Invalid schedule actionJson", broken.getMessage());
        assertEquals("Unknown object: root.missing", missing.getMessage());
        assertEquals("actionJson write_point does not match actionType invoke_function", writePoint.getMessage());
        verify(objectManager, never()).setVariableValue(anyString(), eq("actionJson"), any());
        verify(objectManager, never()).applyPreparedVariableValues(anyString(), any(), anyBoolean());

        service.upsert(new ScheduleObjectService.ScheduleDefinition(
                "", "canonical", true, 60_000L, "", "UTC",
                null,
                "{\"objectPath\":\" root.platform.devices.demo \",\"functionName\":\" tick \"}",
                null, null));

        assertEquals(ScheduleObjectService.ACTION_INVOKE_FUNCTION, prepared("actionType"));
        String actionJson = (String) prepared("actionJson");
        assertTrue(actionJson.contains("\"objectPath\":\"root.platform.devices.demo\""));
        assertTrue(actionJson.contains("\"functionName\":\"tick\""));
        assertFalse(actionJson.contains(" tick "));
        verify(objectManager, times(1)).require("root.platform.devices.demo");
    }

    @Test
    void upsertWithABlankActionKeepsABlankTypeSoTheTickStaysIdle() {
        when(objectManager.tree()).thenReturn(new ObjectTree());
        when(objectManager.require(anyString())).thenAnswer(invocation ->
                new PlatformObject("idle", invocation.getArgument(0), ObjectType.SCHEDULE, "idle", "", null));
        when(objectManager.create(anyString(), anyString(), any(), nullable(String.class), nullable(String.class), nullable(String.class)))
                .thenAnswer(invocation -> {
                    String parent = invocation.getArgument(0);
                    String name = invocation.getArgument(1);
                    return new PlatformObject(name, parent + "." + name, invocation.getArgument(2), name, "", null);
                });

        service.upsert(new ScheduleObjectService.ScheduleDefinition(
                "", "idle", true, 60_000L, "", "UTC", "", "{}", null, null));

        assertEquals("", prepared("actionType"));
        assertEquals("{}", prepared("actionJson"));
    }

    @Test
    void bundleUpsertStoresAnInvokeTargetThatIsNotInTheTreeYet() {
        when(objectManager.tree()).thenReturn(new ObjectTree());
        when(objectManager.require(anyString())).thenAnswer(invocation ->
                new PlatformObject("pending", invocation.getArgument(0), ObjectType.SCHEDULE, "pending", "", null));
        when(objectManager.create(anyString(), anyString(), any(), nullable(String.class), nullable(String.class), nullable(String.class)))
                .thenAnswer(invocation -> {
                    String parent = invocation.getArgument(0);
                    String name = invocation.getArgument(1);
                    return new PlatformObject(name, parent + "." + name, invocation.getArgument(2), name, "", null);
                });
        String action = "{\"objectPath\":\"root.platform.devices.later\",\"functionName\":\"heartbeat\"}";

        service.upsertFromBundle(new ScheduleObjectService.ScheduleDefinition(
                "", "pending", true, 60_000L, "", "UTC",
                ScheduleObjectService.ACTION_INVOKE_FUNCTION, action, null, null));

        assertEquals(ScheduleObjectService.ACTION_INVOKE_FUNCTION, prepared("actionType"));
        assertEquals(action, prepared("actionJson"));
        verify(objectManager, never()).require("root.platform.devices.later");

        IllegalArgumentException broken = assertThrows(IllegalArgumentException.class, () ->
                service.upsertFromBundle(new ScheduleObjectService.ScheduleDefinition(
                        "", "broken", true, 60_000L, "", "UTC", "", "{", null, null)));
        assertEquals("Invalid schedule actionJson", broken.getMessage());
    }

    @Test
    void bundleUpsertTrimsTheInvokeTargetAndAcceptsItAfterTheObjectExists() {
        ObjectTree tree = bundleTree();
        service.upsertFromBundle(new ScheduleObjectService.ScheduleDefinition(
                "", "later", true, 60_000L, "", "UTC",
                ScheduleObjectService.ACTION_INVOKE_FUNCTION,
                "{\"objectPath\":\" root.platform.devices.later \",\"functionName\":\" tick \"}",
                null, null));

        String actionJson = (String) prepared("actionJson");
        assertTrue(actionJson.contains("\"objectPath\":\"root.platform.devices.later\""));
        assertTrue(actionJson.contains("\"functionName\":\"tick\""));
        assertFalse(actionJson.contains(" tick "));

        String schedulePath = "root.platform.schedules.later";
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () ->
                service.requireStoredActionTarget(schedulePath));
        assertEquals("Unknown object: root.platform.devices.later", missing.getMessage());

        PlatformObject device = new PlatformObject(
                "later-device", "root.platform.devices.later", ObjectType.DEVICE, "later", "", null);
        device.addFunction(new FunctionDescriptor("tick", "tick", null, null));
        tree.register(device);

        service.requireStoredActionTarget(schedulePath);
    }

    @Test
    void bundleEndCheckRejectsAMisspelledFunction() {
        ObjectTree tree = bundleTree();
        PlatformObject device = new PlatformObject(
                "later-device", "root.platform.devices.later", ObjectType.DEVICE, "later", "", null);
        tree.register(device);
        service.upsertFromBundle(new ScheduleObjectService.ScheduleDefinition(
                "", "later", true, 60_000L, "", "UTC",
                ScheduleObjectService.ACTION_INVOKE_FUNCTION,
                "{\"objectPath\":\"root.platform.devices.later\",\"functionName\":\"tick\"}",
                null, null));

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () ->
                service.requireStoredActionTarget("root.platform.schedules.later"));
        assertEquals("Unknown function: tick", missing.getMessage());
        verify(objectManager, never()).applyPreparedVariableValues(
                eq("root.platform.devices.later"), any(), anyBoolean());
    }

    @Test
    void emptyReportActionSurvivesBundleTargetValidation() {
        bundleTree();
        service.upsertFromBundle(new ScheduleObjectService.ScheduleDefinition(
                "", "empty", true, 60000L, "", "UTC", "archive_report", "{}", null, null));
        service.requireStoredActionTarget("root.platform.schedules.empty");
    }

    @Test
    void reportTargetMayBeCreatedLaterInTheBundleButMustBeAReport() {
        ObjectTree tree = bundleTree();
        String path = "root.platform.schedules.shift";
        String report = "root.platform.reports.shift";
        service.upsertFromBundle(new ScheduleObjectService.ScheduleDefinition(
                "", "shift", true, 60000L, "", "UTC", "archive_report",
                "{\"objectPath\":\"root.platform.reports.shift\",\"format\":\"XLSX\"}", null, null));
        assertThrows(IllegalArgumentException.class, () -> service.requireStoredActionTarget(path));
        tree.register(new PlatformObject("shift-report", report, ObjectType.REPORT, "shift", "", null));
        service.requireStoredActionTarget(path);
        assertThrows(IllegalArgumentException.class, () -> service.storeActionPair(path, "archive_report",
                "{\"objectPath\":\"root.platform.schedules.shift\"}"));
    }

    private ObjectTree bundleTree() {
        ObjectTree tree = new ObjectTree();
        when(objectManager.tree()).thenReturn(tree);
        when(objectManager.require(anyString())).thenAnswer(invocation -> tree.require(invocation.getArgument(0)));
        when(objectManager.create(anyString(), anyString(), any(), nullable(String.class), nullable(String.class), nullable(String.class)))
                .thenAnswer(invocation -> {
                    String parent = invocation.getArgument(0);
                    String name = invocation.getArgument(1);
                    PlatformObject created = new PlatformObject(
                            name, parent + "." + name, invocation.getArgument(2), name, "", null);
                    tree.register(created);
                    return created;
                });
        doAnswer(invocation -> {
            String path = invocation.getArgument(0);
            @SuppressWarnings("unchecked")
            Map<String, DataRecord> values = invocation.getArgument(1);
            PlatformObject node = tree.require(path);
            for (Map.Entry<String, DataRecord> entry : values.entrySet()) {
                if (node.getVariable(entry.getKey()).isPresent()) {
                    node.setVariableValue(entry.getKey(), entry.getValue());
                } else {
                    node.addVariable(new Variable(
                            entry.getKey(), entry.getValue().schema(), true, true, entry.getValue()));
                }
            }
            return null;
        }).when(objectManager).applyPreparedVariableValues(anyString(), any(), anyBoolean());
        return tree;
    }

    @Test
    void storeActionPairRejectsANonScheduleBeforeWriting() {
        PlatformObject device = new PlatformObject(
                "pump", "root.platform.devices.pump", ObjectType.DEVICE, "pump", "", null);
        when(objectManager.require(device.path())).thenReturn(device);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () ->
                service.storeActionPair(
                        device.path(),
                        ScheduleObjectService.ACTION_WRITE_POINT,
                        "{\"objectPath\":\"root.platform.devices.pump\",\"pointId\":\"cmd\",\"fields\":{\"command\":\"show\"}}"
                ));

        assertEquals("Not a schedule object: " + device.path(), error.getMessage());
        verify(objectManager, never()).setVariableValue(anyString(), anyString(), any());
        verify(objectManager, never()).setSystemVariableValue(anyString(), anyString(), any());
        verify(objectManager, never()).applyPreparedVariableValues(anyString(), any(), anyBoolean());
    }

    @Test
    void aFailedPayloadWriteDoesNotTouchTheLiveNode() {
        PlatformObject schedule = scheduleNode();
        schedule.addVariable(variable("actionType", ScheduleObjectService.ACTION_INVOKE_FUNCTION));
        schedule.addVariable(variable("actionJson", "{}"));
        schedule.addVariable(variable("owner", "kept-owner"));
        schedule.setLastChangedBy("earlier");
        schedule.setRevision(4);
        when(objectManager.require(schedule.path())).thenReturn(schedule);
        doThrow(new IllegalStateException("actionJson failed"))
                .when(objectManager).applyPreparedVariableValues(eq(schedule.path()), any(), eq(true));

        assertThrows(IllegalStateException.class, () -> service.storeActionPair(
                schedule.path(),
                ScheduleObjectService.ACTION_WRITE_POINT,
                "{\"objectPath\":\"root.platform.devices.demo\",\"pointId\":\"cmd\",\"fields\":{\"command\":\"show\"}}"
        ));

        assertEquals(ScheduleObjectService.ACTION_INVOKE_FUNCTION, storedValue(schedule, "actionType"));
        assertEquals("{}", storedValue(schedule, "actionJson"));
        assertEquals("kept-owner", storedValue(schedule, "owner"));
        assertEquals("earlier", schedule.lastChangedBy());
        assertEquals(4, schedule.revision());
        verify(objectManager, never()).setVariableValue(anyString(), anyString(), any());
        verify(objectManager, never()).setSystemVariableValue(anyString(), anyString(), any());
    }

    @Test
    void deployedFunctionWithoutATreeDescriptorIsAccepted() {
        ObjectTree tree = new ObjectTree();
        PlatformObject device = new PlatformObject(
                "demo", "root.platform.devices.demo", ObjectType.DEVICE, "demo", "", null);
        tree.register(device);
        when(objectManager.tree()).thenReturn(tree);
        when(objectManager.require(anyString())).thenAnswer(invocation -> tree.require(invocation.getArgument(0)));
        when(objectManager.create(anyString(), anyString(), any(), nullable(String.class), nullable(String.class), nullable(String.class)))
                .thenAnswer(invocation -> {
                    String parent = invocation.getArgument(0);
                    String name = invocation.getArgument(1);
                    PlatformObject created = new PlatformObject(name, parent + "." + name, invocation.getArgument(2), name, "", null);
                    tree.register(created);
                    return created;
                });
        ApplicationFunctionStore store = mock(ApplicationFunctionStore.class);
        when(store.findLatest("root.platform.devices.demo", "deployed")).thenReturn(Optional.of(
                new ApplicationFunctionHandler.DeployedFunction(
                        UUID.randomUUID(),
                        "app",
                        "root.platform.devices.demo",
                        "deployed",
                        "1",
                        "script",
                        "{}",
                        "{}",
                        "{}"
                )));
        @SuppressWarnings("unchecked")
        ObjectProvider<ApplicationFunctionStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(store);
        service.setApplicationFunctionStore(provider);

        service.create("deployed-fn", null, null, false, 60_000L, null, null, "root.platform.devices.demo", "deployed");

        verify(objectManager).create(anyString(), anyString(), any(), nullable(String.class), nullable(String.class), nullable(String.class));
    }

    @Test
    void updateKeepsAStoredObjectWhenOnlyTheFunctionChanges() {
        ObjectTree tree = new ObjectTree();
        PlatformObject device = new PlatformObject(
                "demo", "root.platform.devices.demo", ObjectType.DEVICE, "demo", "", null);
        device.addFunction(new FunctionDescriptor("next", "next", null, null));
        tree.register(device);
        PlatformObject schedule = new PlatformObject(
                "sched",
                "root.platform.schedules.sched",
                ObjectType.SCHEDULE,
                "sched",
                "",
                null
        );
        schedule.addVariable(variable("actionType", ScheduleObjectService.ACTION_INVOKE_FUNCTION));
        schedule.addVariable(variable(
                "actionJson",
                "{\"objectPath\":\"root.platform.devices.demo\",\"functionName\":\"old\"}"
        ));
        tree.register(schedule);
        when(objectManager.require(anyString())).thenAnswer(invocation -> tree.require(invocation.getArgument(0)));

        service.update(schedule.path(), null, null, null, null, null, null, null, "next");

        String actionJson = (String) prepared("actionJson");
        assertTrue(actionJson.contains("\"functionName\":\"next\""));
        assertTrue(actionJson.contains("root.platform.devices.demo"));
    }

    @SuppressWarnings("unchecked")
    private Object prepared(String name) {
        ArgumentCaptor<Map<String, DataRecord>> batches = ArgumentCaptor.forClass(Map.class);
        verify(objectManager, atLeastOnce()).applyPreparedVariableValues(anyString(), batches.capture(), anyBoolean());
        List<Map<String, DataRecord>> captured = batches.getAllValues();
        for (int i = captured.size() - 1; i >= 0; i--) {
            DataRecord record = captured.get(i).get(name);
            if (record != null) {
                return record.firstRow().get("value");
            }
        }
        throw new AssertionError("missing variable " + name);
    }

    private static Object stored(ArgumentCaptor<String> names, ArgumentCaptor<DataRecord> records, String pathIgnored, String name) {
        List<String> capturedNames = names.getAllValues();
        List<DataRecord> capturedRecords = records.getAllValues();
        for (int i = capturedNames.size() - 1; i >= 0; i--) {
            if (name.equals(capturedNames.get(i))) {
                return capturedRecords.get(i).firstRow().get("value");
            }
        }
        throw new AssertionError("missing variable " + name);
    }

    private static Object storedValue(PlatformObject node, String name) {
        return node.getVariable(name).orElseThrow().value().orElseThrow().firstRow().get("value");
    }

    private static PlatformObject executableSchedule(String path, boolean enabled) {
        String id = path.substring(path.lastIndexOf('.') + 1);
        PlatformObject node = new PlatformObject(id, path, ObjectType.SCHEDULE, id, "", "schedule-v1");
        node.addVariable(variable("scheduleId", id));
        node.addVariable(variable("enabled", Boolean.toString(enabled)));
        node.addVariable(variable("intervalMs", "60000"));
        node.addVariable(variable("actionJson", "{}"));
        node.addVariable(variable("lastTickAt", ""));
        node.addVariable(variable("lastError", ""));
        return node;
    }

    private static PlatformObject scheduleNode() {
        return new PlatformObject("sched", "root.platform.schedules.sched", ObjectType.SCHEDULE, "sched", "", null);
    }

    private static PlatformObject scheduleWithAction(String actionJson, String actionType) {
        PlatformObject schedule = scheduleNode();
        schedule.addVariable(variable("actionType", actionType));
        schedule.addVariable(variable("actionJson", actionJson));
        return schedule;
    }

    private static Variable variable(String name, String value) {
        return new Variable(name, textSchema(name), true, true, text(name, value));
    }

    private static DataSchema textSchema(String name) {
        return DataSchema.builder(name).field("value", FieldType.STRING).build();
    }

    private static DataRecord text(String name, String value) {
        return DataRecord.single(textSchema(name), Map.of("value", value));
    }

    private static DataRecord number(String name, Object value) {
        FieldType type = value instanceof Double ? FieldType.DOUBLE
                : value instanceof Long ? FieldType.LONG
                : value instanceof Boolean ? FieldType.BOOLEAN
                : FieldType.INTEGER;
        return DataRecord.single(DataSchema.builder(name).field("value", type).build(), Map.of("value", value));
    }
}
