package com.ispf.server.report;

import com.ispf.server.object.ObjectManager;
import com.ispf.server.report.ReportService.SaveReportDefinitionRequest;
import org.junit.jupiter.api.BeforeEach;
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
class ReportServiceBlankParameterTest {

    private static final String REPORT = "root.platform.reports.param-proof";

    @Mock
    private ObjectManager objectManager;

    private ReportService service;

    @BeforeEach
    void setUp() {
        service = new ReportService(
                objectManager,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
    }

    @Test
    void blankParameterNameIsRejectedBeforeSave() {
        IllegalArgumentException blank = assertThrows(
                IllegalArgumentException.class,
                () -> service.saveDefinition(REPORT, request(List.of(" ")))
        );

        assertEquals("Report parameter name is required", blank.getMessage());
        verify(objectManager, never()).require(any());
        verify(objectManager, never()).setVariableValue(any(), any(), any());
    }

    private static SaveReportDefinitionRequest request(List<String> parameters) {
        return new SaveReportDefinitionRequest(
                "param-proof",
                "root.platform.data-sources.param-proof",
                null,
                "SELECT 1 AS value",
                parameters,
                null,
                null,
                10,
                null,
                null
        );
    }
}
