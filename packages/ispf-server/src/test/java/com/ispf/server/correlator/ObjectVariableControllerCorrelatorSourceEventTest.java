package com.ispf.server.correlator;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.EventLevel;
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
class ObjectVariableControllerCorrelatorSourceEventTest {

    private static final String DEVICE_PATH = "root.platform.devices.evt-proof";
    private static final String OTHER_DEVICE_PATH = "root.platform.devices.evt-other";
    private static final String CORRELATOR_PATH = "root.platform.correlators.evt-proof";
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
    void missingSourceEventVariableIsRejected() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode(DEVICE_PATH, "alarm"));
        when(objectManager.tree()).thenReturn(deviceTree());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        "eventName",
                        text("eventName", "noSuchEvent7552"),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Unknown event: noSuchEvent7552", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("eventName"), any());
    }

    @Test
    void declaredSourceEventReachesSetVariableValue() {
        PlatformObject correlator = correlatorNode(DEVICE_PATH, "alarm");
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);
        when(objectManager.tree()).thenReturn(deviceTree());
        DataRecord alarm = text("eventName", "alarm");
        when(objectManager.setVariableValue(CORRELATOR_PATH, "eventName", alarm))
                .thenReturn(correlator.getVariable("eventName").orElseThrow());

        VariableDto result = controller().setVariable(
                CORRELATOR_PATH,
                "eventName",
                alarm,
                ADMIN,
                HttpHeaders.EMPTY
        );

        assertEquals("eventName", result.name());
        verify(objectManager).setVariableValue(CORRELATOR_PATH, "eventName", alarm);
    }

    @Test
    void blankTargetObjectSkipsSourceLookup() {
        PlatformObject correlator = correlatorNode("", "alarm");
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);
        DataRecord missing = text("eventName", "noSuchEvent7552");
        when(objectManager.setVariableValue(CORRELATOR_PATH, "eventName", missing))
                .thenReturn(correlator.getVariable("eventName").orElseThrow());

        controller().setVariable(CORRELATOR_PATH, "eventName", missing, ADMIN, HttpHeaders.EMPTY);

        verify(objectManager).setVariableValue(CORRELATOR_PATH, "eventName", missing);
    }

    @Test
    void untrimmedSourceEventIsRejected() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode(DEVICE_PATH, "alarm"));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        "eventName",
                        text("eventName", " alarm "),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("eventName must not have surrounding whitespace", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("eventName"), any());
    }

    @Test
    void targetPathWithoutStoredEventIsRejected() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode(DEVICE_PATH, "alarm"));
        when(objectManager.tree()).thenReturn(deviceTree());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        "targetObjectPath",
                        text("targetObjectPath", OTHER_DEVICE_PATH),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Unknown event: alarm", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("targetObjectPath"), any());
    }

    @Test
    void missingTargetObjectIsReportedAsNotFound() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode(DEVICE_PATH, "alarm"));
        when(objectManager.tree()).thenReturn(deviceTree());
        DataRecord path = text("targetObjectPath", "root.platform.devices.no-such-device");

        UnknownObjectReferenceException exception = assertThrows(
                UnknownObjectReferenceException.class,
                () -> controller().setVariable(CORRELATOR_PATH, "targetObjectPath", path, ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals("Unknown object: root.platform.devices.no-such-device", exception.getMessage());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("targetObjectPath"), any());
    }

    @Test
    void sourceEventOnDeletedTargetObjectIsReportedAsNotFound() {
        String deletedPath = "root.platform.devices.deleted-device";
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode(deletedPath, "alarm"));
        when(objectManager.tree()).thenReturn(deviceTree());
        DataRecord name = text("eventName", "alarm");

        UnknownObjectReferenceException exception = assertThrows(
                UnknownObjectReferenceException.class,
                () -> controller().setVariable(CORRELATOR_PATH, "eventName", name, ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals("Unknown object: " + deletedPath, exception.getMessage());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("eventName"), any());
    }

    @Test
    void targetPathWithBlankStoredEventIsRejected() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorNode("", ""));
        when(objectManager.tree()).thenReturn(deviceTree());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        "targetObjectPath",
                        text("targetObjectPath", DEVICE_PATH),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Unknown event: ", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("targetObjectPath"), any());
    }

    @Test
    void targetPathWithStoredEventReachesSetVariableValue() {
        PlatformObject correlator = correlatorNode(OTHER_DEVICE_PATH, "alarm");
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);
        when(objectManager.tree()).thenReturn(deviceTree());
        DataRecord path = text("targetObjectPath", DEVICE_PATH);
        when(objectManager.setVariableValue(CORRELATOR_PATH, "targetObjectPath", path))
                .thenReturn(correlator.getVariable("targetObjectPath").orElseThrow());

        controller().setVariable(CORRELATOR_PATH, "targetObjectPath", path, ADMIN, HttpHeaders.EMPTY);

        verify(objectManager).setVariableValue(CORRELATOR_PATH, "targetObjectPath", path);
    }

    @Test
    void unknownSecondEventIsRejected() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorWithSecondEvent(DEVICE_PATH, "alarm"));
        when(objectManager.tree()).thenReturn(deviceTree());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        "secondEventName",
                        text("secondEventName", "noSuchEvent7552"),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Unknown event: noSuchEvent7552", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("secondEventName"), any());
    }

    @Test
    void untrimmedSecondEventIsRejected() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorWithSecondEvent(DEVICE_PATH, "alarm"));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(
                        CORRELATOR_PATH,
                        "secondEventName",
                        text("secondEventName", " alarm "),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("secondEventName must not have surrounding whitespace", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("secondEventName"), any());
    }

    @Test
    void unnormalizedSecondEventListIsRejected() {
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlatorWithSecondEvent(DEVICE_PATH, "alarm"));
        for (String list : List.of("alarm, cleared", "alarm,,cleared")) {
            ResponseStatusException exception = assertThrows(
                    ResponseStatusException.class,
                    () -> controller().setVariable(
                            CORRELATOR_PATH,
                            "secondEventName",
                            text("secondEventName", list),
                            ADMIN,
                            HttpHeaders.EMPTY
                    )
            );

            assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
            assertEquals(
                    "secondEventName must be comma-separated names without spaces or empty entries",
                    exception.getReason()
            );
        }
        verify(objectManager, never()).setVariableValue(eq(CORRELATOR_PATH), eq("secondEventName"), any());
    }

    @Test
    void declaredSecondEventReachesSetVariableValue() {
        PlatformObject correlator = correlatorWithSecondEvent(DEVICE_PATH, "cleared");
        when(tenantVirtualRootService.toCanonical(CORRELATOR_PATH, ADMIN)).thenReturn(CORRELATOR_PATH);
        when(objectManager.require(CORRELATOR_PATH)).thenReturn(correlator);
        when(objectManager.tree()).thenReturn(deviceTree());
        DataRecord alarm = text("secondEventName", "alarm");
        when(objectManager.setVariableValue(CORRELATOR_PATH, "secondEventName", alarm))
                .thenReturn(correlator.getVariable("secondEventName").orElseThrow());

        controller().setVariable(CORRELATOR_PATH, "secondEventName", alarm, ADMIN, HttpHeaders.EMPTY);

        verify(objectManager).setVariableValue(CORRELATOR_PATH, "secondEventName", alarm);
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

    private static ObjectTree deviceTree() {
        ObjectTree tree = new ObjectTree();
        PlatformObject device = new PlatformObject(
                "evt-proof",
                DEVICE_PATH,
                ObjectType.DEVICE,
                "evt",
                "",
                null
        );
        device.addEvent(new EventDescriptor("alarm", "", null, EventLevel.INFO));
        tree.register(device);
        PlatformObject other = new PlatformObject(
                "evt-other",
                OTHER_DEVICE_PATH,
                ObjectType.DEVICE,
                "other",
                "",
                null
        );
        other.addEvent(new EventDescriptor("cleared", "", null, EventLevel.INFO));
        tree.register(other);
        return tree;
    }

    private static PlatformObject correlatorWithSecondEvent(String objectPath, String secondEventName) {
        PlatformObject node = correlatorNode(objectPath, "alarm");
        node.addVariable(new Variable(
                "secondEventName",
                textSchema("secondEventName"),
                true,
                true,
                text("secondEventName", secondEventName)
        ));
        return node;
    }

    private static PlatformObject correlatorNode(String objectPath, String eventName) {
        PlatformObject node = new PlatformObject(
                "evt-proof",
                CORRELATOR_PATH,
                ObjectType.CORRELATOR,
                "Event",
                "",
                null
        );
        node.addVariable(new Variable(
                "targetObjectPath",
                textSchema("targetObjectPath"),
                true,
                true,
                text("targetObjectPath", objectPath)
        ));
        node.addVariable(new Variable(
                "eventName",
                textSchema("eventName"),
                true,
                true,
                text("eventName", eventName)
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
