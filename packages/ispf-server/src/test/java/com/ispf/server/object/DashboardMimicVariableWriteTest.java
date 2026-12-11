package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.api.ObjectVariableController;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.correlator.EventCorrelatorService;
import com.ispf.server.dashboard.DashboardMimicVariableConstraint;
import com.ispf.server.dashboard.DashboardService;
import com.ispf.server.eventfilter.EventFilterObjectService;
import com.ispf.server.federation.FederationProxyService;
import com.ispf.server.function.java.JavaFunctionRuntimeService;
import com.ispf.server.mimic.MimicLayouts;
import com.ispf.server.mimic.MimicService;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.security.PlatformUserService;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableMemberAccessService;
import com.ispf.server.spi.DeviceTelemetryPolicy;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import org.junit.jupiter.api.BeforeEach;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The dashboard and mimic constraint has to run inside {@link ObjectVariableService}, which is the
 * write {@code PUT /api/v1/objects/by-path/variables} uses.
 */
@ExtendWith(MockitoExtension.class)
class DashboardMimicVariableWriteTest {

    private static final DataSchema STRING = DataSchema.builder("text").field("value", FieldType.STRING).build();
    private static final String DASHBOARD = "root.platform.dashboards.kit";
    private static final String MIMIC = "root.platform.mimics.kit";
    private static final String LAYOUT = "{\"columns\":84,\"rowHeight\":8,\"widgets\":[]}";
    private static final String DIAGRAM = MimicLayouts.EMPTY_MIMIC;
    private static final Authentication ADMIN = new UsernamePasswordAuthenticationToken(
            "admin",
            "N/A",
            List.of(new SimpleGrantedAuthority("ROLE_admin"))
    );

    @Mock
    private ObjectManager objectManager;
    @Mock
    private ObjectVariableRepository variableRepository;
    @Mock
    private ObjectEntityMapper mapper;
    @Mock
    private DeviceTelemetryPolicy telemetryPolicyService;
    @Mock
    private JavaFunctionRuntimeService javaFunctionRuntimeService;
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

    private PlatformObject dashboard;
    private PlatformObject mimic;
    private ObjectVariableService variableService;

    @BeforeEach
    void setUp() {
        ObjectTree tree = new ObjectTree();
        dashboard = new PlatformObject("kit-dash", DASHBOARD, ObjectType.DASHBOARD, "kit", "", null);
        mimic = new PlatformObject("kit-mimic", MIMIC, ObjectType.MIMIC, "kit", "", null);
        dashboard.addVariable(stringVar("title", "Overview"));
        dashboard.addVariable(stringVar("layout", LAYOUT));
        mimic.addVariable(stringVar("title", "Facility"));
        mimic.addVariable(stringVar("diagram", DIAGRAM));
        tree.register(dashboard);
        tree.register(mimic);

        lenient().when(objectManager.tree()).thenReturn(tree);
        lenient().when(objectManager.require(anyString())).thenAnswer(invocation -> {
            String path = invocation.getArgument(0);
            return tree.findByPath(path).orElseThrow(() -> new ObjectNotFoundException(path));
        });
        ObjectManagerLockAnswers.install(objectManager);
        lenient().when(mapper.auditDiff(any(), any())).thenReturn("{}");
        lenient().when(tenantVirtualRootService.toCanonical(anyString(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(federationProxyService.resolve(anyString())).thenReturn(java.util.Optional.empty());

        ObjectMapper json = new ObjectMapper();
        DashboardService dashboards = new DashboardService(objectManager, null, json, null);
        MimicService mimics = new MimicService(objectManager, null);
        variableService = new ObjectVariableService(
                objectManager,
                variableRepository,
                mapper,
                telemetryPolicyService,
                javaFunctionRuntimeService,
                new FunctionScriptValidator(json),
                null,
                null
        );
        variableService.setVariableConstraints(new ObjectVariableConstraintRegistry(
                List.of(new DashboardMimicVariableConstraint(dashboards, mimics))
        ));
        lenient().when(objectManager.setVariableValue(anyString(), anyString(), any(DataRecord.class)))
                .thenAnswer(invocation -> variableService.setVariableValue(
                        invocation.getArgument(0),
                        invocation.getArgument(1),
                        invocation.getArgument(2)
                ));
    }

    @Test
    void directWriteOfInvalidLayoutIsRejectedAndTheValueStays() {
        reject(DASHBOARD, "layout", "{", "Invalid layout JSON");
        reject(DASHBOARD, "layout", "{\"columns\":\"nope\",\"rowHeight\":8,\"widgets\":[]}", "columns must be a number");
        reject(
                DASHBOARD,
                "layout",
                "{\"columns\":84,\"rowHeight\":8,\"widgets\":[{\"x\":0,\"y\":0,\"w\":\"wide\",\"h\":2}]}",
                "w must be a number"
        );
        reject(DASHBOARD, "layout", "{\"columns\":0.5,\"rowHeight\":8,\"widgets\":[]}", "columns must be positive");
        reject(DASHBOARD, "layout", "{\"columns\":3000000000,\"rowHeight\":8,\"widgets\":[]}", "columns must be positive");

        assertThat(stored(dashboard, "layout")).isEqualTo(LAYOUT);
        assertThat(stored(dashboard, "title")).isEqualTo("Overview");
        verify(objectManager, never()).persistVariable(anyString(), any());
    }

    @Test
    void directWriteOfInvalidDiagramIsRejectedAndTheValueStays() {
        reject(MIMIC, "diagram", "{", "Invalid diagramJson string");
        reject(MIMIC, "diagram", "{\"width\":\"wide\",\"height\":900,\"elements\":[]}", "width must be a number");
        reject(
                MIMIC,
                "diagram",
                "{\"width\":1600,\"height\":900,\"elements\":[{\"x\":0,\"y\":0,\"w\":0,\"h\":10}]}",
                "w must be positive"
        );

        assertThat(stored(mimic, "diagram")).isEqualTo(DIAGRAM);
        assertThat(stored(mimic, "title")).isEqualTo("Facility");
        verify(objectManager, never()).persistVariable(anyString(), any());
    }

    @Test
    void directWriteOfBlankTitleIsRejectedAndTheValueStays() {
        reject(DASHBOARD, "title", "   ", "title must not be blank");
        reject(MIMIC, "title", "", "title must not be blank");

        assertThat(stored(dashboard, "title")).isEqualTo("Overview");
        assertThat(stored(mimic, "title")).isEqualTo("Facility");
        assertThat(stored(dashboard, "layout")).isEqualTo(LAYOUT);
        assertThat(stored(mimic, "diagram")).isEqualTo(DIAGRAM);
        verify(objectManager, never()).persistVariable(anyString(), any());
    }

    private void reject(String path, String name, String value, String messagePrefix) {
        assertThatThrownBy(() -> controller().setVariable(path, name, text(value), ADMIN, HttpHeaders.EMPTY))
                .isInstanceOfSatisfying(ResponseStatusException.class, exception -> {
                    assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(exception.getReason()).startsWith(messagePrefix);
                });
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

    private static Variable stringVar(String name, String value) {
        return new Variable(name, STRING, true, true, text(value));
    }

    private static String stored(PlatformObject node, String name) {
        return String.valueOf(node.getVariable(name).orElseThrow().value().orElseThrow().firstRow().get("value"));
    }

    private static DataRecord text(String value) {
        return DataRecord.single(STRING, Map.of("value", value));
    }
}
