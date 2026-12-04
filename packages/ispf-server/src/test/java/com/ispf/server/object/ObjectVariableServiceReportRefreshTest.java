package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ObjectVariableServiceReportRefreshTest {

    private static final String REPORT = "root.platform.reports.refresh-proof";

    @Mock
    private ObjectManager objectManager;

    @Mock
    private ObjectTree objectTree;

    @Mock
    private PlatformObject report;

    @Test
    void nonPositiveReportRefreshIsRejectedBeforeSave() {
        when(objectManager.tree()).thenReturn(objectTree);
        when(objectTree.require(REPORT)).thenReturn(report);
        when(report.type()).thenReturn(ObjectType.REPORT);
        ObjectManagerLockAnswers.install(objectManager);
        ObjectVariableService service = new ObjectVariableService(
                objectManager, null, null, null, null, null, null, null
        );

        IllegalArgumentException negative = assertThrows(
                IllegalArgumentException.class,
                () -> service.setVariableValue(REPORT, "refreshIntervalMs", interval(-3))
        );
        IllegalArgumentException zero = assertThrows(
                IllegalArgumentException.class,
                () -> service.setVariableValue(REPORT, "refreshIntervalMs", interval(0))
        );

        assertEquals("refreshIntervalMs must be positive", negative.getMessage());
        assertEquals("refreshIntervalMs must be positive", zero.getMessage());
        verify(report, never()).setVariableValue(any(), any());
        verify(objectManager, never()).persistVariable(any(), any());
    }

    private static DataRecord interval(int refreshIntervalMs) {
        DataSchema schema = DataSchema.builder("refreshIntervalMs")
                .field("value", FieldType.INTEGER)
                .build();
        return DataRecord.single(schema, Map.of("value", refreshIntervalMs));
    }
}
