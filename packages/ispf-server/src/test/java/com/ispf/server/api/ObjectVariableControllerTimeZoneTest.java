package com.ispf.server.api;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.api.dto.VariableDto;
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
class ObjectVariableControllerTimeZoneTest {

    private static final String DEVICE_PATH = "root.platform.devices.tz-proof";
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
    void invalidTimeZoneIsRejected() {
        when(tenantVirtualRootService.toCanonical(DEVICE_PATH, ADMIN)).thenReturn(DEVICE_PATH);
        when(objectManager.require(DEVICE_PATH)).thenReturn(device());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(DEVICE_PATH, "timeZone", zone("Not/AZone"), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Invalid IANA timeZone: Not/AZone", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(DEVICE_PATH), eq("timeZone"), any());
    }

    @Test
    void validTimeZoneReachesSetVariableValue() {
        PlatformObject device = device();
        when(tenantVirtualRootService.toCanonical(DEVICE_PATH, ADMIN)).thenReturn(DEVICE_PATH);
        when(objectManager.require(DEVICE_PATH)).thenReturn(device);
        DataRecord moscow = zone("Europe/Moscow");
        when(objectManager.setVariableValue(DEVICE_PATH, "timeZone", moscow))
                .thenReturn(device.getVariable("timeZone").orElseThrow());

        VariableDto result = controller().setVariable(DEVICE_PATH, "timeZone", moscow, ADMIN, HttpHeaders.EMPTY);

        assertEquals("timeZone", result.name());
        verify(objectManager).setVariableValue(DEVICE_PATH, "timeZone", moscow);
    }

    @Test
    void invalidFolderTimeZoneIsRejected() {
        String folderPath = "root.platform.devices";
        when(tenantVirtualRootService.toCanonical(folderPath, ADMIN)).thenReturn(folderPath);
        when(objectManager.require(folderPath)).thenReturn(folder(folderPath));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(folderPath, "timeZone", zone("Not/AZone"), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Invalid IANA timeZone: Not/AZone", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(folderPath), eq("timeZone"), any());
    }

    @Test
    void blankTimeZoneReachesSetVariableValue() {
        PlatformObject device = device();
        when(tenantVirtualRootService.toCanonical(DEVICE_PATH, ADMIN)).thenReturn(DEVICE_PATH);
        when(objectManager.require(DEVICE_PATH)).thenReturn(device);
        DataRecord blank = zone("");
        when(objectManager.setVariableValue(DEVICE_PATH, "timeZone", blank))
                .thenReturn(device.getVariable("timeZone").orElseThrow());

        controller().setVariable(DEVICE_PATH, "timeZone", blank, ADMIN, HttpHeaders.EMPTY);

        verify(objectManager).setVariableValue(DEVICE_PATH, "timeZone", blank);
    }

    @Test
    void nonStringTimeZoneIsRejected() {
        when(tenantVirtualRootService.toCanonical(DEVICE_PATH, ADMIN)).thenReturn(DEVICE_PATH);
        when(objectManager.require(DEVICE_PATH)).thenReturn(device());
        DataSchema schema = DataSchema.builder("timeZone").field("value", FieldType.INTEGER).build();
        DataRecord number = DataRecord.single(schema, Map.of("value", 12));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(DEVICE_PATH, "timeZone", number, ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Invalid IANA timeZone: 12", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(DEVICE_PATH), eq("timeZone"), any());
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

    private static PlatformObject device() {
        PlatformObject node = new PlatformObject(
                "tz-proof",
                DEVICE_PATH,
                ObjectType.DEVICE,
                "TZ",
                "",
                null
        );
        DataSchema schema = DataSchema.builder("timeZone").field("value", FieldType.STRING).build();
        node.addVariable(new Variable(
                "timeZone",
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of("value", "UTC"))
        ));
        return node;
    }

    private static PlatformObject folder(String path) {
        PlatformObject node = new PlatformObject(
                "devices",
                path,
                ObjectType.DEVICES,
                "Devices",
                "",
                null
        );
        DataSchema schema = DataSchema.builder("timeZone").field("value", FieldType.STRING).build();
        node.addVariable(new Variable(
                "timeZone",
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of("value", "UTC"))
        ));
        return node;
    }

    private static DataRecord zone(String value) {
        DataSchema schema = DataSchema.builder("timeZone").field("value", FieldType.STRING).build();
        return DataRecord.single(schema, Map.of("value", value));
    }
}
