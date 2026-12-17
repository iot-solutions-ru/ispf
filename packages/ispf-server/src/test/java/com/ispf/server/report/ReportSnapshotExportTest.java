package com.ispf.server.report;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportSnapshotExportTest {
    @Test
    void templateFailureReusesTheSameRowsAndRetainsTypes() throws Exception {
        String path = "root.platform.reports.snapshot";
        ReportService service = mock(ReportService.class);
        ReportTemplateStore store = mock(ReportTemplateStore.class);
        ReportTemplateRouter router = mock(ReportTemplateRouter.class);
        var template = new ReportTemplateStore.StoredTemplate(path, "xlsx", new byte[]{1}, Instant.EPOCH);
        when(store.find(path)).thenReturn(Optional.of(template));
        List<Map<String, Object>> rows = List.of(Map.of("value", 12.5, "ok", true, "id", 123456789012345678L, "fraction", 0.1f));
        var columns = List.of("value", "ok", "id", "fraction").stream().map(field -> Map.of("field", field, "label", field)).toList();
        when(service.run(path, Map.of())).thenReturn(Map.of("rows", rows, "columns", columns));
        var report = mock(ReportService.ReportView.class);
        when(service.getReport(path)).thenReturn(report);
        when(router.fillSpreadsheet(report, template, rows, ReportExportFormat.XLSX))
                .thenThrow(new IllegalArgumentException("Invalid range"));
        var exporter = new ReportExportService(service, store, mock(LibreOfficeDocumentConverter.class), router);
        var file = exporter.export(path, ReportExportFormat.XLSX, Map.of());
        assertTrue(file.templateFallback());
        verify(service).run(path, Map.of());
        try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(file.content()))) {
            var row = workbook.getSheetAt(0).getRow(1);
            assertEquals(0.1, row.getCell(3).getNumericCellValue());
            assertEquals(12.5, row.getCell(0).getNumericCellValue());
            assertTrue(row.getCell(1).getBooleanCellValue());
            assertEquals("123456789012345678", row.getCell(2).getStringCellValue());
        }
    }
}
