package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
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
import org.mockito.InjectMocks;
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
class ObjectVariableServiceMissingTargetTest {

    private static final String ALERT_PATH = "root.platform.alert-rules.target-proof";
    private static final String DEVICE_PATH = "root.platform.devices.cond-proof";
    private static final String MISSING_PATH = "root.platform.devices.missing-proof";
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

    @InjectMocks
    private ObjectVariableService variableService;

    @Test
    void missingTargetVariableIsRejected() {
        PlatformObject alert = alertNode();
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alert);
        when(objectManager.require(MISSING_PATH)).thenThrow(new ObjectNotFoundException(MISSING_PATH));

        ObjectNotFoundException exception = assertThrows(
                ObjectNotFoundException.class,
                () -> controller().setVariable(ALERT_PATH, "targetObjectPath", text(MISSING_PATH), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals("Object not found: " + MISSING_PATH, exception.getMessage());
        verify(objectManager, never()).setVariableValue(eq(ALERT_PATH), eq("targetObjectPath"), any());
    }

    @Test
    void targetVariableWithSurroundingSpacesIsRejected() {
        PlatformObject alert = alertNode();
        String padded = " " + DEVICE_PATH + " ";
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alert);
        when(objectManager.require(padded)).thenThrow(new ObjectNotFoundException(padded));

        ObjectNotFoundException exception = assertThrows(
                ObjectNotFoundException.class,
                () -> controller().setVariable(ALERT_PATH, "targetObjectPath", text(padded), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals("Object not found: " + padded, exception.getMessage());
        verify(objectManager, never()).setVariableValue(eq(ALERT_PATH), eq("targetObjectPath"), any());
    }

    @Test
    void nonStringTargetVariableIsRejected() {
        PlatformObject alert = alertNode();
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alert);
        DataSchema numberSchema = DataSchema.builder("targetObjectPath").field("value", FieldType.INTEGER).build();
        DataRecord number = DataRecord.single(numberSchema, Map.of("value", 7));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(ALERT_PATH, "targetObjectPath", number, ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("targetObjectPath must be a string", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(ALERT_PATH), eq("targetObjectPath"), any());
    }

    @Test
    void existingTargetVariableReachesSetVariableValue() {
        PlatformObject alert = alertNode();
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alert);
        when(objectManager.require(DEVICE_PATH)).thenReturn(alert);
        DataRecord target = text(DEVICE_PATH);
        when(objectManager.setVariableValue(ALERT_PATH, "targetObjectPath", target))
                .thenReturn(alert.getVariable("targetObjectPath").orElseThrow());

        VariableDto result = controller().setVariable(
                ALERT_PATH,
                "targetObjectPath",
                target,
                ADMIN,
                HttpHeaders.EMPTY
        );

        assertEquals("targetObjectPath", result.name());
        verify(objectManager).setVariableValue(ALERT_PATH, "targetObjectPath", target);
    }

    @Test
    void workflowSlugWriteIsRefusedWhenNoWorkflowServiceCanCheckIt() {
        String workflowPath = "root.platform.workflows.hook";
        PlatformObject workflow = new PlatformObject("hook", workflowPath, ObjectType.WORKFLOW, "Hook", "", null);
        workflow.addVariable(new Variable("webhookSlug", textSchema(), true, true, text("orders")));
        when(tenantVirtualRootService.toCanonical(workflowPath, ADMIN)).thenReturn(workflowPath);
        when(objectManager.require(workflowPath)).thenReturn(workflow);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(workflowPath, "webhookSlug", text("taken"), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exception.getStatusCode());
        verify(objectManager, never()).setVariableValue(eq(workflowPath), eq("webhookSlug"), any());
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
                variableService,
                eventCorrelatorService
        );
    }

    private static PlatformObject alertNode() {
        PlatformObject node = new PlatformObject(
                "target-proof",
                ALERT_PATH,
                ObjectType.ALERT,
                "Target",
                "",
                null
        );
        node.addVariable(new Variable("targetObjectPath", textSchema(), true, true, text(DEVICE_PATH)));
        return node;
    }

    private static DataRecord text(String value) {
        return DataRecord.single(textSchema(), Map.of("value", value));
    }

    private static DataSchema textSchema() {
        return DataSchema.builder("targetObjectPath").field("value", FieldType.STRING).build();
    }
}
