package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.api.ObjectVariableController;
import com.ispf.server.api.dto.VariableDto;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.correlator.EventCorrelatorService;
import com.ispf.server.eventfilter.EventFilterObjectService;
import com.ispf.server.federation.FederationProxyService;
import com.ispf.server.security.PlatformUserService;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableMemberAccessService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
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
class ObjectVariableServiceMissingWatchTest {

    private static final String ALERT_PATH = "root.platform.alert-rules.watch-proof";
    private static final String DEVICE_PATH = "root.platform.devices.cond-proof";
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
    private EventCorrelatorService eventCorrelatorService;

    @InjectMocks
    private ObjectVariableService variableService;

    @Test
    void missingWatchVariableIsRejected() {
        stubAlert();
        stubDevice();

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(ALERT_PATH, "watchVariable", text("noSuchWatch"), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Unknown watchVariable: noSuchWatch", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(ALERT_PATH), eq("watchVariable"), any());
    }

    @Test
    void blankWatchVariableIsRejected() {
        stubAlert();

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(ALERT_PATH, "watchVariable", text(""), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("watchVariable is required", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(ALERT_PATH), eq("watchVariable"), any());
    }

    @Test
    void nonStringWatchVariableIsRejected() {
        stubAlert();
        DataSchema numberSchema = DataSchema.builder("watchVariable").field("value", FieldType.INTEGER).build();
        DataRecord number = DataRecord.single(numberSchema, Map.of("value", 7));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(ALERT_PATH, "watchVariable", number, ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("watchVariable must be a string", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(ALERT_PATH), eq("watchVariable"), any());
    }

    @Test
    void existingWatchVariableReachesSetVariableValue() {
        PlatformObject alert = stubAlert();
        stubDevice();
        DataRecord watch = text("temp");
        when(objectManager.setVariableValue(ALERT_PATH, "watchVariable", watch))
                .thenReturn(alert.getVariable("watchVariable").orElseThrow());

        VariableDto result = controller().setVariable(
                ALERT_PATH,
                "watchVariable",
                watch,
                ADMIN,
                HttpHeaders.EMPTY
        );

        assertEquals("watchVariable", result.name());
        verify(objectManager).setVariableValue(ALERT_PATH, "watchVariable", watch);
    }

    private PlatformObject stubAlert() {
        PlatformObject alert = alertNode();
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alert);
        return alert;
    }

    private void stubDevice() {
        when(objectManager.require(DEVICE_PATH)).thenReturn(deviceNode());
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
                variableService,
                eventCorrelatorService
        );
    }

    private static PlatformObject alertNode() {
        PlatformObject node = new PlatformObject(
                "watch-proof",
                ALERT_PATH,
                ObjectType.ALERT,
                "Watch",
                "",
                null
        );
        node.addVariable(new Variable("targetObjectPath", textSchema("targetObjectPath"), true, true, text(DEVICE_PATH)));
        node.addVariable(new Variable("watchVariable", textSchema("watchVariable"), true, true, text("temp")));
        return node;
    }

    private static PlatformObject deviceNode() {
        PlatformObject node = new PlatformObject(
                "cond-proof",
                DEVICE_PATH,
                ObjectType.DEVICE,
                "Device",
                "",
                null
        );
        node.addVariable(new Variable("temp", textSchema("temp"), true, true, text("1")));
        return node;
    }

    private static DataRecord text(String value) {
        return DataRecord.single(textSchema("watch"), Map.of("value", value));
    }

    private static DataSchema textSchema(String name) {
        return DataSchema.builder(name).field("value", FieldType.STRING).build();
    }
}
