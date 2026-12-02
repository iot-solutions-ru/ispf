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
class EventCorrelatorServiceNegativeCooldownTest {

    private static final String PATH = "root.platform.correlators.cooldown-proof";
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
    void negativeCooldownIsRejected() {
        reject("cooldownSeconds", -3, "cooldownSeconds must not be negative");
    }

    @Test
    void negativeSequenceGapIsRejected() {
        reject("sequenceGapSeconds", -3, "sequenceGapSeconds must not be negative");
    }

    @Test
    void zeroCooldownReachesSetVariableValue() {
        accept("cooldownSeconds", seconds("cooldownSeconds", 0));
    }

    @Test
    void zeroSequenceGapReachesSetVariableValue() {
        accept("sequenceGapSeconds", seconds("sequenceGapSeconds", 0));
    }

    @Test
    void cooldownAboveIntRangeIsRejected() {
        DataSchema schema = DataSchema.builder("cooldownSeconds").field("value", FieldType.LONG).build();
        DataRecord tooLarge = DataRecord.single(schema, Map.of("value", Integer.MAX_VALUE + 1L));
        rejectRecord("cooldownSeconds", tooLarge, "cooldownSeconds must be <= " + Integer.MAX_VALUE);
    }

    @Test
    void negativeFractionalCooldownIsRejected() {
        DataSchema schema = DataSchema.builder("cooldownSeconds").field("value", FieldType.DOUBLE).build();
        DataRecord fraction = DataRecord.single(schema, Map.of("value", -3.0));
        rejectRecord("cooldownSeconds", fraction, "cooldownSeconds must not be negative");
    }

    @Test
    void nonIntegralCooldownIsRejected() {
        DataSchema schema = DataSchema.builder("cooldownSeconds").field("value", FieldType.DOUBLE).build();
        DataRecord fraction = DataRecord.single(schema, Map.of("value", 2.5));
        rejectRecord("cooldownSeconds", fraction, "cooldownSeconds must be an integer");
    }

    @Test
    void hugeCooldownNamesTheBound() {
        DataSchema schema = DataSchema.builder("cooldownSeconds").field("value", FieldType.DOUBLE).build();
        rejectRecord(
                "cooldownSeconds",
                DataRecord.single(schema, Map.of("value", 1e20)),
                "cooldownSeconds must be <= " + Integer.MAX_VALUE
        );
        rejectRecord(
                "cooldownSeconds",
                DataRecord.single(schema, Map.of("value", -1e20)),
                "cooldownSeconds must not be negative"
        );
    }

    @Test
    void notANumberCooldownIsRejected() {
        DataSchema schema = DataSchema.builder("cooldownSeconds").field("value", FieldType.STRING).build();
        rejectRecord(
                "cooldownSeconds",
                DataRecord.single(schema, Map.of("value", "NaN")),
                "cooldownSeconds must be an integer"
        );
    }

    @Test
    void negativeCooldownOnAnotherObjectTypeIsStored() {
        PlatformObject device = new PlatformObject(
                "cooldown-proof",
                PATH,
                ObjectType.DEVICE,
                "Device",
                "",
                null
        );
        DataRecord negative = seconds("cooldownSeconds", -3);
        device.addVariable(new Variable("cooldownSeconds", schema("cooldownSeconds"), true, true, seconds("cooldownSeconds", 0)));
        stub(device);
        when(objectManager.setVariableValue(PATH, "cooldownSeconds", negative))
                .thenReturn(device.getVariable("cooldownSeconds").orElseThrow());

        VariableDto result = controller().setVariable(PATH, "cooldownSeconds", negative, ADMIN, HttpHeaders.EMPTY);

        assertEquals("cooldownSeconds", result.name());
        verify(objectManager).setVariableValue(PATH, "cooldownSeconds", negative);
    }

    private void reject(String name, int value, String message) {
        rejectRecord(name, seconds(name, value), message);
    }

    private void rejectRecord(String name, DataRecord value, String message) {
        stub(correlator());
        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(PATH, name, value, ADMIN, HttpHeaders.EMPTY)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals(message, exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(PATH), eq(name), any());
    }

    private void accept(String name, DataRecord value) {
        PlatformObject node = correlator();
        stub(node);
        when(objectManager.setVariableValue(PATH, name, value))
                .thenReturn(node.getVariable(name).orElseThrow());

        VariableDto result = controller().setVariable(PATH, name, value, ADMIN, HttpHeaders.EMPTY);

        assertEquals(name, result.name());
        verify(objectManager).setVariableValue(PATH, name, value);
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
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        transactionManager
                )
        );
    }

    private static PlatformObject correlator() {
        PlatformObject node = new PlatformObject(
                "cooldown-proof",
                PATH,
                ObjectType.CORRELATOR,
                "Cooldown",
                "",
                null
        );
        node.addVariable(new Variable("cooldownSeconds", schema("cooldownSeconds"), true, true, seconds("cooldownSeconds", 0)));
        node.addVariable(new Variable("sequenceGapSeconds", schema("sequenceGapSeconds"), true, true, seconds("sequenceGapSeconds", 0)));
        return node;
    }

    private static DataRecord seconds(String name, int value) {
        return DataRecord.single(schema(name), Map.of("value", value));
    }

    private static DataSchema schema(String name) {
        return DataSchema.builder(name).field("value", FieldType.INTEGER).build();
    }
}
