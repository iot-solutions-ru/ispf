package com.ispf.server.schedule;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.api.ObjectVariableController;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.correlator.EventCorrelatorService;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The controller forwards the body once. Normalization runs inside {@link ObjectVariableService},
 * not again here.
 */
@ExtendWith(MockitoExtension.class)
class ObjectVariableControllerScheduleFieldTest {

    private static final String SCHEDULE_PATH = "root.platform.schedules.field-proof";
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
    private ObjectVariableService objectVariableService;
    @Mock
    private EventCorrelatorService eventCorrelatorService;

    private ObjectVariableController controller;

    @BeforeEach
    void setUp() {
        controller = new ObjectVariableController(
                objectManager,
                platformUserService,
                objectAccessService,
                variableMemberAccessService,
                tenantScopeService,
                tenantVirtualRootService,
                federationProxyService,
                new tools.jackson.databind.ObjectMapper(),
                editLeaseService,
                auditEventService,
                eventFilterObjectService,
                objectVariableService,
                eventCorrelatorService
        );
    }

    @Test
    void setVariableForwardsTheBodyOnce() {
        DataRecord cron = text("cronExpression", "every: 5M");
        PlatformObject schedule = new PlatformObject(
                "field-proof", SCHEDULE_PATH, ObjectType.SCHEDULE, "field-proof", "", null);
        schedule.addVariable(new Variable("cronExpression", cron.schema(), true, true, cron));
        when(tenantVirtualRootService.toCanonical(SCHEDULE_PATH, ADMIN)).thenReturn(SCHEDULE_PATH);
        when(federationProxyService.resolve(SCHEDULE_PATH)).thenReturn(Optional.empty());
        when(objectManager.require(SCHEDULE_PATH)).thenReturn(schedule);
        when(objectManager.setVariableValue(SCHEDULE_PATH, "cronExpression", cron))
                .thenReturn(schedule.getVariable("cronExpression").orElseThrow());

        controller.setVariable(SCHEDULE_PATH, "cronExpression", cron, ADMIN, HttpHeaders.EMPTY);

        ArgumentCaptor<DataRecord> forwarded = ArgumentCaptor.forClass(DataRecord.class);
        verify(objectManager).setVariableValue(eq(SCHEDULE_PATH), eq("cronExpression"), forwarded.capture());
        assertSame(cron, forwarded.getValue());
        assertEquals("every: 5M", forwarded.getValue().firstRow().get("value"));
    }

    private static DataRecord text(String name, String value) {
        DataSchema schema = DataSchema.builder(name).field("value", FieldType.STRING).build();
        return DataRecord.single(schema, Map.of("value", value));
    }
}
