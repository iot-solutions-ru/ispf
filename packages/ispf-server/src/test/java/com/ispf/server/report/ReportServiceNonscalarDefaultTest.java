package com.ispf.server.report;

import com.ispf.server.object.ObjectManager;
import com.ispf.server.report.ReportService.SaveReportDefinitionRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ReportServiceNonscalarDefaultTest {

    private static final String REPORT = "root.platform.reports.default-proof";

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
    void nonscalarDefaultIsRejectedBeforeSave() {
        IllegalArgumentException object = assertThrows(
                IllegalArgumentException.class,
                () -> service.saveDefinition(REPORT, request(Map.of("p", Map.of("n", 1))))
        );
        assertEquals("Report parameter p must be a scalar value", object.getMessage());

        IllegalArgumentException list = assertThrows(
                IllegalArgumentException.class,
                () -> service.saveDefinition(REPORT, request(Map.of("p", List.of(1))))
        );
        assertEquals("Report parameter p must be a scalar value", list.getMessage());

        verify(objectManager, never()).require(any());
        verify(objectManager, never()).setVariableValue(any(), any(), any());
    }

    private static SaveReportDefinitionRequest request(Map<String, Object> defaultParameters) {
        return new SaveReportDefinitionRequest(
                "default-proof",
                "root.platform.data-sources.default-proof",
                null,
                "SELECT 1 AS value",
                List.of("p"),
                null,
                defaultParameters,
                10,
                null,
                null
        );
    }
}
