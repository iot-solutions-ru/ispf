package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.HistorySampleMode;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.core.object.VariableStorageMode;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.plugin.blueprint.BlueprintVariableDefinition;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.driver.DeviceTelemetryPolicyService;
import com.ispf.server.function.java.JavaFunctionRuntimeService;
import com.ispf.server.history.VariableHistoryService;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.security.PlatformRoleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ObjectVariableServiceTest {

    private static final String PATH = "root.devices.pump-1";
    private static final DataSchema SCHEMA = DataSchema.builder("temperature")
            .field("value", FieldType.DOUBLE)
            .build();

    @Mock
    private ObjectManager objectManager;
    @Mock
    private ObjectVariableRepository variableRepository;
    @Mock
    private ObjectEntityMapper mapper;
    @Mock
    private DeviceTelemetryPolicyService telemetryPolicyService;
    @Mock
    private JavaFunctionRuntimeService javaFunctionRuntimeService;
    @Mock
    private VariableHistoryService variableHistoryService;

    private ObjectTree objectTree;
    private PlatformObject node;
    private ObjectVariableService variableService;

    @BeforeEach
    void setUp() {
        objectTree = new ObjectTree();
        objectTree.register(new PlatformObject("devices", "root.devices", ObjectType.DEVICES, "Devices", "", null));
        node = new PlatformObject("pump", PATH, ObjectType.DEVICE, "Pump", "", null);
        objectTree.register(node);
        lenient().when(objectManager.tree()).thenReturn(objectTree);
        ObjectManagerLockAnswers.install(objectManager);
        lenient().when(objectManager.require(any())).thenAnswer(invocation -> {
            String path = invocation.getArgument(0);
            return objectTree.findByPath(path)
                    .orElseThrow(() -> new com.ispf.core.object.ObjectNotFoundException(path));
        });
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
    }

    @Test
    void createVariablePersistsAndAudits() {
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        Variable created = variableService.createVariable(
                PATH,
                "temperature",
                SCHEMA,
                true,
                true,
                DataRecord.single(SCHEMA, Map.of("value", 1.0)),
                false,
                null
        );

        assertThat(created.name()).isEqualTo("temperature");
        assertThat(node.getVariable("temperature")).isPresent();
        verify(objectManager).persistVariable(eq(PATH), any(Variable.class));
        verify(objectManager).bumpRevision(node);
        verify(objectManager).recordAudit(eq(PATH), eq("CREATE_VARIABLE"), eq("temperature"), any(Long.class), any(Long.class), any());
    }

    @Test
    void createVariableRejectsAnUnknownRoleBeforePersist() {
        installUnknownRole("noSuchRole");

        assertThatThrownBy(() -> variableService.createVariable(
                PATH,
                "temp",
                SCHEMA,
                true,
                true,
                null,
                false,
                null,
                List.of("noSuchRole"),
                List.of()
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown role: noSuchRole");

        assertThat(node.getVariable("temp")).isEmpty();
        verify(objectManager, never()).persistVariable(any(), any());
    }

    @Test
    void updateVariableDefinitionRejectsOnlyANewlyAddedUnknownRole() {
        installUnknownRole("noSuchRole");
        node.addVariable(new Variable(
                "temp",
                SCHEMA,
                true,
                true,
                null,
                false,
                null,
                List.of("gone"),
                List.of()
        ));

        assertThatThrownBy(() -> variableService.updateVariableDefinition(
                PATH,
                "temp",
                null,
                null,
                List.of("gone", "noSuchRole"),
                List.of()
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown role: noSuchRole");

        assertThat(node.getVariable("temp").orElseThrow().readRoles()).containsExactly("gone");
        verify(objectManager, never()).persistVariable(any(), any());
    }

    @Test
    void createVariableRejectsAnOverlongNameBeforePersist() {
        String name = "v".repeat(129);

        assertThatThrownBy(() -> variableService.createVariable(
                PATH,
                name,
                SCHEMA,
                true,
                true,
                null,
                false,
                null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("variable name must be at most 128 characters");

        assertThat(node.getVariable(name)).isEmpty();
        verify(objectManager, never()).persistVariable(any(), any());
    }

    @Test
    void upsertFunctionRejectsAnOverlongNameBeforePersist() {
        String name = "f".repeat(129);
        FunctionDescriptor function = new FunctionDescriptor(name, "long", null, null);

        assertThatThrownBy(() -> variableService.upsertFunction(PATH, function))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("function name must be at most 128 characters");

        assertThat(node.functions()).doesNotContainKey(name);
        verify(objectManager, never()).persistNodeConfig(any(), any(), any(), any());
    }

    @Test
    void upsertFunctionAcceptsANameAtTheColumnLimit() {
        String name = "f".repeat(128);
        FunctionDescriptor function = new FunctionDescriptor(
                name,
                "edge",
                null,
                null,
                "expression",
                "1",
                null,
                null
        );
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        FunctionDescriptor saved = variableService.upsertFunction(PATH, function);

        assertThat(saved.name()).hasSize(128);
        verify(objectManager).persistNodeConfig(eq(node), eq("UPSERT_FUNCTION"), eq(name), any());
    }

    private void installUnknownRole(String unknown) {
        PlatformRoleService roles = mock(PlatformRoleService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<PlatformRoleService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(roles);
        doThrow(new IllegalArgumentException("Unknown role: " + unknown))
                .when(roles).validateOptionalRoleNames(List.of(unknown));
        variableService.setPlatformRoleService(provider);
    }

    @Test
    void deleteVariableDropsHistorianCache() {
        when(mapper.auditDiff(any(), any())).thenReturn("{}");
        ObjectVariableService service = new ObjectVariableService(
                objectManager,
                variableRepository,
                mapper,
                telemetryPolicyService,
                javaFunctionRuntimeService,
                new FunctionScriptValidator(new ObjectMapper()),
                null,
                variableHistoryService
        );
        node.addVariable(new Variable("temperature", SCHEMA, true, true, null));

        service.deleteVariable(PATH, "temperature");

        verify(variableHistoryService).forgetVariable(PATH, "temperature");
        assertThat(node.getVariable("temperature")).isEmpty();
    }

    @Test
    void createVariableRejectsDuplicate() {
        node.addVariable(new Variable("temperature", SCHEMA, true, true, null));

        assertThatThrownBy(() -> variableService.createVariable(
                PATH,
                "temperature",
                SCHEMA,
                true,
                true,
                null,
                false,
                null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already exists");
    }

    @Test
    void deleteVariableRejectsBlueprintCatalogMetadata() {
        DataSchema meta = DataSchema.builder("blueprintType").field("value", FieldType.STRING).build();
        node.addVariable(new Variable("blueprintType", meta, true, false, null));
        node.addVariable(new Variable("suitabilityExpression", meta, true, true, null));

        assertThatThrownBy(() -> variableService.deleteVariable(PATH, "blueprintType"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("blueprintType");
        assertThatThrownBy(() -> variableService.deleteVariable(PATH, "suitabilityExpression"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("suitabilityExpression");
        assertThat(node.getVariable("blueprintType")).isPresent();
        assertThat(node.getVariable("suitabilityExpression")).isPresent();
        verify(variableRepository, never()).deleteByObjectPathAndName(any(), any());
    }

    @Test
    void deleteVariableRejectsIntrinsicCatalogSchemaAndKeepsLocalVariables() {
        DataSchema schema = DataSchema.builder("layout").field("value", FieldType.STRING).build();
        PlatformObject dashboard = new PlatformObject(
                "main",
                "root.platform.dashboards.main",
                ObjectType.DASHBOARD,
                "Main",
                "",
                null
        );
        objectTree.register(dashboard);
        dashboard.addVariable(new Variable("layout", schema, true, true, null));
        dashboard.addVariable(new Variable("note", schema, true, true, null));
        ObjectVariableService scoped = serviceWith(dashboardSchema(schema));
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        assertThatThrownBy(() -> scoped.deleteVariable(dashboard.path(), "layout"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("layout");
        assertThat(dashboard.getVariable("layout")).isPresent();

        scoped.deleteVariable(dashboard.path(), "note");
        assertThat(dashboard.getVariable("note")).isEmpty();
        verify(variableRepository).deleteByObjectPathAndName(dashboard.path(), "note");
    }

    @Test
    void deleteVariableAllowsSchemaNameOnADevice() {
        DataSchema schema = DataSchema.builder("layout").field("value", FieldType.STRING).build();
        node.addVariable(new Variable("layout", schema, true, true, null));
        ObjectVariableService scoped = serviceWith(dashboardSchema(schema));
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        scoped.deleteVariable(PATH, "layout");

        assertThat(node.getVariable("layout")).isEmpty();
    }

    @Test
    void updateVariableDefinitionReplacesSchemaAndKeepsOverlappingValues() {
        DataSchema original = DataSchema.builder("reading")
                .field("value", FieldType.DOUBLE)
                .field("note", FieldType.STRING)
                .build();
        node.addVariable(new Variable(
                "reading",
                original,
                true,
                true,
                DataRecord.single(original, Map.of("value", 1.5, "note", "hot")),
                true,
                14,
                HistorySampleMode.ALL_VALUES,
                true,
                VariableStorageMode.TRANSIENT,
                null,
                List.of("operator"),
                List.of()
        ));
        when(mapper.auditDiff(any(), any())).thenReturn("{}");
        DataSchema next = DataSchema.builder("ignored")
                .field("value", FieldType.DOUBLE)
                .field("unit", FieldType.STRING)
                .build();

        Variable updated = variableService.updateVariableDefinition(
                PATH,
                "reading",
                false,
                null,
                null,
                null,
                next
        );

        assertThat(updated.schema().name()).isEqualTo("reading");
        assertThat(updated.schema().field("note")).isEmpty();
        assertThat(updated.schema().field("unit")).isPresent();
        assertThat(updated.readable()).isFalse();
        assertThat(updated.writable()).isTrue();
        assertThat(updated.historyEnabled()).isTrue();
        assertThat(updated.historyRetentionDays()).contains(14);
        assertThat(updated.historySampleMode()).isEqualTo(HistorySampleMode.ALL_VALUES);
        assertThat(updated.includePreviousValueInEvent()).isTrue();
        assertThat(updated.storageMode()).isEqualTo(VariableStorageMode.TRANSIENT);
        assertThat(updated.readRoles()).containsExactly("operator");
        Map<String, Object> row = updated.value().orElseThrow().firstRow();
        assertThat(row.get("value")).isEqualTo(1.5);
        assertThat(row).doesNotContainKey("note");
        assertThat(row.get("unit")).isNull();
        verify(objectManager).persistVariable(eq(PATH), any(Variable.class));
    }

    @Test
    void updateVariableDefinitionRejectsEmptySchemaAndSystemNames() {
        DataSchema original = DataSchema.builder("reading").field("value", FieldType.DOUBLE).build();
        node.addVariable(new Variable("reading", original, true, true, null));
        node.addVariable(new Variable("driverId", original, true, true, null));

        assertThatThrownBy(() -> variableService.updateVariableDefinition(
                PATH,
                "reading",
                null,
                null,
                null,
                null,
                new DataSchema("reading", List.of())
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least one field");
        assertThat(node.getVariable("reading").orElseThrow().schema().field("value")).isPresent();

        DataSchema renamed = DataSchema.builder("driverId").field("id", FieldType.STRING).build();
        assertThatThrownBy(() -> variableService.updateVariableDefinition(
                PATH,
                "driverId",
                null,
                null,
                null,
                null,
                renamed
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("driverId");
        assertThat(node.getVariable("driverId").orElseThrow().schema().field("value")).isPresent();
    }

    @Test
    void updateVariableDefinitionRejectsIntrinsicCatalogSchema() {
        DataSchema schema = DataSchema.builder("layout").field("value", FieldType.STRING).build();
        PlatformObject dashboard = new PlatformObject(
                "main",
                "root.platform.dashboards.main",
                ObjectType.DASHBOARD,
                "Main",
                "",
                null
        );
        objectTree.register(dashboard);
        dashboard.addVariable(new Variable("layout", schema, true, true, null));
        ObjectVariableService scoped = serviceWith(dashboardSchema(schema));
        DataSchema next = DataSchema.builder("layout").field("other", FieldType.STRING).build();

        assertThatThrownBy(() -> scoped.updateVariableDefinition(
                dashboard.path(),
                "layout",
                null,
                null,
                null,
                null,
                next
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("layout");
        assertThat(dashboard.getVariable("layout").orElseThrow().schema().field("value")).isPresent();
    }

    private ObjectVariableService serviceWith(BlueprintDefinition model) {
        BlueprintRegistry registry = new BlueprintRegistry();
        registry.register(model);
        return new ObjectVariableService(
                objectManager,
                variableRepository,
                mapper,
                telemetryPolicyService,
                javaFunctionRuntimeService,
                new FunctionScriptValidator(new ObjectMapper()),
                registry,
                null
        );
    }

    private static BlueprintDefinition dashboardSchema(DataSchema layout) {
        return new BlueprintDefinition(
                "dash-id",
                "dashboard-v1",
                "",
                BlueprintType.MIXIN,
                ObjectType.DASHBOARD,
                "",
                List.of(BlueprintVariableDefinition.of("layout", "", "info", layout, true, true, null)),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.EPOCH,
                Instant.EPOCH
        );
    }

    @Test
    void setVariableValueUpdatesAndPublishes() {
        node.addVariable(new Variable("temperature", SCHEMA, true, true, null));
        when(mapper.auditDiff(any(), any())).thenReturn("{}");
        DataRecord value = DataRecord.single(SCHEMA, Map.of("value", 42.0));

        Variable updated = variableService.setVariableValue(PATH, "temperature", value);

        assertThat(updated.value()).contains(value);
        verify(objectManager).persistVariable(PATH, updated);
        verify(objectManager).bumpRevision(node);
        ArgumentCaptor<ObjectChangeEvent> eventCaptor = ArgumentCaptor.forClass(ObjectChangeEvent.class);
        verify(objectManager).publishConfigChange(eventCaptor.capture(), eq(node));
        assertThat(eventCaptor.getValue().type()).isEqualTo(ObjectChangeType.VARIABLE_UPDATED);
    }

    @Test
    void upsertFunctionSyncsRuntimeAndPersistsConfig() {
        FunctionDescriptor function = new FunctionDescriptor(
                "ping",
                "Ping",
                null,
                null,
                "expression",
                "1+1",
                null,
                null
        );
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        FunctionDescriptor saved = variableService.upsertFunction(PATH, function);

        assertThat(saved.name()).isEqualTo("ping");
        verify(javaFunctionRuntimeService).syncOnSave(PATH, function, null);
        verify(objectManager).persistNodeConfig(eq(node), eq("UPSERT_FUNCTION"), eq("ping"), any());
        verify(objectManager).publishConfigChange(eq(ObjectChangeType.UPDATED), eq(PATH), any(Long.class));
    }

    @Test
    void upsertFunctionRejectsInvalidScriptBeforeSaving() {
        FunctionDescriptor function = new FunctionDescriptor(
                "listRows",
                "List rows",
                null,
                null,
                "script",
                "{\"steps\":[{\"type\":\"selectAll\",\"var\":\"rows\",\"sql\":\"SELECT 1\"}]}",
                null,
                null
        );

        assertThatThrownBy(() -> variableService.upsertFunction(PATH, function))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("listRows")
                .hasMessageContaining("Unknown script step type: selectAll");
        assertThat(node.functions()).doesNotContainKey("listRows");
        verify(javaFunctionRuntimeService, never()).syncOnSave(any(), any(), any());
        verify(objectManager, never()).persistNodeConfig(any(), any(), any(), any());
    }

    @Test
    void upsertFunctionRejectsBlankAndBrokenExpressionBeforeSaving() {
        FunctionDescriptor blank = new FunctionDescriptor(
                "blankExpr",
                "Blank",
                null,
                null,
                "expression",
                " ",
                null,
                null
        );
        FunctionDescriptor broken = new FunctionDescriptor(
                "brokenExpr",
                "Broken",
                null,
                null,
                "expression",
                "{\"expression\":",
                null,
                null
        );

        assertThatThrownBy(() -> variableService.upsertFunction(PATH, blank))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("blankExpr")
                .hasMessageContaining("Expression function body is blank");
        assertThatThrownBy(() -> variableService.upsertFunction(PATH, broken))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("brokenExpr")
                .hasMessageContaining("Invalid expression function JSON");
        assertThat(node.functions()).doesNotContainKey("blankExpr");
        assertThat(node.functions()).doesNotContainKey("brokenExpr");
        verify(objectManager, never()).persistNodeConfig(any(), any(), any(), any());
    }

    @Test
    void upsertFunctionRejectsUnknownSqlDataSourceBeforeSaving() {
        String body = "{\"steps\":[{\"type\":\"selectOne\",\"var\":\"row\",\"sql\":\"SELECT 1\"},{\"type\":\"return\",\"fields\":{\"ok\":true}}]}";
        FunctionDescriptor missing = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "script",
                body,
                "root.platform.data-sources.script-ds-missing",
                null
        );
        FunctionDescriptor notDs = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "script",
                body,
                PATH,
                null
        );

        assertThatThrownBy(() -> variableService.upsertFunction(PATH, missing))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("probeFn")
                .hasMessageContaining("Unknown data source: root.platform.data-sources.script-ds-missing");
        assertThatThrownBy(() -> variableService.upsertFunction(PATH, notDs))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("probeFn")
                .hasMessageContaining("Not a data source: " + PATH);
        assertThat(node.functions()).doesNotContainKey("probeFn");
        verify(objectManager, never()).persistNodeConfig(any(), any(), any(), any());
    }

    @Test
    void upsertFunctionRejectsUnresolvedScriptStepBeforeSaving() {
        String writeGhost = "{\"steps\":[{\"type\":\"writeVariable\",\"objectPath\":\"self\",\"variable\":\"ghost\",\"fields\":{\"value\":1}},{\"type\":\"return\",\"fields\":{\"ok\":true}}]}";
        String blankExpr = "{\"steps\":[{\"type\":\"setVar\",\"var\":\"n\",\"expression\":\"  \"},{\"type\":\"return\",\"fields\":{\"ok\":true}}]}";
        String blankSql = "{\"steps\":[{\"type\":\"selectOne\",\"var\":\"row\",\"sql\":\"  \"},{\"type\":\"return\",\"fields\":{\"ok\":true}}]}";
        String brokenSpec = "{\"steps\":[{\"type\":\"queryRows\",\"var\":\"rows\",\"spec\":\"{\"},{\"type\":\"return\",\"fields\":{\"ok\":true}}]}";
        String brokenScan = "{\"steps\":[{\"type\":\"scan_objects\",\"var\":\"rows\",\"spec\":\"{\"},{\"type\":\"return\",\"fields\":{\"ok\":true}}]}";
        String incompleteSpec = "{\"steps\":[{\"type\":\"queryRows\",\"var\":\"rows\",\"spec\":\"{\\\"from\\\":{}}\"},{\"type\":\"return\",\"fields\":{\"ok\":true}}]}";

        assertThatThrownBy(() -> variableService.upsertFunction(PATH, script("probeFn", writeGhost)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown variable: ghost");
        assertThatThrownBy(() -> variableService.upsertFunction(PATH, script("probeFn", blankExpr)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("setVar expression is incomplete");
        assertThatThrownBy(() -> variableService.upsertFunction(PATH, script("probeFn", blankSql)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("requires sql");
        assertThatThrownBy(() -> variableService.upsertFunction(PATH, script("probeFn", brokenSpec)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid OQ spec JSON");
        assertThatThrownBy(() -> variableService.upsertFunction(PATH, script("probeFn", brokenScan)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid OQ spec JSON");
        assertThatThrownBy(() -> variableService.upsertFunction(PATH, script("probeFn", incompleteSpec)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("from.sourcePathPattern is required");
        assertThat(node.functions()).doesNotContainKey("probeFn");
        verify(objectManager, never()).persistNodeConfig(any(), any(), any(), any());
    }

    @Test
    void upsertFunctionAllowsBlankSqlDataSourceForPlatformCatalog() {
        String body = "{\"steps\":[{\"type\":\"selectOne\",\"var\":\"row\",\"sql\":\"SELECT 1\"},{\"type\":\"return\",\"fields\":{\"ok\":true}}]}";
        FunctionDescriptor blank = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "script",
                body,
                null,
                null
        );
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        FunctionDescriptor saved = variableService.upsertFunction(PATH, blank);

        assertThat(saved.dataSourcePath()).isNull();
        assertThat(node.functions()).containsKey("probeFn");
        verify(objectManager).persistNodeConfig(eq(node), eq("UPSERT_FUNCTION"), eq("probeFn"), any());
    }

    @Test
    void upsertFunctionSavesScriptWithCommentSqlLiteralSemicolonAndTemplateSpec() {
        node.addVariable(new Variable("temperature", SCHEMA, true, true, null));
        String body = "{\"steps\":["
                + "{\"type\":\"selectOne\",\"var\":\"row\",\"sql\":\"-- step 1; step 2\\nSELECT string_agg(x, ';') AS value\"},"
                + "{\"type\":\"queryRows\",\"var\":\"rows\",\"spec\":\"${specVar}\"},"
                + "{\"type\":\"writeVariable\",\"objectPath\":\"$input.path\",\"variable\":\"$input.var\",\"fields\":{\"value\":1}},"
                + "{\"type\":\"writeVariable\",\"objectPath\":\"self\",\"variable\":\"temperature\",\"fields\":{\"value\":1}},"
                + "{\"type\":\"return\",\"fields\":{\"ok\":true}}]}";
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        variableService.upsertFunction(PATH, script("probeFn", body));

        assertThat(node.functions()).containsKey("probeFn");
        verify(objectManager).persistNodeConfig(eq(node), eq("UPSERT_FUNCTION"), eq("probeFn"), any());
    }

    @Test
    void upsertFunctionPersistsTrimmedExistingSqlDataSource() {
        String dsPath = "root.platform.data-sources.script-ds";
        objectTree.register(new PlatformObject(
                "script-ds",
                dsPath,
                ObjectType.DATA_SOURCE,
                "script-ds",
                "",
                null
        ));
        String body = "{\"steps\":[{\"type\":\"selectOne\",\"var\":\"row\",\"sql\":\"SELECT 1\"},{\"type\":\"return\",\"fields\":{\"ok\":true}}]}";
        FunctionDescriptor padded = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "script",
                body,
                "  " + dsPath + "  ",
                null
        );
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        FunctionDescriptor saved = variableService.upsertFunction(PATH, padded);

        assertThat(saved.dataSourcePath()).isEqualTo(dsPath);
        assertThat(node.functions().get("probeFn").dataSourcePath()).isEqualTo(dsPath);
    }

    @Test
    void upsertFunctionOmitsWhitespaceOnlySqlDataSource() {
        String body = "{\"steps\":[{\"type\":\"selectOne\",\"var\":\"row\",\"sql\":\"SELECT 1\"},{\"type\":\"return\",\"fields\":{\"ok\":true}}]}";
        FunctionDescriptor whitespaceDs = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "script",
                body,
                "   ",
                null
        );
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        FunctionDescriptor saved = variableService.upsertFunction(PATH, whitespaceDs);

        assertThat(saved.dataSourcePath()).isNull();
        assertThat(node.functions().get("probeFn").dataSourcePath()).isNull();
    }

    @Test
    void upsertFunctionSavesReadVariableRefAndLiteralPeerObjectPath() {
        node.addVariable(new Variable("temperature", SCHEMA, true, true, null));
        String peerPath = "root.devices.tank";
        PlatformObject peer = new PlatformObject("tank", peerPath, ObjectType.DEVICE, "Tank", "", null);
        peer.addVariable(new Variable("level", SCHEMA, true, true, null));
        objectTree.register(peer);
        String body = "{\"steps\":["
                + "{\"type\":\"readVariable\",\"var\":\"t\",\"ref\":\"variable:self/temperature\"},"
                + "{\"type\":\"writeVariable\",\"objectPath\":\"" + peerPath + "\",\"variable\":\"level\",\"fields\":{\"value\":1}},"
                + "{\"type\":\"return\",\"fields\":{\"ok\":true}}]}";
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        variableService.upsertFunction(PATH, script("probeFn", body));

        assertThat(node.functions()).containsKey("probeFn");
    }

    @Test
    void upsertFunctionRejectsUnknownLiteralObjectPath() {
        String body = "{\"steps\":["
                + "{\"type\":\"writeVariable\",\"objectPath\":\"root.devices.missing\",\"variable\":\"level\",\"fields\":{\"value\":1}},"
                + "{\"type\":\"return\",\"fields\":{\"ok\":true}}]}";

        assertThatThrownBy(() -> variableService.upsertFunction(PATH, script("probeFn", body)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown object: root.devices.missing");
        assertThat(node.functions()).doesNotContainKey("probeFn");
    }

    private static FunctionDescriptor script(String name, String body) {
        return new FunctionDescriptor(name, "Probe", null, null, "script", body, null, null);
    }

    @Test
    void upsertFunctionRejectsUnreadablePulseBeforeSaving() {
        FunctionDescriptor broken = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "pulse",
                "not-json",
                null,
                null
        );
        FunctionDescriptor missing = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "pulse",
                "{\"variable\":\"ghost\"}",
                null,
                null
        );

        assertThatThrownBy(() -> variableService.upsertFunction(PATH, broken))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("probeFn")
                .hasMessageContaining("Invalid pulse sourceBody");
        assertThatThrownBy(() -> variableService.upsertFunction(PATH, missing))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("probeFn")
                .hasMessageContaining("Unknown variable: ghost");
        assertThat(node.functions()).doesNotContainKey("probeFn");
        verify(javaFunctionRuntimeService, never()).syncOnSave(any(), any(), any());
        verify(objectManager, never()).persistNodeConfig(any(), any(), any(), any());
    }

    @Test
    void upsertFunctionRejectsUnreadableObjectQueryBeforeSaving() {
        FunctionDescriptor broken = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "object-query",
                "{",
                null,
                null
        );
        FunctionDescriptor missingFrom = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "object-query",
                "{\"from\":\"missing\"}",
                null,
                null
        );
        FunctionDescriptor emptyFromObject = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "object-query",
                "{\"from\":{}}",
                null,
                null
        );
        FunctionDescriptor blankPattern = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "object-query",
                "{\"from\":{\"sourcePathPattern\":\"\"}}",
                null,
                null
        );

        assertThatThrownBy(() -> variableService.upsertFunction(PATH, broken))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("probeFn")
                .hasMessageContaining("Invalid OQ spec JSON");
        assertThatThrownBy(() -> variableService.upsertFunction(PATH, missingFrom))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("probeFn")
                .hasMessageContaining("from.sourcePathPattern is required");
        assertThatThrownBy(() -> variableService.upsertFunction(PATH, emptyFromObject))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("probeFn")
                .hasMessageContaining("from.sourcePathPattern is required");
        assertThatThrownBy(() -> variableService.upsertFunction(PATH, blankPattern))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("probeFn")
                .hasMessageContaining("from.sourcePathPattern is required");
        assertThat(node.functions()).doesNotContainKey("probeFn");
        verify(objectManager, never()).persistNodeConfig(any(), any(), any(), any());
    }

    @Test
    void upsertFunctionRejectsUnknownSourceTypeBeforeSaving() {
        FunctionDescriptor unknown = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "NO_SUCH",
                "{\"steps\":[{\"type\":\"return\",\"fields\":{\"ok\":true}}]}",
                null,
                null
        );
        FunctionDescriptor javascript = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "javascript",
                "{\"steps\":[{\"type\":\"return\",\"fields\":{\"ok\":true}}]}",
                null,
                null
        );

        assertThatThrownBy(() -> variableService.upsertFunction(PATH, unknown))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Function probeFn: Unknown source type: NO_SUCH");
        assertThatThrownBy(() -> variableService.upsertFunction(PATH, javascript))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Function probeFn: Unknown source type: javascript");
        assertThat(node.functions()).doesNotContainKey("probeFn");
        verify(javaFunctionRuntimeService, never()).syncOnSave(any(), any(), any());
        verify(objectManager, never()).persistNodeConfig(any(), any(), any(), any());
    }

    @Test
    void upsertFunctionStoresCanonicalSourceType() {
        FunctionDescriptor function = new FunctionDescriptor(
                "probeFn",
                "Probe",
                null,
                null,
                "Script",
                "{\"steps\":[{\"type\":\"return\",\"fields\":{\"ok\":true}}]}",
                null,
                null
        );
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        FunctionDescriptor saved = variableService.upsertFunction(PATH, function);

        assertThat(saved.sourceType()).isEqualTo("script");
        assertThat(node.functions().get("probeFn").sourceType()).isEqualTo("script");
    }

    @Test
    void upsertFunctionTreatsBlankSourceTypeAsNullAndTrimsKnownTypes() {
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        FunctionDescriptor blank = new FunctionDescriptor(
                "blankFn",
                "Blank",
                null,
                null,
                "",
                "{\"steps\":[{\"type\":\"return\",\"fields\":{\"ok\":true}}]}",
                null,
                null
        );
        FunctionDescriptor spaces = new FunctionDescriptor(
                "spacesFn",
                "Spaces",
                null,
                null,
                "  ",
                "{\"steps\":[{\"type\":\"return\",\"fields\":{\"ok\":true}}]}",
                null,
                null
        );
        FunctionDescriptor padded = new FunctionDescriptor(
                "paddedFn",
                "Padded",
                null,
                null,
                " script ",
                "{\"steps\":[{\"type\":\"return\",\"fields\":{\"ok\":true}}]}",
                null,
                null
        );

        assertThat(variableService.upsertFunction(PATH, blank).sourceType()).isNull();
        assertThat(variableService.upsertFunction(PATH, spaces).sourceType()).isNull();
        assertThat(variableService.upsertFunction(PATH, padded).sourceType()).isEqualTo("script");
        assertThat(node.functions().get("blankFn").sourceType()).isNull();
        assertThat(node.functions().get("spacesFn").sourceType()).isNull();
        assertThat(node.functions().get("paddedFn").sourceType()).isEqualTo("script");
    }

    @Test
    void upsertFunctionSavesValidScript() {
        FunctionDescriptor function = new FunctionDescriptor(
                "ok",
                "Ok",
                null,
                null,
                "script",
                "{\"steps\":[{\"type\":\"return\",\"fields\":{\"ok\":true}}]}",
                null,
                null
        );
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        variableService.upsertFunction(PATH, function);

        assertThat(node.functions()).containsKey("ok");
        verify(objectManager).persistNodeConfig(eq(node), eq("UPSERT_FUNCTION"), eq("ok"), any());
    }

    @Test
    void updateVariableHistoryInvalidatesTelemetryPolicy() {
        node.addVariable(new Variable("temperature", SCHEMA, true, true, null, true, 7));
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        Variable updated = variableService.updateVariableHistory(
                PATH,
                "temperature",
                false,
                null,
                null,
                null,
                null,
                null
        );

        assertThat(updated.historyEnabled()).isFalse();
        verify(telemetryPolicyService).invalidateVariable(PATH, "temperature");
        verify(objectManager).persistVariable(eq(PATH), any(Variable.class));
    }

    @Test
    void createAndUpdateVariableHistoryForgetStaleHistorianCache() {
        when(mapper.auditDiff(any(), any())).thenReturn("{}");
        ObjectVariableService service = new ObjectVariableService(
                objectManager,
                variableRepository,
                mapper,
                telemetryPolicyService,
                javaFunctionRuntimeService,
                new FunctionScriptValidator(new ObjectMapper()),
                null,
                variableHistoryService
        );

        service.createVariable(
                PATH,
                "temperature",
                SCHEMA,
                true,
                true,
                DataRecord.single(SCHEMA, Map.of("value", 20.0)),
                false,
                null
        );
        verify(variableHistoryService).forgetVariable(PATH, "temperature");

        service.updateVariableHistory(
                PATH,
                "temperature",
                true,
                30,
                null,
                HistorySampleMode.CHANGES_ONLY,
                null,
                null
        );
        verify(variableHistoryService).forgetVariable(PATH, "temperature");
        verify(variableHistoryService).refreshSamplingPolicy(PATH, "temperature");
    }
}
