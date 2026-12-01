package com.ispf.server.alert;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.alert.AlertRuleService.CreateAlertRuleRequest;
import com.ispf.server.api.ObjectVariableController;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.correlator.EventCorrelatorService;
import com.ispf.server.eventfilter.EventFilterObjectService;
import com.ispf.server.automation.AutomationTreeService;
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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AlertRuleServiceNegativeTimingTest {

    private static final String ALERT_PATH = "root.platform.alert-rules.timing-proof";
    private static final Authentication ADMIN = new UsernamePasswordAuthenticationToken(
            "admin",
            "N/A",
            List.of(new SimpleGrantedAuthority("ROLE_admin"))
    );

    @Mock
    private AutomationTreeService automationTreeService;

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

    @Test
    void negativeDelayIsRejectedBeforeSave() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().create(request(-5, 0, 0))
        );

        assertEquals("delaySeconds must not be negative", exception.getMessage());
        verifyNoInteractions(automationTreeService);
    }

    @Test
    void negativePollIntervalIsRejectedBeforeSave() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().create(request(0, -1, 0))
        );

        assertEquals("pollIntervalMs must not be negative", exception.getMessage());
        verifyNoInteractions(automationTreeService);
    }

    @Test
    void negativeDeactivateDelayIsRejectedBeforeSave() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().create(request(0, 0, -5))
        );

        assertEquals("deactivateDelaySeconds must not be negative", exception.getMessage());
        verifyNoInteractions(automationTreeService);
    }

    @Test
    void negativeDelayVariableIsRejected() {
        assertVariableRejected("delaySeconds", "delaySeconds must not be negative");
    }

    @Test
    void negativePollIntervalVariableIsRejected() {
        assertVariableRejected("pollIntervalMs", "pollIntervalMs must not be negative");
    }

    @Test
    void negativeDeactivateDelayVariableIsRejected() {
        assertVariableRejected("deactivateDelaySeconds", "deactivateDelaySeconds must not be negative");
    }

    @Test
    void zeroTimingVariablesStayAllowed() {
        PlatformObject alert = alertNode();
        assertDoesNotThrow(() -> AlertRuleService.validateExternalTiming(alert, "delaySeconds", timing(0)));
        assertDoesNotThrow(() -> AlertRuleService.validateExternalTiming(alert, "pollIntervalMs", timing(0)));
        assertDoesNotThrow(() -> AlertRuleService.validateExternalTiming(alert, "deactivateDelaySeconds", timing(0)));
    }

    private void assertVariableRejected(String name, String message) {
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alertNode());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(ALERT_PATH, name, timing(-3), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals(message, exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(ALERT_PATH), eq(name), any());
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
                new ObjectVariableService(null, null, null, null, null, null, null, null),
                eventCorrelatorService
        );
    }

    private AlertRuleService service() {
        return new AlertRuleService(
                automationTreeService,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
    }

    private static PlatformObject alertNode() {
        PlatformObject node = new PlatformObject(
                "timing-proof",
                ALERT_PATH,
                ObjectType.ALERT,
                "Timing",
                "",
                null
        );
        node.addVariable(new Variable("delaySeconds", timingSchema("delaySeconds"), true, true, timing(0)));
        node.addVariable(new Variable("pollIntervalMs", timingSchema("pollIntervalMs"), true, true, timing(0)));
        node.addVariable(new Variable("deactivateDelaySeconds", timingSchema("deactivateDelaySeconds"), true, true, timing(0)));
        return node;
    }

    private static CreateAlertRuleRequest request(int delaySeconds, int pollIntervalMs, int deactivateDelaySeconds) {
        return new CreateAlertRuleRequest(
                "alert-proof",
                "root.platform.devices.alert-proof",
                "temp",
                "self.temp[\"value\"] > 1000",
                "alert-probe",
                null,
                false,
                false,
                delaySeconds,
                false,
                "HIGH",
                false,
                null,
                null,
                null,
                null,
                deactivateDelaySeconds,
                pollIntervalMs,
                null,
                null
        );
    }

    private static DataRecord timing(int value) {
        return DataRecord.single(timingSchema("timing"), Map.of("value", value));
    }

    private static DataSchema timingSchema(String name) {
        return DataSchema.builder(name).field("value", FieldType.INTEGER).build();
    }
}
