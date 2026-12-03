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
import com.ispf.server.config.NotificationProperties;
import com.ispf.server.eventfilter.EventFilterObjectService;
import com.ispf.server.federation.FederationProxyService;
import com.ispf.server.notification.NotificationDispatchService;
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

import java.util.HashMap;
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
class EventCorrelatorServiceInvalidActionTargetVariableTest {

    private static final String CORRELATOR_PATH = "root.platform.correlators.sms-proof";
    private static final String VALID_TARGET = "79001234567|alarm";
    private static final String VALID_EMAIL_TARGET = "ops@example.com|alarm|body";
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
    void invalidSmsTargetVariableIsRejected() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode("SEND_SMS", VALID_TARGET));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        "actionTarget",
                        text("actionTarget", "not-a-phone"),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("SMS target format: msisdn|body", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("actionTarget"), any());
    }

    @Test
    void smsActionTypeWithInvalidStoredTargetIsRejected() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode("SEND_WEBHOOK", "not-a-phone"));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        "actionType",
                        text("actionType", "SEND_SMS"),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("SMS target format: msisdn|body", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("actionType"), any());
    }

    @Test
    void validSmsTargetReachesSetVariableValue() {
        PlatformObject correlator = correlatorNode("SEND_SMS", "not-a-phone");
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);
        DataRecord valid = text("actionTarget", VALID_TARGET);
        when(objectManager.setVariableValue(CORRELATOR_PATH, "actionTarget", valid))
                .thenReturn(correlator.getVariable("actionTarget").orElseThrow());

        VariableDto result = controller().setVariable(
                CORRELATOR_PATH,
                "actionTarget",
                valid,
                ADMIN,
                HttpHeaders.EMPTY
        );

        assertEquals("actionTarget", result.name());
        verify(objectManager).setVariableValue(CORRELATOR_PATH, "actionTarget", valid);
    }

    @Test
    void emptySmsTargetIsRejected() {
        assertTargetRejected("SEND_SMS", VALID_TARGET, "");
    }

    @Test
    void blankSmsTargetIsRejected() {
        assertTargetRejected("SEND_SMS", VALID_TARGET, "   ");
    }

    @Test
    void emptyEmailTargetIsRejected() {
        assertTargetRejected("SEND_EMAIL", VALID_EMAIL_TARGET, "");
    }

    @Test
    void blankEmailTargetIsRejected() {
        assertTargetRejected("SEND_EMAIL", VALID_EMAIL_TARGET, " \t ");
    }

    @Test
    void emptyTargetIsRejectedWhenNotificationChecksAreAbsent() {
        PlatformObject correlator = correlatorNode("SEND_SMS", VALID_TARGET);
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller(service(null)).setVariable(
                        CORRELATOR_PATH,
                        "actionTarget",
                        text("actionTarget", ""),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("actionTarget is required", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("actionTarget"), any());
    }

    @Test
    void nullTargetIsRejectedForSmsAndEmail() {
        assertNullTargetRejected("SEND_SMS", VALID_TARGET);
        assertNullTargetRejected("SEND_EMAIL", VALID_EMAIL_TARGET);
    }

    @Test
    void nullTargetIsRejectedForWebhook() {
        assertNullTargetRejected("SEND_WEBHOOK", "https://8.8.8.8/hook");
    }

    @Test
    void numericTargetIsCheckedAsTheStoredText() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode("SEND_SMS", VALID_TARGET));
        DataSchema numberSchema = DataSchema.builder("actionTarget").field("value", FieldType.INTEGER).build();
        DataRecord number = DataRecord.single(numberSchema, Map.of("value", 5));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(CORRELATOR_PATH, "actionTarget", number, ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("SMS target format: msisdn|body", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("actionTarget"), any());
    }

    @Test
    void smsActionTypeWithBlankStoredTargetIsRejected() {
        assertActionTypeRejected("SEND_SMS");
    }

    @Test
    void emailActionTypeWithBlankStoredTargetIsRejected() {
        assertActionTypeRejected("SEND_EMAIL");
    }

    @Test
    void validEmailTargetReachesSetVariableValue() {
        PlatformObject correlator = correlatorNode("SEND_EMAIL", "not-an-email");
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);
        DataRecord valid = text("actionTarget", VALID_EMAIL_TARGET);
        when(objectManager.setVariableValue(CORRELATOR_PATH, "actionTarget", valid))
                .thenReturn(correlator.getVariable("actionTarget").orElseThrow());

        VariableDto result = controller().setVariable(
                CORRELATOR_PATH,
                "actionTarget",
                valid,
                ADMIN,
                HttpHeaders.EMPTY
        );

        assertEquals("actionTarget", result.name());
        verify(objectManager).setVariableValue(CORRELATOR_PATH, "actionTarget", valid);
    }

    @Test
    void invalidEmailTargetVariableIsRejected() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode("SEND_EMAIL", "ops@example.com|alarm|body"));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        "actionTarget",
                        text("actionTarget", "not-an-email"),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Email target format: to@host|subject|body", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("actionTarget"), any());
    }

    @Test
    void emailActionTypeWithInvalidStoredTargetIsRejected() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode("SEND_WEBHOOK", "not-an-email"));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        "actionType",
                        text("actionType", "SEND_EMAIL"),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Email target format: to@host|subject|body", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("actionType"), any());
    }

    @Test
    void invalidSmsTargetIsStoredWhenNotificationChecksAreAbsent() {
        PlatformObject correlator = correlatorNode("SEND_SMS", VALID_TARGET);
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);
        DataRecord invalid = text("actionTarget", "not-a-phone");
        when(objectManager.setVariableValue(CORRELATOR_PATH, "actionTarget", invalid))
                .thenReturn(correlator.getVariable("actionTarget").orElseThrow());

        controller(service(null)).setVariable(CORRELATOR_PATH, "actionTarget", invalid, ADMIN, HttpHeaders.EMPTY);

        verify(objectManager).setVariableValue(CORRELATOR_PATH, "actionTarget", invalid);
    }

    private void assertTargetRejected(String actionType, String storedTarget, String written) {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode(actionType, storedTarget));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        "actionTarget",
                        text("actionTarget", written),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("actionTarget is required", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("actionTarget"), any());
    }

    private void assertNullTargetRejected(String actionType, String storedTarget) {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode(actionType, storedTarget));
        Map<String, Object> row = new HashMap<>();
        row.put("value", null);
        DataRecord nullValue = DataRecord.single(textSchema("actionTarget"), row);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(CORRELATOR_PATH, "actionTarget", nullValue, ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("actionTarget is required", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("actionTarget"), any());
    }

    private void assertActionTypeRejected(String actionType) {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode("SEND_WEBHOOK", ""));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        "actionType",
                        text("actionType", actionType),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("actionTarget is required", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("actionType"), any());
    }

    private ObjectVariableController controller() {
        return controller(service(new NotificationDispatchService(new NotificationProperties(), null)));
    }

    private ObjectVariableController controller(EventCorrelatorService correlatorService) {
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
                correlatorService
        );
    }

    private EventCorrelatorService service(NotificationDispatchService notifications) {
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
                notifications,
                null,
                null,
                transactionManager
        );
    }

    private static PlatformObject correlatorNode(String actionType, String actionTarget) {
        PlatformObject node = new PlatformObject(
                "sms-proof",
                CORRELATOR_PATH,
                ObjectType.CORRELATOR,
                "SMS",
                "",
                null
        );
        node.addVariable(new Variable(
                "actionType",
                textSchema("actionType"),
                true,
                true,
                text("actionType", actionType)
        ));
        node.addVariable(new Variable(
                "actionTarget",
                textSchema("actionTarget"),
                true,
                true,
                text("actionTarget", actionTarget)
        ));
        return node;
    }

    private static DataRecord text(String name, String value) {
        return DataRecord.single(textSchema(name), Map.of("value", value));
    }

    private static DataSchema textSchema(String name) {
        return DataSchema.builder(name).field("value", FieldType.STRING).build();
    }
}
