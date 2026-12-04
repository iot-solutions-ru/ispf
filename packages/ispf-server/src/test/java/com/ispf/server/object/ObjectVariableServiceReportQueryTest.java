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
class ObjectVariableServiceReportQueryTest {

    private static final String REPORT = "root.platform.reports.query-proof";

    @Mock
    private ObjectManager objectManager;

    @Mock
    private ObjectTree objectTree;

    @Mock
    private PlatformObject report;

    @Test
    void nonSelectReportQueryIsRejectedBeforeSave() {
        when(objectManager.tree()).thenReturn(objectTree);
        when(objectTree.require(REPORT)).thenReturn(report);
        when(report.type()).thenReturn(ObjectType.REPORT);
        ObjectManagerLockAnswers.install(objectManager);
        ObjectVariableService service = new ObjectVariableService(
                objectManager, null, null, null, null, null, null, null
        );

        IllegalArgumentException rejected = assertThrows(
                IllegalArgumentException.class,
                () -> service.setVariableValue(REPORT, "query", text("not a select"))
        );

        assertEquals("Report query must start with SELECT or WITH", rejected.getMessage());
        verify(report, never()).setVariableValue(any(), any());
        verify(objectManager, never()).persistVariable(any(), any());
    }

    private static DataRecord text(String query) {
        DataSchema schema = DataSchema.builder("query")
                .field("value", FieldType.STRING)
                .build();
        return DataRecord.single(schema, Map.of("value", query));
    }
}
