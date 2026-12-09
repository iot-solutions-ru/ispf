package com.ispf.server.binding;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.datasource.DataSourceSqlSession;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.AutomationMetricsRecorder;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class SqlBindingExternalFieldTest {

    private static final DataSchema STRING = DataSchema.builder("text").field("value", FieldType.STRING).build();
    private static final DataSchema INTEGER = DataSchema.builder("n").field("value", FieldType.INTEGER).build();
    private static final DataSchema DOUBLE = DataSchema.builder("n").field("value", FieldType.DOUBLE).build();
    private static final String TARGET = "root.platform.devices.kit-dev";
    private static final String SOURCE = "root.platform.data-sources.kit-ds";

    @Mock
    private ObjectManager objectManager;
    @Mock
    private SystemObjectStructureService structureService;
    @Mock
    private DataSourceSqlSession dataSourceSqlSession;
    @Mock
    private TenantLocalDataAccessGuard tenantLocalDataAccessGuard;
    @Mock
    private AutomationMetricsRecorder metricsRecorder;

    private ObjectTree tree;
    private PlatformObject binding;
    private PlatformObject target;
    private SqlBindingObjectService service;

    @BeforeEach
    void setUp() {
        tree = new ObjectTree();
        target = new PlatformObject("dev", TARGET, ObjectType.DEVICE, "dev", "", null);
        target.addVariable(new Variable("temp", DOUBLE, true, true, null));
        tree.register(target);
        tree.register(new PlatformObject("ds", SOURCE, ObjectType.DATA_SOURCE, "ds", "", null));
        binding = new PlatformObject("binding", "root.platform.bindings.kit", ObjectType.BINDING, "kit", "", null);
        binding.addVariable(new Variable(
                "targetObjectPath",
                STRING,
                true,
                true,
                DataRecord.single(STRING, Map.of("value", TARGET))
        ));
        binding.addVariable(new Variable(
                "variable",
                STRING,
                true,
                true,
                DataRecord.single(STRING, Map.of("value", "temp"))
        ));
        tree.register(binding);
        lenient().when(objectManager.tree()).thenReturn(tree);
        lenient().when(objectManager.require(anyString())).thenAnswer(invocation -> {
            String path = invocation.getArgument(0);
            return tree.findByPath(path).orElseThrow(() -> new ObjectNotFoundException(path));
        });
        service = new SqlBindingObjectService(
                objectManager,
                structureService,
                dataSourceSqlSession,
                tenantLocalDataAccessGuard,
                metricsRecorder
        );
    }

    @Test
    void queryThatIsNotASelectIsRejected() {
        assertThatThrownBy(() -> service.validateExternalBindingField(binding, "query", text("not a select")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Binding query must start with SELECT or WITH");
    }

    @Test
    void stackedSelectIsRejected() {
        assertThatThrownBy(() -> service.validateExternalBindingField(
                binding, "query", text("SELECT 1 AS value; SELECT 2 AS value")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Binding query must not contain statement separators");
    }

    @Test
    void nonPositiveIntervalIsRejected() {
        assertThatThrownBy(() -> service.validateExternalBindingField(binding, "refreshIntervalMs", number(-3)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("refreshIntervalMs must be positive");
        assertThatThrownBy(() -> service.validateExternalBindingField(binding, "refreshIntervalMs", number(0)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("refreshIntervalMs must be positive");
    }

    @Test
    void nonNumericIntervalIsRejectedAsNotANumber() {
        assertThatThrownBy(() -> service.validateExternalBindingField(binding, "refreshIntervalMs", text("nope")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("refreshIntervalMs must be a number");
        DataSchema bool = DataSchema.builder("b").field("value", FieldType.BOOLEAN).build();
        assertThatThrownBy(() -> service.validateExternalBindingField(
                binding,
                "refreshIntervalMs",
                DataRecord.single(bool, Map.of("value", false))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("refreshIntervalMs must be a number");
        assertThatThrownBy(() -> service.validateExternalBindingField(binding, "refreshIntervalMs", text("-3")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("refreshIntervalMs must be positive");
    }

    @Test
    void numericIntervalStringIsKept() {
        DataRecord interval = text("60000");
        assertThat(service.validateExternalBindingField(binding, "refreshIntervalMs", interval)).isSameAs(interval);
    }

    @Test
    void missingDataSourceIsRejected() {
        assertThatThrownBy(() -> service.validateExternalBindingField(
                binding, "dataSourcePath", text("root.platform.data-sources.missing")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown data source: root.platform.data-sources.missing");
    }

    @Test
    void missingTargetIsRejected() {
        assertThatThrownBy(() -> service.validateExternalBindingField(
                binding, "targetObjectPath", text("root.platform.devices.missing")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown object: root.platform.devices.missing");
    }

    @Test
    void targetChangeToAStringVariableIsRejected() {
        String other = "root.platform.devices.kit-text";
        PlatformObject textDevice = new PlatformObject("text", other, ObjectType.DEVICE, "text", "", null);
        textDevice.addVariable(new Variable("temp", STRING, true, true, text("ok")));
        tree.register(textDevice);

        assertThatThrownBy(() -> service.validateExternalBindingField(binding, "targetObjectPath", text(other)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(
                        "SQL binding writes numbers only; variable " + other + ".temp has type STRING. "
                                + "Use a numeric status code, or write it from a function."
                );
    }

    @Test
    void targetChangeToAMissingVariableIsRejected() {
        String other = "root.platform.devices.kit-empty";
        tree.register(new PlatformObject("empty", other, ObjectType.DEVICE, "empty", "", null));

        assertThatThrownBy(() -> service.validateExternalBindingField(binding, "targetObjectPath", text(other)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown variable: temp");
        assertThat(tree.findByPath(other).orElseThrow().getVariable("temp")).isEmpty();
    }

    @Test
    void targetChangeToANumericVariableIsKept() {
        String other = "root.platform.devices.kit-num";
        PlatformObject numeric = new PlatformObject("num", other, ObjectType.DEVICE, "num", "", null);
        numeric.addVariable(new Variable("temp", DOUBLE, true, true, null));
        tree.register(numeric);
        DataRecord path = text(other);

        assertThat(service.validateExternalBindingField(binding, "targetObjectPath", path)).isSameAs(path);
    }

    @Test
    void unknownTriggerObjectPathIsRejected() {
        String missing = "root.platform.devices.missing-trigger";
        assertThatThrownBy(() -> service.validateExternalBindingField(binding, "triggerObjectPath", text(missing)))
                .isInstanceOf(ObjectNotFoundException.class)
                .hasMessage("Object not found: " + missing);
    }

    @Test
    void blankTriggerObjectPathIsCleared() {
        DataRecord cleared = service.validateExternalBindingField(binding, "triggerObjectPath", text(" "));
        assertThat(cleared.firstRow()).containsEntry("value", "");
    }

    @Test
    void existingTriggerObjectPathIsKept() {
        DataRecord path = text(TARGET);
        assertThat(service.validateExternalBindingField(binding, "triggerObjectPath", path)).isSameAs(path);
    }

    @Test
    void unknownRefreshIsRejectedAndManualIsKept() {
        assertThatThrownBy(() -> service.validateExternalBindingField(binding, "refresh", text("NO_SUCH")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("SQL binding refresh must be manual, on_schedule, on_event, or on_function_success");
        assertThatThrownBy(() -> service.validateExternalBindingField(binding, "refresh", text(" manual ")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("SQL binding refresh must be manual, on_schedule, on_event, or on_function_success");
        DataRecord manual = text("manual");
        assertThat(service.validateExternalBindingField(binding, "refresh", manual)).isSameAs(manual);
    }

    @Test
    void blankAndIntervalRefreshAreStoredAsOnSchedule() {
        assertThat(refreshValue("")).isEqualTo("on_schedule");
        assertThat(refreshValue("  ")).isEqualTo("on_schedule");
        assertThat(refreshValue("interval")).isEqualTo("on_schedule");
        assertThat(refreshValue("on_schedule")).isEqualTo("on_schedule");
        assertThat(refreshValue("on_event")).isEqualTo("on_event");
        assertThat(refreshValue("on_function_success")).isEqualTo("on_function_success");
    }

    @Test
    void missingTargetVariableIsRejected() {
        assertThatThrownBy(() -> service.validateExternalBindingField(binding, "variable", text("noSuchTemp")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown variable: noSuchTemp");
        assertThat(service.validateExternalBindingField(binding, "variable", text("temp"))).isNotNull();
    }

    @Test
    void blankValueFieldIsRejected() {
        assertThatThrownBy(() -> service.validateExternalBindingField(binding, "valueField", text(" ")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("valueField must not be blank");
    }

    @Test
    void selectQueryIsKept() {
        DataRecord query = text("SELECT 1 AS value");
        assertThat(service.validateExternalBindingField(binding, "query", query)).isSameAs(query);
    }

    private Object refreshValue(String token) {
        return service.validateExternalBindingField(binding, "refresh", text(token)).firstRow().get("value");
    }

    private static DataRecord text(String value) {
        return DataRecord.single(STRING, Map.of("value", value));
    }

    private static DataRecord number(int value) {
        return DataRecord.single(INTEGER, Map.of("value", value));
    }
}
