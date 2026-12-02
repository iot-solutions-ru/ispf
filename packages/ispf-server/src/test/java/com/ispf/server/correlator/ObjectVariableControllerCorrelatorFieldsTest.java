package com.ispf.server.correlator;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.UnknownObjectReferenceException;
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
class ObjectVariableControllerCorrelatorFieldsTest {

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
    void sequenceEventNameEqualToSecondEventNameIsRejected() {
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
        correlator.addVariable(new Variable(
                "eventName",
                textSchema("eventName"),
                true,
                true,
                text("eventName", "alarm")
        ));
        assertRejected(correlator, "eventName", "cleared", "secondEventName must differ from eventName");
    }

    @Test
    void blankEventNameIsRejected() {
        PlatformObject correlator = correlatorNode();
        correlator.addVariable(new Variable(
                "eventName",
                textSchema("eventName"),
                true,
                true,
                text("eventName", "alarm")
        ));
        assertRejected(correlator, "eventName", "", "eventName is required");
        assertRejected(correlator, "eventName", "   ", "eventName is required");
    }

    @Test
    void eventNameWithSurroundingWhitespaceIsRejected() {
        PlatformObject correlator = correlatorNode();
        correlator.addVariable(new Variable(
                "eventName",
                textSchema("eventName"),
                true,
                true,
                text("eventName", "alarm")
        ));
        assertRejected(correlator, "eventName", " alarm", "eventName must not have surrounding whitespace");
        assertRejected(correlator, "eventName", "alarm ", "eventName must not have surrounding whitespace");
    }

    @Test
    void webhookActionWithUnsafeStoredTargetIsRejected() {
        assertActionTypeRejected("SEND_WEBHOOK", "ftp://example.test/hook", null, "URL scheme must be http or https");
    }

    @Test
    void fireEventActionWithoutObjectPathIsRejected() {
        assertActionTypeRejected("FIRE_EVENT", "alarm", null, "FIRE_EVENT requires objectPath");
    }

    @Test
    void openReportActionWithUnknownReportIsRejected() {
        when(objectManager.tree()).thenReturn(new ObjectTree());
        assertActionTypeRejected(
                "OPEN_OPERATOR_REPORT",
                "root.platform.reports.missing",
                null,
                "Unknown report: root.platform.reports.missing"
        );
    }

    @Test
    void workflowActionWithUnknownWorkflowIsRejected() {
        when(objectManager.tree()).thenReturn(new ObjectTree());
        assertActionTypeRejected(
                "RUN_WORKFLOW",
                "root.platform.workflows.missing",
                null,
                "Unknown workflow: root.platform.workflows.missing"
        );
    }

    @Test
    void setVariableActionWithoutObjectPathIsRejected() {
        assertActionTypeRejected("SET_VARIABLE", "temp=1", null, "SET_VARIABLE requires objectPath");
    }

    @Test
    void setVariableActionWithUnknownVariableIsRejected() {
        ObjectTree tree = new ObjectTree();
        tree.register(new PlatformObject(
                "plant",
                "root.platform.devices.plant",
                ObjectType.DEVICE,
                "Plant",
                "",
                null
        ));
        when(objectManager.tree()).thenReturn(tree);
        assertActionTypeRejected(
                "SET_VARIABLE",
                "temp=1",
                "root.platform.devices.plant",
                "Unknown variable: temp"
        );
    }

    @Test
    void fireEventOnMissingTargetObjectIsReportedAsNotFound() {
        assertActionTypeNotFound("FIRE_EVENT", "alarm");
    }

    @Test
    void setVariableOnMissingTargetObjectIsReportedAsNotFound() {
        assertActionTypeNotFound("SET_VARIABLE", "temp=1");
    }

    @Test
    void actionTargetWriteIsCheckedAgainstStoredFireEvent() {
        PlatformObject correlator = correlatorNode();
        correlator.addVariable(new Variable(
                "actionType",
                textSchema("actionType"),
                true,
                true,
                text("actionType", "FIRE_EVENT")
        ));
        correlator.addVariable(new Variable(
                "actionTarget",
                textSchema("actionTarget"),
                true,
                true,
                text("actionTarget", "other")
        ));
        assertRejected(correlator, "actionTarget", "alarm", "FIRE_EVENT requires objectPath");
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

    @Test
    void eventChainWithoutSecondEventIsRejected() {
        assertRejected(
                correlatorNode(),
                "patternType",
                "EVENT_CHAIN",
                "secondEventName chain (comma-separated) is required for EVENT_CHAIN"
        );
    }

    @Test
    void windowPatternWithZeroWindowIsRejected() {
        PlatformObject correlator = correlatorNode();
        put(correlator, "secondEventName", "cleared");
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
        assertRejected(correlator, "patternType", "WINDOW", "windowSeconds must be > 0 for WINDOW pattern");
    }

    @Test
    void emptySetVariableTargetUsesTheCreateMessage() {
        assertActionTypeRejected("SET_VARIABLE", "", null, "actionTarget is required");
    }

    @Test
    void nonStringPatternTypeIsRejected() {
        assertNonStringRejected("patternType", 5, "Unknown patternType: 5");
        assertNonStringRejected("patternType", null, "Unknown patternType: null");
    }

    @Test
    void nonStringActionTypeIsRejected() {
        assertNonStringRejected("actionType", 7, "Unknown actionType: 7");
        assertNonStringRejected("actionType", null, "Unknown actionType: null");
    }

    @Test
    void actionTypeCannotBeSwitchedToAnIncompatibleStoredTarget() {
        when(objectManager.tree()).thenReturn(new ObjectTree());
        assertActionTypeRejected(
                "SET_VARIABLE",
                "https://8.8.8.8/hook",
                null,
                "actionTarget must be variableName=value for SET_VARIABLE"
        );
        assertActionTypeRejected(
                "OPEN_OPERATOR_REPORT",
                "https://8.8.8.8/hook",
                null,
                "Unknown report: https://8.8.8.8/hook"
        );
    }

    @Test
    void validWebhookTargetReachesSetVariableValue() {
        PlatformObject correlator = correlatorNode();
        put(correlator, "actionTarget", "https://8.8.8.8/old");
        assertAccepted(correlator, "actionTarget", text("actionTarget", "https://8.8.8.8/hook"));
    }

    @Test
    void validSecondEventReachesSetVariableValue() {
        PlatformObject correlator = correlatorNode();
        put(correlator, "patternType", "SEQUENCE");
        put(correlator, "eventName", "alarm");
        put(correlator, "secondEventName", "cleared");
        correlator.addVariable(new Variable(
                "windowSeconds",
                DataSchema.builder("windowSeconds").field("value", FieldType.INTEGER).build(),
                true,
                true,
                DataRecord.single(
                        DataSchema.builder("windowSeconds").field("value", FieldType.INTEGER).build(),
                        Map.of("value", 30)
                )
        ));
        assertAccepted(correlator, "secondEventName", text("secondEventName", "acknowledged"));
    }

    @Test
    void targetObjectPathWithoutTheFireEventIsRejected() {
        PlatformObject correlator = correlatorNode();
        put(correlator, "targetObjectPath", "");
        put(correlator, "actionType", "FIRE_EVENT");
        put(correlator, "actionTarget", "alarm");
        when(objectManager.tree()).thenReturn(plantTree());
        assertRejected(correlator, "targetObjectPath", PLANT_PATH, "Unknown event: alarm");
    }

    @Test
    void targetObjectPathWithoutTheSetVariableTargetIsRejected() {
        PlatformObject correlator = correlatorNode();
        put(correlator, "targetObjectPath", "");
        put(correlator, "actionType", "SET_VARIABLE");
        put(correlator, "actionTarget", "temp=1");
        when(objectManager.tree()).thenReturn(plantTree());
        assertRejected(correlator, "targetObjectPath", PLANT_PATH, "Unknown variable: temp");
    }

    @Test
    void blankTargetObjectPathIsRejectedForFireEvent() {
        PlatformObject correlator = correlatorNode();
        put(correlator, "targetObjectPath", "");
        put(correlator, "actionType", "FIRE_EVENT");
        put(correlator, "actionTarget", "alarm");
        assertRejected(correlator, "targetObjectPath", "", "FIRE_EVENT requires objectPath");
    }

    private static final String PLANT_PATH = "root.platform.devices.plant";

    private static ObjectTree plantTree() {
        ObjectTree tree = new ObjectTree();
        tree.register(new PlatformObject("plant", PLANT_PATH, ObjectType.DEVICE, "Plant", "", null));
        return tree;
    }

    private static void put(PlatformObject correlator, String name, String value) {
        correlator.addVariable(new Variable(name, textSchema(name), true, true, text(name, value)));
    }

    private void assertAccepted(PlatformObject correlator, String name, DataRecord value) {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);
        when(objectManager.setVariableValue(CORRELATOR_PATH, name, value))
                .thenReturn(correlator.getVariable(name).orElseThrow());

        controller().setVariable(CORRELATOR_PATH, name, value, ADMIN, HttpHeaders.EMPTY);

        verify(objectManager).setVariableValue(CORRELATOR_PATH, name, value);
    }

    private void assertNonStringRejected(String name, Object raw, String message) {
        DataSchema schema = DataSchema.builder(name).field("value", FieldType.INTEGER).build();
        java.util.Map<String, Object> row = new java.util.HashMap<>();
        row.put("value", raw);
        DataRecord value = DataRecord.single(schema, row);
        PlatformObject correlator = correlatorNode();
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(CORRELATOR_PATH, name, value, ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals(message, exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq(name), any());
    }

    private void assertActionTypeNotFound(String actionType, String storedTarget) {
        String missingPath = "root.platform.devices.gone";
        PlatformObject correlator = correlatorNode();
        correlator.addVariable(new Variable(
                "actionTarget",
                textSchema("actionTarget"),
                true,
                true,
                text("actionTarget", storedTarget)
        ));
        correlator.addVariable(new Variable(
                "targetObjectPath",
                textSchema("targetObjectPath"),
                true,
                true,
                text("targetObjectPath", missingPath)
        ));
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);
        when(objectManager.tree()).thenReturn(new ObjectTree());

        UnknownObjectReferenceException exception = assertThrows(
                UnknownObjectReferenceException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        "actionType",
                        text("actionType", actionType),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals("Unknown object: " + missingPath, exception.getMessage());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("actionType"), any());
    }

    private void assertActionTypeRejected(String actionType, String storedTarget, String objectPath, String message) {
        PlatformObject correlator = correlatorNode();
        correlator.addVariable(new Variable(
                "actionTarget",
                textSchema("actionTarget"),
                true,
                true,
                text("actionTarget", storedTarget)
        ));
        if (objectPath != null) {
            correlator.addVariable(new Variable(
                    "targetObjectPath",
                    textSchema("targetObjectPath"),
                    true,
                    true,
                    text("targetObjectPath", objectPath)
            ));
        }
        assertRejected(correlator, "actionType", actionType, message);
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
                objectManager,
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
