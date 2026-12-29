package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.api.ObjectVariableController;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.binding.SqlBindingObjectService;
import com.ispf.server.binding.SqlBindingVariableConstraint;
import com.ispf.server.correlator.EventCorrelatorService;
import com.ispf.server.datasource.DataSourceSqlSession;
import com.ispf.server.eventfilter.EventFilterObjectService;
import com.ispf.server.federation.FederationProxyService;
import com.ispf.server.function.java.JavaFunctionRuntimeService;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.platform.AutomationMetricsRecorder;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The binding constraint has to run inside {@link ObjectVariableService}, which is the write
 * {@code PUT /api/v1/objects/by-path/variables} uses. Create still adds a missing numeric variable.
 */
@ExtendWith(MockitoExtension.class)
class SqlBindingVariableWriteTest {

    private static final DataSchema STRING = DataSchema.builder("text").field("value", FieldType.STRING).build();
    private static final DataSchema INTEGER = DataSchema.builder("n").field("value", FieldType.INTEGER).build();
    private static final DataSchema BOOLEAN = DataSchema.builder("b").field("value", FieldType.BOOLEAN).build();
    private static final DataSchema DOUBLE = DataSchema.builder("n").field("value", FieldType.DOUBLE).build();
    private static final String BINDING = "root.platform.bindings.kit";
    private static final String TARGET = "root.platform.devices.kit-dev";
    private static final String TEXT_TARGET = "root.platform.devices.kit-text";
    private static final String EMPTY_TARGET = "root.platform.devices.kit-empty";
    private static final String FRESH_TARGET = "root.platform.devices.kit-fresh";
    private static final String SOURCE = "root.platform.data-sources.kit-ds";
    private static final String NUMERIC_REJECTION =
            "SQL binding writes numbers only; variable " + TEXT_TARGET + ".temp has type STRING. "
                    + "Use a numeric status code, or write it from a function.";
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
    private SystemObjectStructureService structureService;
    @Mock
    private DataSourceSqlSession dataSourceSqlSession;
    @Mock
    private TenantLocalDataAccessGuard tenantLocalDataAccessGuard;
    @Mock
    private AutomationMetricsRecorder metricsRecorder;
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
    private PlatformObject binding;
    private PlatformObject target;
    private SqlBindingObjectService bindings;
    private ObjectVariableService variableService;

    @BeforeEach
    void setUp() {
        tree = new ObjectTree();
        target = new PlatformObject("dev", TARGET, ObjectType.DEVICE, "dev", "", null);
        target.addVariable(new Variable("temp", DOUBLE, true, true, null));
        tree.register(target);
        PlatformObject textTarget = new PlatformObject("text", TEXT_TARGET, ObjectType.DEVICE, "text", "", null);
        textTarget.addVariable(new Variable("temp", STRING, true, true, text("ok")));
        tree.register(textTarget);
        tree.register(new PlatformObject("empty", EMPTY_TARGET, ObjectType.DEVICE, "empty", "", null));
        PlatformObject freshTarget = new PlatformObject("fresh", FRESH_TARGET, ObjectType.DEVICE, "fresh", "", null);
        freshTarget.addVariable(new Variable("fresh", DOUBLE, true, true, null));
        tree.register(freshTarget);
        tree.register(new PlatformObject("ds", SOURCE, ObjectType.DATA_SOURCE, "ds", "", null));
        binding = new PlatformObject("binding", BINDING, ObjectType.BINDING, "kit", "", null);
        addBindingFields(binding, TARGET, "temp");
        tree.register(binding);

        lenient().when(objectManager.tree()).thenReturn(tree);
        lenient().when(objectManager.require(anyString())).thenAnswer(invocation -> {
            String path = invocation.getArgument(0);
            return tree.findByPath(path).orElseThrow(() -> new ObjectNotFoundException(path));
        });
        lenient().when(objectManager.create(
                anyString(), anyString(), any(ObjectType.class), anyString(), anyString(), nullable(String.class)
        )).thenAnswer(invocation -> {
            String parent = invocation.getArgument(0);
            String name = invocation.getArgument(1);
            PlatformObject created = new PlatformObject(
                    name,
                    parent + "." + name,
                    invocation.getArgument(2),
                    invocation.getArgument(3),
                    invocation.getArgument(4),
                    null
            );
            addBindingFields(created, "", "value");
            tree.register(created);
            return created;
        });
        lenient().when(objectManager.createVariable(
                anyString(),
                anyString(),
                any(DataSchema.class),
                anyBoolean(),
                anyBoolean(),
                any(DataRecord.class),
                anyBoolean(),
                nullable(Integer.class)
        )).thenAnswer(invocation -> {
            PlatformObject owner = tree.findByPath(invocation.getArgument(0)).orElseThrow();
            Variable created = new Variable(
                    invocation.getArgument(1),
                    invocation.getArgument(2),
                    invocation.getArgument(3),
                    invocation.getArgument(4),
                    invocation.getArgument(5)
            );
            owner.addVariable(created);
            return created;
        });
        ObjectManagerLockAnswers.install(objectManager);
        lenient().when(tenantVirtualRootService.toCanonical(anyString(), any())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(federationProxyService.resolve(anyString())).thenReturn(Optional.empty());
        lenient().when(mapper.auditDiff(any(), any())).thenReturn("{}");

        bindings = new SqlBindingObjectService(
                objectManager,
                structureService,
                dataSourceSqlSession,
                tenantLocalDataAccessGuard,
                metricsRecorder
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
                List.of(new SqlBindingVariableConstraint(bindings))
        ));
        lenient().when(objectManager.setVariableValue(anyString(), anyString(), any(DataRecord.class)))
                .thenAnswer(invocation -> variableService.setVariableValue(
                        invocation.getArgument(0),
                        invocation.getArgument(1),
                        invocation.getArgument(2)
                ));
    }

    @Test
    void directWriteOfAStringTargetIsRejectedAndThePathStays() {
        assertThatThrownBy(() -> controller().setVariable(
                BINDING,
                "targetObjectPath",
                text(TEXT_TARGET),
                ADMIN,
                HttpHeaders.EMPTY
        ))
                .isInstanceOfSatisfying(ResponseStatusException.class, exception -> {
                    assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(exception.getReason()).isEqualTo(NUMERIC_REJECTION);
                });

        assertThat(stored(binding, "targetObjectPath")).isEqualTo(TARGET);
        verify(objectManager, never()).persistVariable(anyString(), any());
    }

    @Test
    void directWriteOfATargetMissingTheVariableIsRejectedAndThePathStays() {
        assertThatThrownBy(() -> controller().setVariable(
                BINDING,
                "targetObjectPath",
                text(EMPTY_TARGET),
                ADMIN,
                HttpHeaders.EMPTY
        ))
                .isInstanceOfSatisfying(ResponseStatusException.class, exception -> {
                    assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(exception.getReason()).isEqualTo("Unknown variable: temp");
                });

        assertThat(stored(binding, "targetObjectPath")).isEqualTo(TARGET);
        assertThat(tree.findByPath(EMPTY_TARGET).orElseThrow().getVariable("temp")).isEmpty();
        verify(objectManager, never()).persistVariable(anyString(), any());
    }

    @Test
    void directWriteOfAnUnknownTriggerIsRejectedAndThePathStays() {
        String missing = "root.platform.devices.missing-trigger";

        assertThatThrownBy(() -> controller().setVariable(
                BINDING,
                "triggerObjectPath",
                text(missing),
                ADMIN,
                HttpHeaders.EMPTY
        ))
                .isInstanceOf(ObjectNotFoundException.class)
                .hasMessage("Object not found: " + missing);

        assertThat(stored(binding, "triggerObjectPath")).isEqualTo("");
        verify(objectManager, never()).persistVariable(anyString(), any());
    }

    @Test
    void directWriteStoresBlankAndIntervalRefreshAsOnSchedule() {
        assertThatThrownBy(() -> controller().setVariable(
                BINDING, "refresh", text("NO_SUCH"), ADMIN, HttpHeaders.EMPTY))
                .isInstanceOfSatisfying(ResponseStatusException.class, exception -> {
                    assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(exception.getReason()).isEqualTo(
                            "SQL binding refresh must be manual, on_schedule, on_event, or on_function_success");
                });
        assertThat(stored(binding, "refresh")).isEqualTo("manual");

        controller().setVariable(BINDING, "refresh", text(""), ADMIN, HttpHeaders.EMPTY);
        assertThat(stored(binding, "refresh")).isEqualTo("on_schedule");

        controller().setVariable(BINDING, "refresh", text("interval"), ADMIN, HttpHeaders.EMPTY);
        assertThat(stored(binding, "refresh")).isEqualTo("on_schedule");

        controller().setVariable(BINDING, "refresh", text("manual"), ADMIN, HttpHeaders.EMPTY);
        assertThat(stored(binding, "refresh")).isEqualTo("manual");
    }

    @Test
    void failedTargetWriteLeavesThePreviousVariableName() {
        when(objectManager.setVariableValue(anyString(), anyString(), any(DataRecord.class)))
                .thenAnswer(invocation -> {
                    String name = invocation.getArgument(1);
                    if ("targetObjectPath".equals(name)) {
                        throw new IllegalArgumentException("target write failed");
                    }
                    return variableService.setVariableValue(
                            invocation.getArgument(0),
                            invocation.getArgument(1),
                            invocation.getArgument(2));
                });

        assertThatThrownBy(() -> bindings.upsert(new SqlBindingObjectService.BindingDefinition(
                null,
                "restore-bind",
                TARGET,
                "fresh",
                SOURCE,
                "SELECT 1 AS value",
                "value",
                "manual",
                60_000L,
                "",
                "",
                false,
                null
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("target write failed");

        PlatformObject created = tree.findByPath("root.platform.bindings.restore-bind").orElseThrow();
        assertThat(stored(created, "variable")).isEqualTo("value");
        assertThat(stored(created, "targetObjectPath")).isEqualTo("");
    }

    @Test
    void targetWriteThatFailsAfterApplyKeepsTheNewVariableName() {
        doAnswer(invocation -> {
            Variable variable = invocation.getArgument(1);
            if ("targetObjectPath".equals(variable.name())) {
                throw new IllegalStateException("persist failed");
            }
            return null;
        }).when(objectManager).persistVariable(anyString(), any());

        assertThatThrownBy(() -> bindings.upsert(new SqlBindingObjectService.BindingDefinition(
                BINDING,
                "kit",
                FRESH_TARGET,
                "fresh",
                SOURCE,
                "SELECT 1 AS value",
                "value",
                "manual",
                60_000L,
                "",
                "",
                false,
                null
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("persist failed");

        assertThat(stored(binding, "targetObjectPath")).isEqualTo(FRESH_TARGET);
        assertThat(stored(binding, "variable")).isEqualTo("fresh");
    }

    @Test
    void concurrentTargetWriteDoesNotSeeAnUncommittedVariableName() throws Exception {
        CountDownLatch targetWriteStarted = new CountDownLatch(1);
        CountDownLatch finishTargetWrite = new CountDownLatch(1);
        AtomicInteger targetWrites = new AtomicInteger();
        AtomicReference<Throwable> upsertError = new AtomicReference<>();
        when(objectManager.setVariableValue(anyString(), anyString(), any(DataRecord.class)))
                .thenAnswer(invocation -> {
                    String name = invocation.getArgument(1);
                    if ("targetObjectPath".equals(name) && targetWrites.getAndIncrement() == 0) {
                        targetWriteStarted.countDown();
                        if (!finishTargetWrite.await(5, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("target write was not released");
                        }
                        throw new IllegalArgumentException("target write failed");
                    }
                    return variableService.setVariableValue(
                            invocation.getArgument(0),
                            invocation.getArgument(1),
                            invocation.getArgument(2));
                });

        Thread upsert = new Thread(() -> {
            try {
                bindings.upsert(new SqlBindingObjectService.BindingDefinition(
                        BINDING,
                        "kit",
                        FRESH_TARGET,
                        "fresh",
                        SOURCE,
                        "SELECT 1 AS value",
                        "value",
                        "manual",
                        60_000L,
                        "",
                        "",
                        false,
                        null
                ));
            } catch (Throwable ex) {
                upsertError.set(ex);
            }
        });
        upsert.start();
        assertThat(targetWriteStarted.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(stored(binding, "variable")).isEqualTo("temp");

        assertThatThrownBy(() -> controller().setVariable(
                BINDING,
                "targetObjectPath",
                text(FRESH_TARGET),
                ADMIN,
                HttpHeaders.EMPTY
        ))
                .isInstanceOfSatisfying(ResponseStatusException.class, exception -> {
                    assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(exception.getReason()).isEqualTo("Unknown variable: temp");
                });
        assertThat(stored(binding, "targetObjectPath")).isEqualTo(TARGET);

        finishTargetWrite.countDown();
        upsert.join(5_000);
        assertThat(upsertError.get())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("target write failed");
        assertThat(stored(binding, "targetObjectPath")).isEqualTo(TARGET);
        assertThat(stored(binding, "variable")).isEqualTo("temp");
    }

    @Test
    void upsertInTenantScopeValidatesTheCandidateVariableOnTheCanonicalBinding() {
        String bindingPath = "root.tenant.acme.platform.bindings.tenant-kit";
        String targetPath = "root.tenant.acme.platform.devices.tenant-dev";
        String freshPath = "root.tenant.acme.platform.devices.tenant-fresh";
        String sourcePath = "root.tenant.acme.platform.data-sources.tenant-ds";
        PlatformObject tenantTarget = new PlatformObject("tenant-dev", targetPath, ObjectType.DEVICE, "tenant-dev", "", null);
        tenantTarget.addVariable(new Variable("temp", DOUBLE, true, true, null));
        tree.register(tenantTarget);
        PlatformObject tenantFresh = new PlatformObject("tenant-fresh", freshPath, ObjectType.DEVICE, "tenant-fresh", "", null);
        tenantFresh.addVariable(new Variable("fresh", DOUBLE, true, true, null));
        tree.register(tenantFresh);
        tree.register(new PlatformObject("tenant-ds", sourcePath, ObjectType.DATA_SOURCE, "tenant-ds", "", null));
        PlatformObject tenantBinding = new PlatformObject("tenant-kit", bindingPath, ObjectType.BINDING, "tenant-kit", "", null);
        addBindingFields(tenantBinding, targetPath, "temp");
        tree.register(tenantBinding);

        ObjectTreeTenantContext.runWithTenant("acme", () -> bindings.upsert(new SqlBindingObjectService.BindingDefinition(
                bindingPath,
                "tenant-kit",
                "root.platform.devices.tenant-fresh",
                "fresh",
                "root.platform.data-sources.tenant-ds",
                "SELECT 1 AS value",
                "value",
                "manual",
                60_000L,
                "",
                "",
                false,
                null
        )));

        assertThat(stored(tenantBinding, "targetObjectPath")).isEqualTo(freshPath);
        assertThat(stored(tenantBinding, "variable")).isEqualTo("fresh");
    }

    @Test
    void upsertMovesToATargetThatHasTheNewVariable() {
        bindings.upsert(new SqlBindingObjectService.BindingDefinition(
                BINDING,
                "kit",
                FRESH_TARGET,
                "fresh",
                SOURCE,
                "SELECT 1 AS value",
                "value",
                "manual",
                60_000L,
                "",
                "",
                false,
                null
        ));

        assertThat(stored(binding, "targetObjectPath")).isEqualTo(FRESH_TARGET);
        assertThat(stored(binding, "variable")).isEqualTo("fresh");
    }

    @Test
    void upsertStillCreatesAMissingVariableAndStoresABlankValueFieldAsValue() {
        bindings.upsert(new SqlBindingObjectService.BindingDefinition(
                null,
                "fresh-bind",
                TARGET,
                "fresh",
                SOURCE,
                "SELECT 2 AS value",
                " ",
                "manual",
                60_000L,
                "",
                "",
                false,
                null
        ));

        PlatformObject created = tree.findByPath("root.platform.bindings.fresh-bind").orElseThrow();
        assertThat(stored(created, "targetObjectPath")).isEqualTo(TARGET);
        assertThat(stored(created, "variable")).isEqualTo("fresh");
        assertThat(stored(created, "query")).isEqualTo("SELECT 2 AS value");
        assertThat(stored(created, "valueField")).isEqualTo("value");
        Variable fresh = target.getVariable("fresh").orElseThrow();
        assertThat(fresh.schema().field("value").orElseThrow().type()).isEqualTo(FieldType.DOUBLE);
        assertThat(fresh.value().orElseThrow().firstRow()).containsEntry("value", 0.0);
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

    private static void addBindingFields(PlatformObject node, String targetPath, String variableName) {
        node.addVariable(stringVar("targetObjectPath", targetPath));
        node.addVariable(stringVar("variable", variableName));
        node.addVariable(stringVar("dataSourcePath", ""));
        node.addVariable(stringVar("query", "not a select"));
        node.addVariable(stringVar("valueField", "old"));
        node.addVariable(stringVar("refresh", "manual"));
        node.addVariable(new Variable(
                "refreshIntervalMs",
                INTEGER,
                true,
                true,
                DataRecord.single(INTEGER, Map.of("value", 30_000))
        ));
        node.addVariable(stringVar("triggerObjectPath", ""));
        node.addVariable(stringVar("triggerFunctionName", ""));
        node.addVariable(new Variable(
                "enabled",
                BOOLEAN,
                true,
                true,
                DataRecord.single(BOOLEAN, Map.of("value", true))
        ));
    }

    private static Variable stringVar(String name, String value) {
        return new Variable(name, STRING, true, true, text(value));
    }

    private static Object stored(PlatformObject node, String name) {
        return node.getVariable(name).orElseThrow().value().orElseThrow().firstRow().get("value");
    }

    private static DataRecord text(String value) {
        return DataRecord.single(STRING, Map.of("value", value));
    }
}
