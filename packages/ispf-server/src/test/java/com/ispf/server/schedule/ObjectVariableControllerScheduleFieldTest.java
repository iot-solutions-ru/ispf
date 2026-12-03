package com.ispf.server.schedule;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.api.ObjectVariableController;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.correlator.EventCorrelatorService;
import com.ispf.server.eventfilter.EventFilterObjectService;
import com.ispf.server.federation.FederationProxyService;
import com.ispf.server.object.ObjectEditLeaseService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.object.ObjectVariableConstraintRegistry;
import com.ispf.server.object.ObjectVariableService;
import com.ispf.server.platform.time.TimeZoneVariableConstraint;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.security.PlatformUserService;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableMemberAccessService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ObjectVariableControllerScheduleFieldTest {

    private static final String SCHEDULE_PATH = "root.platform.schedules.field-proof";
    private static final Authentication ADMIN = new UsernamePasswordAuthenticationToken(
            "admin",
            "N/A",
            List.of(new SimpleGrantedAuthority("ROLE_admin"))
    );

    @Mock
    private ObjectManager objectManager;
    @Mock
    private PlatformUserService platformUserService;
    @Mock
    private ObjectAccessService objectAccessService;
    @Mock
    private VariableMemberAccessService variableMemberAccessService;
    @Mock
    private TenantScopeService tenantScopeService;
    @Mock
    private TenantVirtualRootService tenantVirtualRootService;
    @Mock
    private FederationProxyService federationProxyService;
    @Mock
    private ObjectEditLeaseService editLeaseService;
    @Mock
    private AuditEventService auditEventService;
    @Mock
    private EventFilterObjectService eventFilterObjectService;
    @Mock
    private ObjectVariableService objectVariableService;
    @Mock
    private EventCorrelatorService eventCorrelatorService;
    @Mock
    private SystemObjectStructureService structureService;

    private ScheduleObjectService schedules;
    private ObjectVariableController controller;

    @BeforeEach
    void setUp() {
        schedules = new ScheduleObjectService(objectManager, structureService, new ObjectMapper());
        controller = new ObjectVariableController(
                objectManager,
                platformUserService,
                objectAccessService,
                variableMemberAccessService,
                tenantScopeService,
                tenantVirtualRootService,
                federationProxyService,
                new ObjectMapper(),
                editLeaseService,
                auditEventService,
                eventFilterObjectService,
                objectVariableService,
                eventCorrelatorService
        );
        controller.setVariableConstraints(new ObjectVariableConstraintRegistry(List.of(
                new ScheduleVariableConstraint(schedules),
                new TimeZoneVariableConstraint()
        )));
    }

    @Test
    void invalidScheduleFieldsAre400AndAreNotStored() {
        assertRejected("intervalMs", integerRecord("intervalMs", 0), "intervalMs must be positive");
        assertRejected("intervalMs", integerRecord("intervalMs", -3), "intervalMs must be positive");
        assertRejected("intervalMs", textRecord("intervalMs", "abc"), "intervalMs must be an integer");
        assertRejected("intervalMs", doubleRecord("intervalMs", 1.9d), "intervalMs must be an integer");
        assertRejected(
                "intervalMs",
                longRecord("intervalMs", 3_000_000_000L),
                "intervalMs must not exceed " + Integer.MAX_VALUE
        );
        assertRejected("cronExpression", textRecord("cronExpression", "not a cron"),
                "Invalid schedule cronExpression (use every:Nm or 5/6-field cron): not a cron");
        assertRejected("cronExpression", textRecord("cronExpression", "every:0m"),
                "cronExpression every: minutes must be positive");
        assertRejected("cronExpression", integerRecord("cronExpression", 1), "cronExpression must be a string");
        assertRejected("timeZone", textRecord("timeZone", "Not/AZone"), "Invalid schedule timeZone: Not/AZone");
        assertRejected("actionType", textRecord("actionType", "NO_SUCH"), "Unknown actionType: NO_SUCH");
        assertRejected("actionJson", textRecord("actionJson", "{"), "Invalid schedule actionJson");
        assertRejected("actionJson", textRecord("actionJson", "[]"), "Invalid schedule actionJson");
        assertRejected("actionJson", textRecord("actionJson", "{}"),
                "actionJson requires string objectPath and functionName");
        assertRejected("actionJson", integerRecord("actionJson", 1), "actionJson must be a string");
    }

    @Test
    void normalizedScheduleFieldsAreWhatGetsStored() {
        assertStored("cronExpression", textRecord("cronExpression", "every: 5M"), "every:5m");
        assertStored("timeZone", textRecord("timeZone", "  "), "UTC");
        assertStored("timeZone", textRecord("timeZone", " Europe/Moscow "), "Europe/Moscow");
        assertStored("intervalMs", textRecord("intervalMs", "60000"), 60_000);
        assertStored("actionType", textRecord("actionType", " write_point "), ScheduleObjectService.ACTION_WRITE_POINT);
        assertStored("cronExpression", textRecord("cronExpression", ""), "");
        assertStored("actionJson", textRecord("actionJson", "  "), "");
    }

    @Test
    void scheduleChecksDoNotApplyToAnotherObjectAndDeviceTimeZoneDoes() {
        PlatformObject device = new PlatformObject("dev", "root.dev", ObjectType.DEVICE, "dev", "", null);
        device.addVariable(variable("cronExpression", textRecord("cronExpression", "not a cron")));
        when(tenantVirtualRootService.toCanonical("root.dev", ADMIN)).thenReturn("root.dev");
        when(objectManager.require("root.dev")).thenReturn(device);
        when(objectManager.setVariableValue(eq("root.dev"), eq("cronExpression"), any()))
                .thenReturn(device.getVariable("cronExpression").orElseThrow());

        controller.setVariable("root.dev", "cronExpression", textRecord("cronExpression", "not a cron"), ADMIN, HttpHeaders.EMPTY);

        verify(objectManager).setVariableValue(eq("root.dev"), eq("cronExpression"), any());

        device.addVariable(variable("timeZone", textRecord("timeZone", "UTC")));
        ResponseStatusException rejected = assertThrows(ResponseStatusException.class, () ->
                controller.setVariable("root.dev", "timeZone", textRecord("timeZone", "Not/AZone"), ADMIN, HttpHeaders.EMPTY));
        assertEquals(HttpStatus.BAD_REQUEST, rejected.getStatusCode());
        assertEquals("Invalid IANA timeZone: Not/AZone", rejected.getReason());
    }

    private void assertRejected(String name, DataRecord value, String message) {
        PlatformObject schedule = scheduleWith(name, value);
        when(tenantVirtualRootService.toCanonical(SCHEDULE_PATH, ADMIN)).thenReturn(SCHEDULE_PATH);
        when(objectManager.require(SCHEDULE_PATH)).thenReturn(schedule);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class, () ->
                controller.setVariable(SCHEDULE_PATH, name, value, ADMIN, HttpHeaders.EMPTY));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals(message, exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(SCHEDULE_PATH), eq(name), any());
    }

    private void assertStored(String name, DataRecord value, Object expected) {
        clearInvocations(objectManager);
        PlatformObject schedule = scheduleWith(name, value);
        when(tenantVirtualRootService.toCanonical(SCHEDULE_PATH, ADMIN)).thenReturn(SCHEDULE_PATH);
        when(objectManager.require(SCHEDULE_PATH)).thenReturn(schedule);
        when(objectManager.setVariableValue(eq(SCHEDULE_PATH), eq(name), any()))
                .thenReturn(schedule.getVariable(name).orElseThrow());

        controller.setVariable(SCHEDULE_PATH, name, value, ADMIN, HttpHeaders.EMPTY);

        ArgumentCaptor<DataRecord> stored = ArgumentCaptor.forClass(DataRecord.class);
        verify(objectManager).setVariableValue(eq(SCHEDULE_PATH), eq(name), stored.capture());
        assertEquals(expected, stored.getValue().firstRow().get("value"));
    }

    private static PlatformObject scheduleWith(String name, DataRecord value) {
        PlatformObject schedule = new PlatformObject(
                "field-proof",
                SCHEDULE_PATH,
                ObjectType.SCHEDULE,
                "field-proof",
                "",
                null
        );
        schedule.addVariable(variable(name, value));
        return schedule;
    }

    private static Variable variable(String name, DataRecord value) {
        return new Variable(name, value.schema(), true, true, value);
    }

    private static DataRecord textRecord(String name, String value) {
        DataSchema schema = DataSchema.builder(name).field("value", FieldType.STRING).build();
        return DataRecord.single(schema, Map.of("value", value));
    }

    private static DataRecord integerRecord(String name, int value) {
        DataSchema schema = DataSchema.builder(name).field("value", FieldType.INTEGER).build();
        return DataRecord.single(schema, Map.of("value", value));
    }

    private static DataRecord longRecord(String name, long value) {
        DataSchema schema = DataSchema.builder(name).field("value", FieldType.LONG).build();
        return DataRecord.single(schema, Map.of("value", value));
    }

    private static DataRecord doubleRecord(String name, double value) {
        DataSchema schema = DataSchema.builder(name).field("value", FieldType.DOUBLE).build();
        return DataRecord.single(schema, Map.of("value", value));
    }
}
