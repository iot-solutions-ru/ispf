package com.ispf.server.correlator;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.api.ObjectVariableController;
import com.ispf.server.api.dto.VariableDto;
import com.ispf.server.audit.AuditEventService;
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
import org.springframework.transaction.PlatformTransactionManager;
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
class EventCorrelatorServiceNonPositiveMinOccurrencesTest {

    private static final String PATH = "root.platform.correlators.occ-proof";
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
    private PlatformTransactionManager transactionManager;

    @Test
    void zeroMinOccurrencesIsRejected() {
        stub(correlator());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(PATH, "minOccurrences", occurrences(0), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("minOccurrences must be >= 1", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(PATH), eq("minOccurrences"), any());
    }

    @Test
    void negativeMinOccurrencesIsRejected() {
        reject(occurrences(-1), "minOccurrences must be >= 1");
    }

    @Test
    void zeroTextMinOccurrencesIsRejected() {
        reject(DataRecord.single(schema(), Map.of("value", "0")), "minOccurrences must be >= 1");
    }

    @Test
    void nonIntegralMinOccurrencesIsRejected() {
        DataSchema schema = DataSchema.builder("minOccurrences").field("value", FieldType.DOUBLE).build();
        reject(DataRecord.single(schema, Map.of("value", 1.5d)), "minOccurrences must be an integer");
    }

    @Test
    void fractionalZeroMinOccurrencesIsRejected() {
        DataSchema schema = DataSchema.builder("minOccurrences").field("value", FieldType.DOUBLE).build();
        reject(DataRecord.single(schema, Map.of("value", 0.0d)), "minOccurrences must be >= 1");
    }

    @Test
    void minOccurrencesAboveIntRangeIsRejected() {
        DataSchema schema = DataSchema.builder("minOccurrences").field("value", FieldType.LONG).build();
        reject(
                DataRecord.single(schema, Map.of("value", Integer.MAX_VALUE + 1L)),
                "minOccurrences must be <= " + Integer.MAX_VALUE
        );
    }

    @Test
    void zeroMinOccurrencesOnAnotherObjectTypeIsStored() {
        PlatformObject device = new PlatformObject("occ-proof", PATH, ObjectType.DEVICE, "Device", "", null);
        DataRecord zero = occurrences(0);
        device.addVariable(new Variable("minOccurrences", schema(), true, true, occurrences(1)));
        stub(device);
        when(objectManager.setVariableValue(PATH, "minOccurrences", zero))
                .thenReturn(device.getVariable("minOccurrences").orElseThrow());

        VariableDto result = controller().setVariable(PATH, "minOccurrences", zero, ADMIN, HttpHeaders.EMPTY);

        assertEquals("minOccurrences", result.name());
        verify(objectManager).setVariableValue(PATH, "minOccurrences", zero);
    }

    @Test
    void oneMinOccurrencesReachesSetVariableValue() {
        PlatformObject node = correlator();
        stub(node);
        DataRecord one = occurrences(1);
        when(objectManager.setVariableValue(PATH, "minOccurrences", one))
                .thenReturn(node.getVariable("minOccurrences").orElseThrow());

        VariableDto result = controller().setVariable(PATH, "minOccurrences", one, ADMIN, HttpHeaders.EMPTY);

        assertEquals("minOccurrences", result.name());
        verify(objectManager).setVariableValue(PATH, "minOccurrences", one);
    }

    @Test
    void nonIntegralTextMinOccurrencesIsRejected() {
        DataSchema schema = DataSchema.builder("minOccurrences").field("value", FieldType.STRING).build();
        reject(DataRecord.single(schema, Map.of("value", "1.5")), "minOccurrences must be an integer");
        reject(DataRecord.single(schema, Map.of("value", "NaN")), "minOccurrences must be an integer");
    }

    @Test
    void hugeMinOccurrencesNamesTheBound() {
        DataSchema doubles = DataSchema.builder("minOccurrences").field("value", FieldType.DOUBLE).build();
        reject(DataRecord.single(doubles, Map.of("value", 1e20d)), "minOccurrences must be <= " + Integer.MAX_VALUE);
        reject(DataRecord.single(doubles, Map.of("value", -1e20d)), "minOccurrences must be >= 1");
        DataSchema strings = DataSchema.builder("minOccurrences").field("value", FieldType.STRING).build();
        reject(DataRecord.single(strings, Map.of("value", "1e20")), "minOccurrences must be <= " + Integer.MAX_VALUE);
    }

    private void reject(DataRecord value, String message) {
        stub(correlator());
        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(PATH, "minOccurrences", value, ADMIN, HttpHeaders.EMPTY)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals(message, exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(PATH), eq("minOccurrences"), any());
    }

    private void stub(PlatformObject node) {
        when(tenantVirtualRootService.toCanonical(PATH, ADMIN)).thenReturn(PATH);
        when(objectManager.require(PATH)).thenReturn(node);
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
                new EventCorrelatorService(
                        null, null, null, null, null, null, null, null, null, null, null, null, null, transactionManager
                )
        );
    }

    private static PlatformObject correlator() {
        PlatformObject node = new PlatformObject("occ-proof", PATH, ObjectType.CORRELATOR, "Occurrences", "", null);
        node.addVariable(new Variable("minOccurrences", schema(), true, true, occurrences(1)));
        return node;
    }

    private static DataRecord occurrences(int value) {
        return DataRecord.single(schema(), Map.of("value", value));
    }

    private static DataSchema schema() {
        return DataSchema.builder("minOccurrences").field("value", FieldType.INTEGER).build();
    }
}
