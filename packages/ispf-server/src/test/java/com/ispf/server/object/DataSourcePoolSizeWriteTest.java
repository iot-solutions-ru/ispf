package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.datasource.DataSourceObjectService;
import com.ispf.server.datasource.DataSourcePoolSizeConstraint;
import com.ispf.server.driver.DeviceTelemetryPolicyService;
import com.ispf.server.function.java.JavaFunctionRuntimeService;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.persistence.ObjectVariableRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DataSourcePoolSizeWriteTest {

    private static final String PATH = "root.platform.data-sources.ds-proof";
    private static final DataSchema INTEGER = DataSchema.builder("poolSize")
            .field("value", FieldType.INTEGER)
            .build();
    private static final DataSchema LONG = DataSchema.builder("poolSize")
            .field("value", FieldType.LONG)
            .build();
    private static final DataSchema DOUBLE = DataSchema.builder("poolSize")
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

    private ObjectTree objectTree;
    private PlatformObject dataSource;
    private PlatformObject device;
    private ObjectVariableService variableService;

    @BeforeEach
    void setUp() {
        objectTree = new ObjectTree();
        dataSource = new PlatformObject("ds", PATH, ObjectType.DATA_SOURCE, "ds", "", null);
        device = new PlatformObject("dev", "root.platform.devices.pool-other", ObjectType.DEVICE, "dev", "", null);
        objectTree.register(dataSource);
        objectTree.register(device);
        dataSource.addVariable(new Variable("poolSize", INTEGER, true, true, DataRecord.single(INTEGER, Map.of("value", 5))));
        device.addVariable(new Variable(
                "poolSize",
                INTEGER,
                true,
                true,
                DataRecord.single(INTEGER, Map.of("value", 5))
        ));
        lenient().when(objectManager.tree()).thenReturn(objectTree);
        ObjectManagerLockAnswers.install(objectManager);
        lenient().when(objectManager.require(any())).thenAnswer(invocation -> objectTree.require(invocation.getArgument(0)));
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
        variableService.setVariableConstraints(new ObjectVariableConstraintRegistry(List.of(new DataSourcePoolSizeConstraint())));
    }

    @Test
    void negativePoolSizeIsRejectedBeforePersist() {
        assertRejected(pool(INTEGER, -1), "poolSize must be positive");
    }

    @Test
    void zeroPoolSizeIsRejectedBeforePersist() {
        assertRejected(pool(INTEGER, 0), "poolSize must be positive");
    }

    @Test
    void poolSizeBelowIntegerMinIsRejectedBeforePersist() {
        assertRejected(DataRecord.single(LONG, Map.of("value", -4294967295L)), "poolSize must be positive");
    }

    @Test
    void fractionalPoolSizeIsRejectedBeforePersist() {
        assertRejected(DataRecord.single(DOUBLE, Map.of("value", 2.7)), "poolSize must be an integer");
    }

    @Test
    void doublePoolSizeAcceptsIntBoundsAndRejectsOnePast() {
        DataSourceObjectService.validateExternalPoolSize(
                dataSource,
                "poolSize",
                DataRecord.single(DOUBLE, Map.of("value", 1.0))
        );
        DataSourceObjectService.validateExternalPoolSize(
                dataSource,
                "poolSize",
                DataRecord.single(DOUBLE, Map.of("value", (double) Integer.MAX_VALUE))
        );

        assertThatThrownBy(() -> DataSourceObjectService.validateExternalPoolSize(
                dataSource,
                "poolSize",
                DataRecord.single(DOUBLE, Map.of("value", (double) Integer.MAX_VALUE + 1d))
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("poolSize must be positive");
    }

    @Test
    void positivePoolSizeIsStored() {
        when(mapper.auditDiff(any(), any())).thenReturn("{}");
        DataRecord value = pool(INTEGER, 5);

        variableService.setVariableValue(PATH, "poolSize", value);

        assertThat(dataSource.getVariable("poolSize").orElseThrow().value()).contains(value);
        verify(objectManager).persistVariable(PATH, dataSource.getVariable("poolSize").orElseThrow());
    }

    @Test
    void poolSizeOnAnotherObjectTypeIsStored() {
        when(mapper.auditDiff(any(), any())).thenReturn("{}");
        DataRecord value = pool(INTEGER, -1);

        variableService.setVariableValue(device.path(), "poolSize", value);

        assertThat(device.getVariable("poolSize").orElseThrow().value()).contains(value);
        verify(objectManager).persistVariable(device.path(), device.getVariable("poolSize").orElseThrow());
    }

    private void assertRejected(DataRecord value, String message) {
        assertThatThrownBy(() -> variableService.setVariableValue(PATH, "poolSize", value))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(message);
        assertThat(dataSource.getVariable("poolSize").orElseThrow().value().orElseThrow().firstRow().get("value"))
                .isEqualTo(5);
        verify(objectManager, never()).persistVariable(any(), any());
    }

    private static DataRecord pool(DataSchema schema, int value) {
        return DataRecord.single(schema, Map.of("value", value));
    }
}
