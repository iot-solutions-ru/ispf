package com.ispf.server.report;

import com.ispf.server.object.ObjectManager;
import com.ispf.server.report.ReportService.ReportColumn;
import com.ispf.server.report.ReportService.SaveReportDefinitionRequest;
import com.ispf.server.report.ReportService.SaveTreeVariablesDefinitionRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ReportServiceBlankColumnTest {

    @Mock
    private ObjectManager objectManager;

    @Test
    void blankColumnFieldIsRejectedBeforeSave() {
        ReportService service = new ReportService(
                objectManager, null, null, null, null, null, null, null, null, null, null, null, null, null, null
        );
        List<ReportColumn> columns = List.of(new ReportColumn(" ", " "));

        IllegalArgumentException treeBlank = assertThrows(
                IllegalArgumentException.class,
                () -> service.saveTreeVariablesDefinition(
                        "root.platform.reports.column-proof",
                        new SaveTreeVariablesDefinitionRequest(
                                "column-proof", "root.platform.devices.*", "temperature", columns, 10, null)
                )
        );
        IllegalArgumentException sqlBlank = assertThrows(
                IllegalArgumentException.class,
                () -> service.saveDefinition(
                        "root.platform.reports.column-proof",
                        new SaveReportDefinitionRequest(
                                "column-proof", null, null, "SELECT 1", null, columns, null, 10, null, null)
                )
        );

        assertEquals("Report column field is required", treeBlank.getMessage());
        assertEquals("Report column field is required", sqlBlank.getMessage());
        verify(objectManager, never()).require(any());
        verify(objectManager, never()).setVariableValue(any(), any(), any());
    }
}
