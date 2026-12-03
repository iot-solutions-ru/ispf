package com.ispf.server.api;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.correlator.EventCorrelatorService;
import com.ispf.server.eventfilter.EventFilterObjectService;
import com.ispf.server.federation.FederationProxyService;
import com.ispf.server.object.ObjectEditLeaseService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.object.ObjectVariableService;
import com.ispf.server.security.PlatformUserService;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableMemberAccessService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ObjectVariableControllerScheduleActionTypeTest {

    private static final String PATH = "root.platform.schedules.sched-proof";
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

    @Test
    void unknownActionTypeIsRejected() {
        when(tenantVirtualRootService.toCanonical(PATH, ADMIN)).thenReturn(PATH);
        when(objectManager.require(PATH)).thenReturn(schedule());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(PATH, "actionType", actionType("NO_SUCH"), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Unknown actionType: NO_SUCH", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(PATH), eq("actionType"), any());
    }

    @Test
    void invokeFunctionReachesSetVariableValue() {
        PlatformObject schedule = schedule();
        when(tenantVirtualRootService.toCanonical(PATH, ADMIN)).thenReturn(PATH);
        when(objectManager.require(PATH)).thenReturn(schedule);
        DataRecord value = actionType("invoke_function");
        when(objectManager.setVariableValue(PATH, "actionType", value))
                .thenReturn(schedule.getVariable("actionType").orElseThrow());

        controller().setVariable(PATH, "actionType", value, ADMIN, HttpHeaders.EMPTY);

        verify(objectManager).setVariableValue(PATH, "actionType", value);
    }

    @Test
    void writePointReachesSetVariableValue() {
        PlatformObject schedule = schedule();
        when(tenantVirtualRootService.toCanonical(PATH, ADMIN)).thenReturn(PATH);
        when(objectManager.require(PATH)).thenReturn(schedule);
        DataRecord value = actionType("write_point");
        when(objectManager.setVariableValue(PATH, "actionType", value))
                .thenReturn(schedule.getVariable("actionType").orElseThrow());

        controller().setVariable(PATH, "actionType", value, ADMIN, HttpHeaders.EMPTY);

        verify(objectManager).setVariableValue(PATH, "actionType", value);
    }

    @Test
    void actionTypeOnANonScheduleIsNotChecked() {
        String path = "root.act-dev";
        PlatformObject device = new PlatformObject("act-dev", path, ObjectType.DEVICE, "act-dev", "", null);
        DataSchema schema = DataSchema.builder("actionType").field("value", FieldType.STRING).build();
        device.addVariable(new Variable(
                "actionType",
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of("value", "invoke_function"))
        ));
        when(tenantVirtualRootService.toCanonical(path, ADMIN)).thenReturn(path);
        when(objectManager.require(path)).thenReturn(device);
        DataRecord value = actionType("NO_SUCH");
        when(objectManager.setVariableValue(path, "actionType", value))
                .thenReturn(device.getVariable("actionType").orElseThrow());

        controller().setVariable(path, "actionType", value, ADMIN, HttpHeaders.EMPTY);

        verify(objectManager).setVariableValue(path, "actionType", value);
    }

    private ObjectVariableController controller() {
        return new ObjectVariableController(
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
    }

    private static PlatformObject schedule() {
        PlatformObject node = new PlatformObject(
                "sched-proof",
                PATH,
                ObjectType.SCHEDULE,
                "sched-proof",
                "",
                null
        );
        DataSchema schema = DataSchema.builder("actionType").field("value", FieldType.STRING).build();
        node.addVariable(new Variable(
                "actionType",
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of("value", "invoke_function"))
        ));
        return node;
    }

    private static DataRecord actionType(String value) {
        DataSchema schema = DataSchema.builder("actionType").field("value", FieldType.STRING).build();
        return DataRecord.single(schema, Map.of("value", value));
    }
}
