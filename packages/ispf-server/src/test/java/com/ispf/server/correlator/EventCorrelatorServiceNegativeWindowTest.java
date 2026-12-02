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
import com.ispf.server.automation.AutomationTreeService;
import com.ispf.server.correlator.EventCorrelatorService.CreateCorrelatorRequest;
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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventCorrelatorServiceNegativeWindowTest {

    private static final String CORRELATOR_PATH = "root.platform.correlators.window-proof";
    private static final Authentication ADMIN = new UsernamePasswordAuthenticationToken(
            "admin",
            "N/A",
            List.of(new SimpleGrantedAuthority("ROLE_admin"))
    );

    @Mock
    private AutomationTreeService automationTreeService;

    @Mock
    private PlatformTransactionManager transactionManager;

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

    @Test
    void negativeWindowIsRejectedBeforeSave() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().create(request(-3))
        );

        assertEquals("windowSeconds must be >= 0", exception.getMessage());
        verify(automationTreeService, never()).createCorrelator(
                any(),
                any(),
                any(),
                any(),
                any(),
                anyInt(),
                anyInt(),
                anyInt(),
                anyInt(),
                any(),
                any(),
                any(),
                anyBoolean()
        );
    }

    @Test
    void negativeWindowVariableIsRejected() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode("COUNT"));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(CORRELATOR_PATH, "windowSeconds", window(-3), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("windowSeconds must be >= 0", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("windowSeconds"), any());
    }

    @Test
    void zeroWindowVariableReachesSetVariableValue() {
        PlatformObject correlator = correlatorNode("COUNT");
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);
        DataRecord zero = window(0);
        when(objectManager.setVariableValue(CORRELATOR_PATH, "windowSeconds", zero))
                .thenReturn(correlator.getVariable("windowSeconds").orElseThrow());

        VariableDto result = controller().setVariable(
                CORRELATOR_PATH,
                "windowSeconds",
                zero,
                ADMIN,
                HttpHeaders.EMPTY
        );

        assertEquals("windowSeconds", result.name());
        verify(objectManager).setVariableValue(CORRELATOR_PATH, "windowSeconds", zero);
    }

    @Test
    void zeroWindowOnSequenceIsRejected() {
        assertZeroWindowRejected("SEQUENCE", "windowSeconds must be > 0 for SEQUENCE pattern");
    }

    @Test
    void zeroWindowOnWindowPatternIsRejected() {
        assertZeroWindowRejected("WINDOW", "windowSeconds must be > 0 for WINDOW pattern");
    }

    @Test
    void windowVariableOutsideIntRangeIsRejected() {
        PlatformObject node = correlatorNode("COUNT");
        EventCorrelatorService service = service();

        IllegalArgumentException tooSmall = assertThrows(
                IllegalArgumentException.class,
                () -> service.validateExternalWindow(node, "windowSeconds", longWindow(-10_000_000_000L))
        );
        assertEquals("windowSeconds must be >= 0", tooSmall.getMessage());

        IllegalArgumentException tooLarge = assertThrows(
                IllegalArgumentException.class,
                () -> service.validateExternalWindow(node, "windowSeconds", longWindow(10_000_000_000L))
        );
        assertEquals("windowSeconds must be <= " + Integer.MAX_VALUE, tooLarge.getMessage());
    }

    @Test
    void nonIntegralWindowVariableIsRejected() {
        PlatformObject node = correlatorNode("COUNT");
        EventCorrelatorService service = service();

        for (DataRecord value : List.of(
                doubleWindow(-2.5d),
                doubleWindow(30.5d),
                textWindow("30.5"),
                textWindow("-2.5")
        )) {
            IllegalArgumentException exception = assertThrows(
                    IllegalArgumentException.class,
                    () -> service.validateExternalWindow(node, "windowSeconds", value)
            );
            assertEquals("windowSeconds must be an integer", exception.getMessage());
        }
    }

    @Test
    void integralFractionWindowVariableUsesTheIntegerRules() {
        EventCorrelatorService service = service();

        IllegalArgumentException negative = assertThrows(
                IllegalArgumentException.class,
                () -> service.validateExternalWindow(correlatorNode("COUNT"), "windowSeconds", doubleWindow(-1.0d))
        );
        assertEquals("windowSeconds must be >= 0", negative.getMessage());

        IllegalArgumentException zeroOnSequence = assertThrows(
                IllegalArgumentException.class,
                () -> service.validateExternalWindow(correlatorNode("SEQUENCE"), "windowSeconds", textWindow("0.0"))
        );
        assertEquals("windowSeconds must be > 0 for SEQUENCE pattern", zeroOnSequence.getMessage());

        IllegalArgumentException tooLarge = assertThrows(
                IllegalArgumentException.class,
                () -> service.validateExternalWindow(correlatorNode("COUNT"), "windowSeconds", textWindow("1e10"))
        );
        assertEquals("windowSeconds must be <= " + Integer.MAX_VALUE, tooLarge.getMessage());

        service.validateExternalWindow(correlatorNode("COUNT"), "windowSeconds", doubleWindow(30.0d));
    }

    @Test
    void hugeWindowVariableNamesTheBound() {
        EventCorrelatorService service = service();

        IllegalArgumentException tooLarge = assertThrows(
                IllegalArgumentException.class,
                () -> service.validateExternalWindow(correlatorNode("COUNT"), "windowSeconds", doubleWindow(1e20d))
        );
        assertEquals("windowSeconds must be <= " + Integer.MAX_VALUE, tooLarge.getMessage());

        IllegalArgumentException tooLargeText = assertThrows(
                IllegalArgumentException.class,
                () -> service.validateExternalWindow(correlatorNode("COUNT"), "windowSeconds", textWindow("1e20"))
        );
        assertEquals("windowSeconds must be <= " + Integer.MAX_VALUE, tooLargeText.getMessage());

        IllegalArgumentException tooSmall = assertThrows(
                IllegalArgumentException.class,
                () -> service.validateExternalWindow(correlatorNode("COUNT"), "windowSeconds", doubleWindow(-1e20d))
        );
        assertEquals("windowSeconds must be >= 0", tooSmall.getMessage());

        IllegalArgumentException notANumber = assertThrows(
                IllegalArgumentException.class,
                () -> service.validateExternalWindow(correlatorNode("COUNT"), "windowSeconds", textWindow("NaN"))
        );
        assertEquals("windowSeconds must be an integer", notANumber.getMessage());
    }

    private void assertZeroWindowRejected(String pattern, String message) {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode(pattern));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(CORRELATOR_PATH, "windowSeconds", window(0), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals(message, exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("windowSeconds"), any());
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
                service()
        );
    }

    private EventCorrelatorService service() {
        return new EventCorrelatorService(
                automationTreeService,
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
        );
    }

    private static PlatformObject correlatorNode(String pattern) {
        PlatformObject node = new PlatformObject(
                "window-proof",
                CORRELATOR_PATH,
                ObjectType.CORRELATOR,
                "Window",
                "",
                null
        );
        DataSchema patternSchema = DataSchema.builder("patternType").field("value", FieldType.STRING).build();
        node.addVariable(new Variable(
                "patternType",
                patternSchema,
                true,
                true,
                DataRecord.single(patternSchema, Map.of("value", pattern))
        ));
        node.addVariable(new Variable("windowSeconds", windowSchema(), true, true, window(60)));
        return node;
    }

    private static CreateCorrelatorRequest request(int windowSeconds) {
        return new CreateCorrelatorRequest(
                "window-proof",
                "",
                CorrelatorPatternType.COUNT,
                "corr-probe",
                null,
                windowSeconds,
                1,
                0,
                0,
                CorrelatorActionType.SEND_WEBHOOK,
                "http://127.0.0.1:9/hook",
                "",
                false
        );
    }

    private static DataRecord window(int value) {
        return DataRecord.single(windowSchema(), Map.of("value", value));
    }

    private static DataRecord longWindow(long value) {
        DataSchema schema = DataSchema.builder("windowSeconds").field("value", FieldType.LONG).build();
        return DataRecord.single(schema, Map.of("value", value));
    }

    private static DataRecord doubleWindow(double value) {
        DataSchema schema = DataSchema.builder("windowSeconds").field("value", FieldType.DOUBLE).build();
        return DataRecord.single(schema, Map.of("value", value));
    }

    private static DataRecord textWindow(String value) {
        DataSchema schema = DataSchema.builder("windowSeconds").field("value", FieldType.STRING).build();
        return DataRecord.single(schema, Map.of("value", value));
    }

    private static DataSchema windowSchema() {
        return DataSchema.builder("windowSeconds").field("value", FieldType.INTEGER).build();
    }
}
