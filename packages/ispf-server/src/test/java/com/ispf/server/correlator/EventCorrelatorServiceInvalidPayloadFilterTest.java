package com.ispf.server.correlator;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.expression.ExpressionEngine;
import com.ispf.server.api.ObjectVariableController;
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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventCorrelatorServiceInvalidPayloadFilterTest {

    private static final String CORRELATOR_PATH = "root.platform.correlators.payload-proof";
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
    void unreadablePayloadFilterIsRejectedBeforeSave() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().create(request("1 +"))
        );

        assertTrue(exception.getMessage().startsWith("payloadFilterExpr: Invalid expression: 1 +"));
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
    void readablePayloadFilterIsSaved() {
        service().create(request("true"));

        verify(automationTreeService).createCorrelator(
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
                org.mockito.ArgumentMatchers.eq("true"),
                anyBoolean()
        );
    }

    @Test
    void unreadablePayloadVariableIsRejected() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(CORRELATOR_PATH, "payloadFilterExpr", text("1 +"), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("payloadFilterExpr: Invalid expression: 1 +", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("payloadFilterExpr"), any());
    }

    @Test
    void blankPayloadVariableStaysAllowed() {
        assertDoesNotThrow(() -> service().validateExternalPayloadFilter(correlatorNode(), "payloadFilterExpr", text("")));
        assertDoesNotThrow(() -> service().validateExternalPayloadFilter(correlatorNode(), "payloadFilterExpr", text("false")));
    }

    @Test
    void blankPayloadVariableReachesSetVariableValue() {
        assertPayloadVariableIsStored("");
    }

    @Test
    void falsePayloadVariableReachesSetVariableValue() {
        assertPayloadVariableIsStored("false");
    }

    private void assertPayloadVariableIsStored(String expression) {
        PlatformObject node = correlatorNode();
        DataRecord value = text(expression);
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(node);
        when(objectManager.setVariableValue(CORRELATOR_PATH, "payloadFilterExpr", value))
                .thenReturn(node.getVariable("payloadFilterExpr").orElseThrow());

        assertDoesNotThrow(() -> controller().setVariable(CORRELATOR_PATH, "payloadFilterExpr", value, ADMIN, HttpHeaders.EMPTY));

        verify(objectManager).setVariableValue(CORRELATOR_PATH, "payloadFilterExpr", value);
    }

    private EventCorrelatorService service() {
        return new EventCorrelatorService(
                automationTreeService,
                null,
                null,
                null,
                null,
                null,
                new ExpressionEngine(),
                null,
                null,
                null,
                null,
                null,
                null,
                transactionManager
        );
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

    private static PlatformObject correlatorNode() {
        PlatformObject node = new PlatformObject(
                "payload-proof",
                CORRELATOR_PATH,
                ObjectType.CORRELATOR,
                "Payload",
                "",
                null
        );
        node.addVariable(new Variable("payloadFilterExpr", textSchema(), true, true, text("false")));
        return node;
    }

    private static DataRecord text(String value) {
        return DataRecord.single(textSchema(), Map.of("value", value));
    }

    private static DataSchema textSchema() {
        return DataSchema.builder("payloadFilterExpr").field("value", FieldType.STRING).build();
    }

    private static CreateCorrelatorRequest request(String payloadFilterExpr) {
        return new CreateCorrelatorRequest(
                "corr-proof",
                "",
                CorrelatorPatternType.COUNT,
                "corr-probe",
                null,
                60,
                1,
                0,
                0,
                CorrelatorActionType.SEND_WEBHOOK,
                "http://127.0.0.1:9/hook",
                payloadFilterExpr,
                false
        );
    }
}
