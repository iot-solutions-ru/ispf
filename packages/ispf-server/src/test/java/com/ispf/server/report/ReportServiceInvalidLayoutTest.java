package com.ispf.server.report;

import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ReportServiceInvalidLayoutTest {

    @Mock
    private ObjectManager objectManager;

    @Test
    void invalidLayoutIsRejectedBeforeSave() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().saveLayout("root.platform.reports.layout-proof", "{")
        );

        assertEquals("Invalid layout JSON", exception.getMessage());
        verify(objectManager, never()).require(any());
        verify(objectManager, never()).setVariableValue(any(), any(), any());
    }

    @Test
    void layoutCannotReferenceAnUnknownMeasure() {
        var service = org.mockito.Mockito.spy(service());
        var report = org.mockito.Mockito.mock(ReportService.ReportView.class);
        org.mockito.Mockito.doReturn(report).when(service).getReport(any());
        String layout = """
                {"ispfSummaryV1":{"operation":"sum","field":"absent","group":"",
                "decimals":2,"label":"Amount","totalLabel":"Total"}}
                """;
        var error = assertThrows(IllegalArgumentException.class,
                () -> service.saveLayout("root.platform.reports.layout-proof", layout));
        assertEquals("Select an existing report column for the summary", error.getMessage());
        verify(objectManager, never()).setVariableValue(any(), any(), any());
    }

    private ReportService service() {
        return new ReportService(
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
                new ObjectMapper(),
                null,
                null,
                null,
                null
        );
    }
}
