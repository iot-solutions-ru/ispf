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
class EventFilterObjectServiceInvalidSeverityTest {

    private static final String FILTER_PATH = "root.platform.event-filters.severity-proof";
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
    void minSeverityAboveScaleIsRejected() {
        stub(filter(0, 100));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(FILTER_PATH, "minSeverity", severity("minSeverity", 150), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("minSeverity must be between 0 and 100", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(FILTER_PATH), eq("minSeverity"), any());
    }

    @Test
    void maxSeverityAboveScaleIsRejected() {
        stub(filter(0, 100));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(FILTER_PATH, "maxSeverity", severity("maxSeverity", 150), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("maxSeverity must be between 0 and 100", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(FILTER_PATH), eq("maxSeverity"), any());
    }

    @Test
    void maxSeverityBelowStoredMinIsRejected() {
        stub(filter(80, 100));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(FILTER_PATH, "maxSeverity", severity("maxSeverity", 10), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("minSeverity must not be greater than maxSeverity", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(FILTER_PATH), eq("maxSeverity"), any());
    }

    @Test
    void zeroMinSeverityReachesSetVariableValue() {
        PlatformObject filter = filter(0, 100);
        stub(filter);
        DataRecord zero = severity("minSeverity", 0);
        when(objectManager.setVariableValue(FILTER_PATH, "minSeverity", zero))
                .thenReturn(filter.getVariable("minSeverity").orElseThrow());

        VariableDto result = controller().setVariable(FILTER_PATH, "minSeverity", zero, ADMIN, HttpHeaders.EMPTY);

        assertEquals("minSeverity", result.name());
        verify(objectManager).setVariableValue(FILTER_PATH, "minSeverity", zero);
    }

    private void stub(PlatformObject filter) {
        when(tenantVirtualRootService.toCanonical(FILTER_PATH, ADMIN)).thenReturn(FILTER_PATH);
        when(objectManager.require(FILTER_PATH)).thenReturn(filter);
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
                new EventFilterObjectService(objectManager, structureService, eventFilterMatcher),
                objectVariableService,
                eventCorrelatorService
        );
    }

    private static PlatformObject filter(int min, int max) {
        PlatformObject node = new PlatformObject(
                "severity-proof",
                FILTER_PATH,
                ObjectType.EVENT_FILTER,
                "Severity",
                "",
                null
        );
        node.addVariable(new Variable("minSeverity", schema("minSeverity"), true, true, severity("minSeverity", min)));
        node.addVariable(new Variable("maxSeverity", schema("maxSeverity"), true, true, severity("maxSeverity", max)));
        return node;
    }

    private static DataRecord severity(String name, int value) {
        return DataRecord.single(schema(name), Map.of("value", value));
    }

    private static DataSchema schema(String name) {
        return DataSchema.builder(name).field("value", FieldType.INTEGER).build();
    }
}
