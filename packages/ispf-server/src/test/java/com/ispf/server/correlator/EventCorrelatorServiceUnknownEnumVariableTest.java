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
class EventCorrelatorServiceUnknownEnumVariableTest {

    private static final String CORRELATOR_PATH = "root.platform.correlators.enum-proof";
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
    void unknownPatternTypeIsRejected() {
        assertRejected("patternType", "NO_SUCH", "Unknown patternType: NO_SUCH");
    }

    @Test
    void unknownActionTypeIsRejected() {
        assertRejected("actionType", "NO_SUCH", "Unknown actionType: NO_SUCH");
    }

    @Test
    void knownPatternTypeReachesSetVariableValue() {
        PlatformObject correlator = correlatorNode();
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);
        DataRecord count = text("patternType", "COUNT");
        when(objectManager.setVariableValue(CORRELATOR_PATH, "patternType", count))
                .thenReturn(correlator.getVariable("patternType").orElseThrow());

        VariableDto result = controller().setVariable(
                CORRELATOR_PATH,
                "patternType",
                count,
                ADMIN,
                HttpHeaders.EMPTY
        );

        assertEquals("patternType", result.name());
        verify(objectManager).setVariableValue(CORRELATOR_PATH, "patternType", count);
    }

    @Test
    void sequenceWithZeroWindowIsRejected() {
        PlatformObject correlator = correlatorNode();
        correlator.addVariable(new Variable(
                "secondEventName",
                textSchema("secondEventName"),
                true,
                true,
                text("secondEventName", "cleared")
        ));
        correlator.addVariable(new Variable(
                "windowSeconds",
                DataSchema.builder("windowSeconds").field("value", FieldType.INTEGER).build(),
                true,
                true,
                DataRecord.single(
                        DataSchema.builder("windowSeconds").field("value", FieldType.INTEGER).build(),
                        Map.of("value", 0)
                )
        ));
        assertRejected(correlator, "patternType", "SEQUENCE", "windowSeconds must be > 0 for SEQUENCE pattern");
    }

    @Test
    void sequenceWithEmptySecondEventIsRejected() {
        assertRejected(correlatorNode(), "patternType", "SEQUENCE", "secondEventName is required for SEQUENCE pattern");
    }

    @Test
    void windowPatternWithEmptySecondEventIsRejected() {
        assertRejected(
                correlatorNode(),
                "patternType",
                "WINDOW",
                "secondEventName (comma-separated event set) is required for WINDOW"
        );
    }

    @Test
    void setVariableWithoutAssignmentIsRejected() {
        PlatformObject correlator = correlatorNode();
        correlator.addVariable(new Variable(
                "actionTarget",
                textSchema("actionTarget"),
                true,
                true,
                text("actionTarget", "https://example.test/hook")
        ));
        assertRejected(
                correlator,
                "actionType",
                "SET_VARIABLE",
                "actionTarget must be variableName=value for SET_VARIABLE"
        );
    }

    @Test
    void setVariableTargetWithoutAssignmentIsRejected() {
        PlatformObject correlator = correlatorNode();
        correlator.addVariable(new Variable(
                "actionType",
                textSchema("actionType"),
                true,
                true,
                text("actionType", "SET_VARIABLE")
        ));
        correlator.addVariable(new Variable(
                "actionTarget",
                textSchema("actionTarget"),
                true,
                true,
                text("actionTarget", "temp=1")
        ));
        assertRejected(
                correlator,
                "actionTarget",
                "temp",
                "actionTarget must be variableName=value for SET_VARIABLE"
        );
    }

    @Test
    void clearingSecondEventOnSequenceIsRejected() {
        PlatformObject correlator = correlatorNode();
        correlator.addVariable(new Variable(
                "patternType",
                textSchema("patternType"),
                true,
                true,
                text("patternType", "SEQUENCE")
        ));
        correlator.addVariable(new Variable(
                "secondEventName",
                textSchema("secondEventName"),
                true,
                true,
                text("secondEventName", "cleared")
        ));
        assertRejected(correlator, "secondEventName", "", "secondEventName is required for SEQUENCE pattern");
    }

    private void assertRejected(String name, String value, String message) {
        assertRejected(correlatorNode(), name, value, message);
    }

    private void assertRejected(PlatformObject correlator, String name, String value, String message) {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        name,
                        text(name, value),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals(message, exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq(name), any());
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

    private static PlatformObject correlatorNode() {
        PlatformObject node = new PlatformObject(
                "enum-proof",
                CORRELATOR_PATH,
                ObjectType.CORRELATOR,
                "Enum",
                "",
                null
        );
        node.addVariable(new Variable(
                "patternType",
                textSchema("patternType"),
                true,
                true,
                text("patternType", "COUNT")
        ));
        node.addVariable(new Variable(
                "actionType",
                textSchema("actionType"),
                true,
                true,
                text("actionType", "SEND_WEBHOOK")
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
