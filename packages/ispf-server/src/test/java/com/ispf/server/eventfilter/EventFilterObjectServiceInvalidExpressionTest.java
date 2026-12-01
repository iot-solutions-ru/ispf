package com.ispf.server.eventfilter;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.expression.ExpressionEngine;
import com.ispf.expression.ExpressionException;
import com.ispf.server.api.ObjectVariableController;
import com.ispf.server.api.dto.VariableDto;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.correlator.EventCorrelatorService;
import com.ispf.server.eventfilter.EventFilterObjectService.EventFilterDefinition;
import com.ispf.server.federation.FederationProxyService;
import com.ispf.server.object.ObjectEditLeaseService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.object.ObjectVariableService;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventFilterObjectServiceInvalidExpressionTest {

    private static final String FILTER_PATH = "root.platform.event-filters.expr-proof";
    private static final DataSchema TEXT_SCHEMA = DataSchema.builder("filterExpression")
            .field("value", FieldType.STRING)
            .build();
    private static final Authentication ADMIN = new UsernamePasswordAuthenticationToken(
            "admin",
            "N/A",
            List.of(new SimpleGrantedAuthority("ROLE_admin"))
    );

    @Mock
    private ObjectManager objectManager;

    @Mock
    private SystemObjectStructureService structureService;

    @Mock
    private EventFilterMatcher eventFilterMatcher;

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
    private ObjectVariableService objectVariableService;

    @Mock
    private EventCorrelatorService eventCorrelatorService;

    @Test
    void unreadableVariableExpressionIsRejected() {
        PlatformObject filter = filterNode();
        stubControllerWrite(filter);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> variableController(realMatcher()).setVariable(
                        FILTER_PATH,
                        "filterExpression",
                        text("1 +"),
                        ADMIN,
                        HttpHeaders.EMPTY
                )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertTrue(exception.getReason().startsWith("filterExpression:"), exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(FILTER_PATH), eq("filterExpression"), any());
    }

    @Test
    void blankVariableExpressionStaysAllowed() {
        PlatformObject filter = filterNode();
        stubControllerWrite(filter);
        DataRecord blank = text("");
        when(objectManager.setVariableValue(FILTER_PATH, "filterExpression", blank))
                .thenReturn(filter.getVariable("filterExpression").orElseThrow());

        VariableDto result = variableController(realMatcher()).setVariable(
                FILTER_PATH,
                "filterExpression",
                blank,
                ADMIN,
                HttpHeaders.EMPTY
        );

        assertEquals("filterExpression", result.name());
        verify(objectManager).setVariableValue(FILTER_PATH, "filterExpression", blank);
    }

    @Test
    void unreadableExpressionIsRejectedBeforeSave() {
        doThrow(new ExpressionException("Invalid expression: 1 +"))
                .when(eventFilterMatcher)
                .validateExpression("1 +");

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().upsert(definition("1 +"))
        );

        assertEquals("filterExpression: Invalid expression: 1 +", exception.getMessage());
        verify(eventFilterMatcher).validateExpression("1 +");
        verify(objectManager, never()).create(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(objectManager, never()).setVariableValue(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    private EventFilterObjectService service() {
        return new EventFilterObjectService(objectManager, structureService, eventFilterMatcher);
    }

    private static EventFilterMatcher realMatcher() {
        return new EventFilterMatcher(new ExpressionEngine());
    }

    private ObjectVariableController variableController(EventFilterMatcher matcher) {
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
                new EventFilterObjectService(objectManager, structureService, matcher),
                objectVariableService,
                eventCorrelatorService
        );
    }

    private void stubControllerWrite(PlatformObject filter) {
        when(tenantVirtualRootService.toCanonical(FILTER_PATH, ADMIN)).thenReturn(FILTER_PATH);
        when(objectManager.require(FILTER_PATH)).thenReturn(filter);
    }

    private static PlatformObject filterNode() {
        PlatformObject node = new PlatformObject(
                "expr-proof",
                FILTER_PATH,
                ObjectType.EVENT_FILTER,
                "Expr",
                "",
                null
        );
        node.addVariable(new Variable("filterExpression", TEXT_SCHEMA, true, true, text("")));
        return node;
    }

    private static EventFilterDefinition definition(String filterExpression) {
        return new EventFilterDefinition(
                "",
                "expr-proof",
                "Expr",
                "",
                "*",
                "root.platform.**",
                0L,
                100L,
                0L,
                filterExpression,
                false
        );
    }

    private static DataRecord text(String value) {
        return DataRecord.single(TEXT_SCHEMA, Map.of("value", value));
    }
}
