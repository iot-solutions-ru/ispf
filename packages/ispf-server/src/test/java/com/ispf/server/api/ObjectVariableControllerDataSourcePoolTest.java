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
class ObjectVariableControllerDataSourcePoolTest {

    private static final String PATH = "root.platform.data-sources.ds-proof";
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
    void negativePoolSizeIsRejected() {
        reject(-1);
    }

    @Test
    void zeroPoolSizeIsRejected() {
        reject(0);
    }

    @Test
    void poolSizeBelowIntegerMinIsRejected() {
        when(tenantVirtualRootService.toCanonical(PATH, ADMIN)).thenReturn(PATH);
        when(objectManager.require(PATH)).thenReturn(dataSource());
        DataSchema schema = DataSchema.builder("poolSize").field("value", FieldType.LONG).build();
        DataRecord value = DataRecord.single(schema, Map.of("value", -4294967295L));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(PATH, "poolSize", value, ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("poolSize must be positive", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(PATH), eq("poolSize"), any());
    }

    @Test
    void positivePoolSizeReachesSetVariableValue() {
        PlatformObject source = dataSource();
        when(tenantVirtualRootService.toCanonical(PATH, ADMIN)).thenReturn(PATH);
        when(objectManager.require(PATH)).thenReturn(source);
        DataRecord value = pool(5);
        when(objectManager.setVariableValue(PATH, "poolSize", value))
                .thenReturn(source.getVariable("poolSize").orElseThrow());

        controller().setVariable(PATH, "poolSize", value, ADMIN, HttpHeaders.EMPTY);

        verify(objectManager).setVariableValue(PATH, "poolSize", value);
    }

    private void reject(int poolSize) {
        when(tenantVirtualRootService.toCanonical(PATH, ADMIN)).thenReturn(PATH);
        when(objectManager.require(PATH)).thenReturn(dataSource());
        DataRecord value = pool(poolSize);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(PATH, "poolSize", value, ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("poolSize must be positive", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(PATH), eq("poolSize"), any());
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

    private static PlatformObject dataSource() {
        PlatformObject node = new PlatformObject(
                "ds-proof",
                PATH,
                ObjectType.DATA_SOURCE,
                "ds-proof",
                "",
                null
        );
        DataSchema schema = DataSchema.builder("poolSize").field("value", FieldType.INTEGER).build();
        node.addVariable(new Variable(
                "poolSize",
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of("value", 5))
        ));
        return node;
    }

    private static DataRecord pool(int value) {
        DataSchema schema = DataSchema.builder("poolSize").field("value", FieldType.INTEGER).build();
        return DataRecord.single(schema, Map.of("value", value));
    }
}
