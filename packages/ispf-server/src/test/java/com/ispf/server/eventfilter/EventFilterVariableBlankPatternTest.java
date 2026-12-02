package com.ispf.server.eventfilter;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.api.ObjectVariableController;
import com.ispf.server.api.dto.VariableDto;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.correlator.EventCorrelatorService;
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
class EventFilterVariableBlankPatternTest {

    private static final String FILTER_PATH = "root.platform.event-filters.pattern-proof";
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
    void blankEventNamePatternIsRejected() {
        reject("eventNamePattern", text("eventNamePattern", "   "), "eventNamePattern must not be blank");
    }

    @Test
    void emptyEventNamePatternIsRejected() {
        reject("eventNamePattern", text("eventNamePattern", ""), "eventNamePattern must not be blank");
    }

    @Test
    void nullEventNamePatternIsRejected() {
        reject("eventNamePattern", nullText("eventNamePattern"), "eventNamePattern must not be blank");
    }

    @Test
    void nonStringEventNamePatternIsRejected() {
        DataSchema schema = DataSchema.builder("eventNamePattern").field("value", FieldType.INTEGER).build();
        reject("eventNamePattern", DataRecord.single(schema, Map.of("value", 1)), "eventNamePattern must not be blank");
    }

    @Test
    void blankSourcePathPatternIsRejected() {
        reject("sourceObjectPathPattern", text("sourceObjectPathPattern", "   "), "sourceObjectPathPattern must not be blank");
    }

    @Test
    void starEventNamePatternReachesSetVariableValue() {
        accept("eventNamePattern", text("eventNamePattern", "*"));
    }

    @Test
    void nonBlankSourcePathPatternReachesSetVariableValue() {
        accept("sourceObjectPathPattern", text("sourceObjectPathPattern", "root.platform.**"));
    }

    private void reject(String name, DataRecord value, String message) {
        stub(filter());
        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(FILTER_PATH, name, value, ADMIN, HttpHeaders.EMPTY)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals(message, exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(FILTER_PATH), eq(name), any());
    }

    private void accept(String name, DataRecord value) {
        PlatformObject filter = filter();
        stub(filter);
        when(objectManager.setVariableValue(FILTER_PATH, name, value))
                .thenReturn(filter.getVariable(name).orElseThrow());

        VariableDto result = controller().setVariable(FILTER_PATH, name, value, ADMIN, HttpHeaders.EMPTY);

        assertEquals(name, result.name());
        verify(objectManager).setVariableValue(FILTER_PATH, name, value);
    }

    private void stub(PlatformObject filter) {
        when(tenantVirtualRootService.toCanonical(FILTER_PATH, ADMIN)).thenReturn(FILTER_PATH);
        when(objectManager.require(FILTER_PATH)).thenReturn(filter);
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
                new EventFilterObjectService(objectManager, structureService, eventFilterMatcher),
                objectVariableService,
                eventCorrelatorService
        );
    }

    private static PlatformObject filter() {
        PlatformObject node = new PlatformObject(
                "pattern-proof",
                FILTER_PATH,
                ObjectType.EVENT_FILTER,
                "Pattern",
                "",
                null
        );
        node.addVariable(new Variable("eventNamePattern", schema("eventNamePattern"), true, true, text("eventNamePattern", "*")));
        node.addVariable(new Variable(
                "sourceObjectPathPattern",
                schema("sourceObjectPathPattern"),
                true,
                true,
                text("sourceObjectPathPattern", "root.platform.**")
        ));
        return node;
    }

    private static DataRecord text(String name, String value) {
        return DataRecord.single(schema(name), Map.of("value", value));
    }

    private static DataRecord nullText(String name) {
        Map<String, Object> values = new HashMap<>();
        values.put("value", null);
        return DataRecord.single(schema(name), values);
    }

    private static DataSchema schema(String name) {
        return DataSchema.builder(name).field("value", FieldType.STRING).build();
    }
}
