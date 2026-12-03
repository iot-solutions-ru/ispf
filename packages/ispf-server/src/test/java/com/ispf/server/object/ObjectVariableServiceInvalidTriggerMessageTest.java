package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.expression.ExpressionEngine;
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
class ObjectVariableServiceInvalidTriggerMessageTest {

    private static final String ALERT_PATH = "root.platform.alert-rules.trigger-proof";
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

    @Test
    void unreadableTriggerMessageVariableIsRejected() {
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alertNode());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(ALERT_PATH, "triggerMessage", text("{"), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("triggerMessage: Invalid expression: {", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(ALERT_PATH), eq("triggerMessage"), any());
    }

    @Test
    void blankTriggerMessageVariableReachesSetVariableValue() {
        PlatformObject alert = alertNode();
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alert);
        DataRecord blank = text("");
        when(objectManager.setVariableValue(ALERT_PATH, "triggerMessage", blank))
                .thenReturn(alert.getVariable("triggerMessage").orElseThrow());

        VariableDto result = controller().setVariable(
                ALERT_PATH,
                "triggerMessage",
                blank,
                ADMIN,
                HttpHeaders.EMPTY
        );

        assertEquals("triggerMessage", result.name());
        verify(objectManager).setVariableValue(ALERT_PATH, "triggerMessage", blank);
    }

    @Test
    void literalTriggerMessageVariableReachesSetVariableValue() {
        PlatformObject alert = alertNode();
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alert);
        DataRecord literal = text("'alarm'");
        when(objectManager.setVariableValue(ALERT_PATH, "triggerMessage", literal))
                .thenReturn(alert.getVariable("triggerMessage").orElseThrow());

        VariableDto result = controller().setVariable(
                ALERT_PATH,
                "triggerMessage",
                literal,
                ADMIN,
                HttpHeaders.EMPTY
        );

        assertEquals("triggerMessage", result.name());
        verify(objectManager).setVariableValue(ALERT_PATH, "triggerMessage", literal);
    }

    private ObjectVariableController controller() {
        ObjectManagerLockAnswers.install(objectManager);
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
                new ObjectVariableService(
                        objectManager,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        new ExpressionEngine(),
                        null
                ),
                eventCorrelatorService
        );
    }

    private static PlatformObject alertNode() {
        PlatformObject node = new PlatformObject(
                "trigger-proof",
                ALERT_PATH,
                ObjectType.ALERT,
                "Trigger",
                "",
                null
        );
        node.addVariable(new Variable("triggerMessage", textSchema(), true, true, text("")));
        return node;
    }

    private static DataRecord text(String value) {
        return DataRecord.single(textSchema(), Map.of("value", value));
    }

    private static DataSchema textSchema() {
        return DataSchema.builder("triggerMessage").field("value", FieldType.STRING).build();
    }
}
