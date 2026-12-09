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
import com.ispf.server.eventfilter.EventFilterObjectService;
import com.ispf.server.federation.FederationProxyService;
import com.ispf.server.function.java.JavaFunctionRuntimeService;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.report.ReportService;
import com.ispf.server.report.ReportService.ReportColumn;
import com.ispf.server.report.ReportService.ReportView;
import com.ispf.server.report.ReportService.SaveReportDefinitionRequest;
import com.ispf.server.report.ReportTemplateStore;
import com.ispf.server.report.ReportVariableConstraint;
import com.ispf.server.security.PlatformUserService;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableMemberAccessService;
import com.ispf.server.spi.DeviceTelemetryPolicy;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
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
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The report constraint has to run inside {@link ObjectVariableService}, which is the write
 * {@code PUT /api/v1/objects/by-path/variables} uses. Definition save uses that same write.
 */
@ExtendWith(MockitoExtension.class)
class ReportVariableWriteTest {

    private static final DataSchema STRING = DataSchema.builder("text").field("value", FieldType.STRING).build();
    private static final DataSchema INTEGER = DataSchema.builder("n").field("value", FieldType.INTEGER).build();
    private static final String REPORT = "root.platform.reports.kit";
    private static final String SOURCE = "root.platform.data-sources.kit-ds";
    private static final String COLUMNS = "[{\"field\":\"value\",\"label\":\"Value\"}]";
    private static final String PARAMETERS = "[\"id\"]";
    private static final String DEFAULTS = "{\"id\":1}";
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
    private ReportTemplateStore templateStore;
    @Mock
    private TenantLocalDataAccessGuard tenantLocalDataAccessGuard;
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

    private ObjectTree tree;
    private PlatformObject report;
    private ReportService reports;
    private ObjectVariableService variableService;

    @BeforeEach
    void setUp() {
        tree = new ObjectTree();
        tree.register(new PlatformObject("ds", SOURCE, ObjectType.DATA_SOURCE, "ds", "", null));
        report = new PlatformObject("kit", REPORT, ObjectType.REPORT, "kit", "", null);
        addReportFields(report);
        tree.register(report);

        lenient().when(objectManager.tree()).thenReturn(tree);
        lenient().when(objectManager.require(anyString())).thenAnswer(invocation -> {
            String path = invocation.getArgument(0);
            return tree.findByPath(path).orElseThrow(() -> new ObjectNotFoundException(path));
        });
        ObjectManagerLockAnswers.install(objectManager);
        lenient().when(mapper.auditDiff(any(), any())).thenReturn("{}");
        lenient().when(tenantLocalDataAccessGuard.requireAllowedDataSourceLookupPath(any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(tenantVirtualRootService.toCanonical(anyString(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(federationProxyService.resolve(anyString())).thenReturn(Optional.empty());

        reports = new ReportService(
                objectManager,
                null,
                null,
                null,
                null,
                null,
                templateStore,
                null,
                null,
                null,
                null,
                new ObjectMapper(),
                null,
                tenantLocalDataAccessGuard,
                null,
                null
        );
        variableService = new ObjectVariableService(
                objectManager,
                variableRepository,
                mapper,
                telemetryPolicyService,
                javaFunctionRuntimeService,
                new FunctionScriptValidator(new ObjectMapper()),
                null,
                null
        );
        variableService.setVariableConstraints(new ObjectVariableConstraintRegistry(
                List.of(new ReportVariableConstraint(reports))
        ));
        lenient().when(objectManager.setVariableValue(anyString(), anyString(), any(DataRecord.class)))
                .thenAnswer(invocation -> variableService.setVariableValue(
                        invocation.getArgument(0),
                        invocation.getArgument(1),
                        invocation.getArgument(2)
                ));
    }

    @Test
    void directWriteOfInvalidColumnsIsRejectedAndTheValueStays() {
        assertThatThrownBy(() -> controller().setVariable(
                REPORT,
                "columns",
                text("{"),
                ADMIN,
                HttpHeaders.EMPTY
        ))
                .isInstanceOfSatisfying(ResponseStatusException.class, exception -> {
                    assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(exception.getReason()).isEqualTo("Invalid report columns JSON");
                });

        assertThat(stored(report, "columns")).isEqualTo(COLUMNS);
        verify(objectManager, never()).persistVariable(anyString(), any());
    }

    @Test
    void directWriteStoresTrimmedTitleAndLowerCaseTemplateFormat() {
        controller().setVariable(REPORT, "title", text("  Kit  "), ADMIN, HttpHeaders.EMPTY);
        controller().setVariable(REPORT, "templateFormat", text("XLSX"), ADMIN, HttpHeaders.EMPTY);
        controller().setVariable(REPORT, "parameters", text("[\"  id  \"]"), ADMIN, HttpHeaders.EMPTY);
        controller().setVariable(REPORT, "dataSourcePath", text("  " + SOURCE + "  "), ADMIN, HttpHeaders.EMPTY);

        assertThat(stored(report, "title")).isEqualTo("Kit");
        assertThat(stored(report, "templateFormat")).isEqualTo("xlsx");
        assertThat(stored(report, "parameters")).isEqualTo("[\"id\"]");
        assertThat(stored(report, "dataSourcePath")).isEqualTo(SOURCE);
    }

    @Test
    void jsonNullIsRejectedAndTheStoredValueStays() {
        reject("columns", "null", "Invalid report columns JSON");
        reject("columns", "[null]", "Invalid report columns JSON");
        reject("parameters", "null", "Invalid report parameters JSON");
        reject("defaultParameters", "null", "Invalid defaultParameters JSON");

        assertThat(stored(report, "columns")).isEqualTo(COLUMNS);
        assertThat(stored(report, "parameters")).isEqualTo(PARAMETERS);
        assertThat(stored(report, "defaultParameters")).isEqualTo(DEFAULTS);
    }

    @Test
    void definitionSaveRewritesAPreviouslyStoredInvalidLayout() {
        ReportView saved = reports.saveDefinition(
                REPORT,
                new SaveReportDefinitionRequest(
                        "Renamed kit",
                        SOURCE,
                        null,
                        "SELECT 1",
                        List.of("id"),
                        List.of(new ReportColumn("value", "Value")),
                        Map.of("id", 1),
                        1000,
                        30000,
                        null
                )
        );

        assertThat(saved.title()).isEqualTo("Renamed kit");
        assertThat(saved.layout()).isEqualTo("{");
        assertThat(stored(report, "title")).isEqualTo("Renamed kit");
        assertThat(stored(report, "layout")).isEqualTo("{");
    }

    @Test
    void directWriteOfTreeReportTypeWithoutSelectorsIsRejected() {
        assertThatThrownBy(() -> controller().setVariable(
                REPORT,
                "reportType",
                text("tree-variables"),
                ADMIN,
                HttpHeaders.EMPTY
        ))
                .isInstanceOfSatisfying(ResponseStatusException.class, exception -> {
                    assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(exception.getReason()).isEqualTo(
                            "Report devicePathPattern is required for tree-variables reports");
                });
        assertThat(stored(report, "reportType")).isEqualTo("");

        controller().setVariable(
                REPORT, "devicePathPattern", text("  root.platform.devices.  "), ADMIN, HttpHeaders.EMPTY);
        controller().setVariable(REPORT, "variableName", text(" temp "), ADMIN, HttpHeaders.EMPTY);
        controller().setVariable(REPORT, "reportType", text(" tree-variables "), ADMIN, HttpHeaders.EMPTY);

        assertThat(stored(report, "devicePathPattern")).isEqualTo("root.platform.devices.");
        assertThat(stored(report, "variableName")).isEqualTo("temp");
        assertThat(stored(report, "reportType")).isEqualTo("tree-variables");
    }

    private void reject(String name, String value, String message) {
        assertThatThrownBy(() -> controller().setVariable(REPORT, name, text(value), ADMIN, HttpHeaders.EMPTY))
                .isInstanceOfSatisfying(ResponseStatusException.class, exception -> {
                    assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(exception.getReason()).isEqualTo(message);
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

    private static void addReportFields(PlatformObject node) {
        node.addVariable(stringVar("title", "Kit report"));
        node.addVariable(stringVar("dataSourcePath", SOURCE));
        node.addVariable(stringVar("query", "SELECT 1"));
        node.addVariable(stringVar("parameters", PARAMETERS));
        node.addVariable(stringVar("columns", COLUMNS));
        node.addVariable(stringVar("defaultParameters", DEFAULTS));
        node.addVariable(stringVar("layout", "{"));
        node.addVariable(stringVar("templateFormat", ""));
        node.addVariable(stringVar("reportType", ""));
        node.addVariable(stringVar("devicePathPattern", ""));
        node.addVariable(stringVar("variableName", ""));
        node.addVariable(new Variable(
                "maxRows",
                INTEGER,
                true,
                true,
                DataRecord.single(INTEGER, Map.of("value", 1000))
        ));
        node.addVariable(new Variable(
                "refreshIntervalMs",
                INTEGER,
                true,
                true,
                DataRecord.single(INTEGER, Map.of("value", 30000))
        ));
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
