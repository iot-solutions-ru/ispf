package com.ispf.server.eventfilter;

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
import com.ispf.server.eventfilter.EventFilterObjectService.EventFilterDefinition;
import com.ispf.server.federation.FederationProxyService;
import com.ispf.server.object.ObjectEditLeaseService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.object.ObjectVariableService;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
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
class EventFilterObjectServiceNegativeWindowTest {

    private static final String FILTER_PATH = "root.platform.event-filters.window-proof";
    private static final DataSchema WINDOW_SCHEMA = DataSchema.builder("timeWindowMs")
            .field("value", FieldType.INTEGER)
            .build();
    private static final Authentication ADMIN = new UsernamePasswordAuthenticationToken(
            "admin",
            "N/A",
            List.of(new SimpleGrantedAuthority("ROLE_admin"))
    );

    @Mock
    private ObjectManager objectManager;

    @Mock
    private SystemObjectStructureService structureService;

    @Mock
    private EventFilterMatcher eventFilterMatcher;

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
    private ObjectVariableService objectVariableService;

    @Mock
    private EventCorrelatorService eventCorrelatorService;

    @Test
    void negativeWindowVariableIsRejected() {
        stubControllerWrite(filterNode());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(FILTER_PATH, "timeWindowMs", window(-3), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("timeWindowMs must not be negative", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(FILTER_PATH), eq("timeWindowMs"), any());
    }

    @Test
    void windowAboveIntegerMaxIsRejected() {
        stubControllerWrite(filterNode());
        DataSchema longSchema = DataSchema.builder("timeWindowMs").field("value", FieldType.LONG).build();
        DataRecord tooLarge = DataRecord.single(longSchema, Map.of("value", Integer.MAX_VALUE + 1L));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(FILTER_PATH, "timeWindowMs", tooLarge, ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("timeWindowMs must not exceed " + Integer.MAX_VALUE, exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(FILTER_PATH), eq("timeWindowMs"), any());
    }

    @Test
    void zeroWindowVariableStaysAllowed() {
        PlatformObject filter = filterNode();
        stubControllerWrite(filter);
        DataRecord zero = window(0);
        when(objectManager.setVariableValue(FILTER_PATH, "timeWindowMs", zero))
                .thenReturn(filter.getVariable("timeWindowMs").orElseThrow());

        VariableDto result = controller().setVariable(FILTER_PATH, "timeWindowMs", zero, ADMIN, HttpHeaders.EMPTY);

        assertEquals("timeWindowMs", result.name());
        verify(objectManager).setVariableValue(FILTER_PATH, "timeWindowMs", zero);
    }

    @Test
    void windowAtIntegerMaxStaysAllowed() {
        PlatformObject filter = filterNode();
        stubControllerWrite(filter);
        DataSchema longSchema = DataSchema.builder("timeWindowMs").field("value", FieldType.LONG).build();
        DataRecord atLimit = DataRecord.single(longSchema, Map.of("value", (long) Integer.MAX_VALUE));
        when(objectManager.setVariableValue(FILTER_PATH, "timeWindowMs", atLimit))
                .thenReturn(filter.getVariable("timeWindowMs").orElseThrow());

        controller().setVariable(FILTER_PATH, "timeWindowMs", atLimit, ADMIN, HttpHeaders.EMPTY);

        verify(objectManager).setVariableValue(FILTER_PATH, "timeWindowMs", atLimit);
    }

    @Test
    void negativeWindowIsRejectedBeforeSave() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().upsert(definition(-10))
        );

        assertEquals("timeWindowMs must not be negative", exception.getMessage());
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
        verify(objectManager, never()).setVariableValue(any(), any(), any());
    }

    private EventFilterObjectService service() {
        return new EventFilterObjectService(objectManager, structureService, eventFilterMatcher);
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
                service(),
                objectVariableService,
                eventCorrelatorService
        );
    }

    private void stubControllerWrite(PlatformObject filter) {
        when(tenantVirtualRootService.toCanonical(FILTER_PATH, ADMIN)).thenReturn(FILTER_PATH);
        when(objectManager.require(FILTER_PATH)).thenReturn(filter);
    }

    private static PlatformObject filterNode() {
        PlatformObject node = new PlatformObject(
                "window-proof",
                FILTER_PATH,
                ObjectType.EVENT_FILTER,
                "Window",
                "",
                null
        );
        node.addVariable(new Variable("timeWindowMs", WINDOW_SCHEMA, true, true, window(60000)));
        return node;
    }

    private static EventFilterDefinition definition(long timeWindowMs) {
        return new EventFilterDefinition(
                "",
                "wave-filter",
                "Wave",
                "proof",
                "*",
                "root.platform.**",
                0L,
                100L,
                timeWindowMs,
                "",
                false
        );
    }

    private static DataRecord window(int value) {
        return DataRecord.single(WINDOW_SCHEMA, Map.of("value", value));
    }
}
