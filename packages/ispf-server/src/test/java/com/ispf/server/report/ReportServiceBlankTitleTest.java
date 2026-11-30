package com.ispf.server.report;

import com.ispf.server.object.ObjectManager;
import com.ispf.server.report.ReportService.SaveReportDefinitionRequest;
import com.ispf.server.report.ReportService.SaveTreeVariablesDefinitionRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ReportServiceBlankTitleTest {

    @Mock
    private ObjectManager objectManager;

    @Test
    void blankTitleIsRejectedBeforeSave() {
        ReportService service = new ReportService(
                objectManager, null, null, null, null, null, null, null, null, null, null, null, null, null, null
        );

        IllegalArgumentException treeBlank = assertThrows(
                IllegalArgumentException.class,
                () -> service.saveTreeVariablesDefinition(
                        "root.platform.reports.title-proof",
                        new SaveTreeVariablesDefinitionRequest(" ", "root.platform.devices.*", "temperature", null, 10, null)
                )
        );
        IllegalArgumentException sqlEmpty = assertThrows(
                IllegalArgumentException.class,
                () -> service.saveDefinition(
                        "root.platform.reports.title-proof",
                        new SaveReportDefinitionRequest("", null, null, "SELECT 1", null, null, null, 10, null, null)
                )
        );

        assertEquals("Report title is required", treeBlank.getMessage());
        assertEquals("Report title is required", sqlEmpty.getMessage());
        verify(objectManager, never()).require(any());
        verify(objectManager, never()).setVariableValue(any(), any(), any());
    }
}
