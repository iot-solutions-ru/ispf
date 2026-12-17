package com.ispf.server.report;

import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReportSummaryTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ReportService.ReportView report = mock(ReportService.ReportView.class);

    private Map<String, Object> run(String op, List<Map<String, Object>> rows) {
        when(report.columns()).thenReturn(List.of(new ReportService.ReportColumn("site", "Site"),
                new ReportService.ReportColumn("power", "Power")));
        when(report.layout()).thenReturn(json.writeValueAsString(Map.of("ispfSummaryV1",
                new ReportSummary.Rule("site", "power", op, 2, "Power", "Total"))));
        return ReportSummary.present(json, report, rows, Map.of("rows", rows,
                "columns", List.of(Map.of("field", "power", "label", "Power"))));
    }

    @Test
    void averageUsesRawValuesAndPreservesDetailsAndOrder() throws Exception {
        List<Map<String, Object>> rows = List.of(Map.of("site", "<B>", "power", 2),
                Map.of("site", "A", "power", 10), Map.of("site", "<B>", "power", 3));
        var result = run("avg", rows);
        assertSame(rows, result.get("rows"));
        String html = new String(ReportTableExport.toHtmlTable(result), StandardCharsets.UTF_8);
        assertTrue(html.contains("&lt;B&gt;</td><td>2.50"));
        assertTrue(html.contains("Total</th><th>5.00"));
        assertFalse(new String(ReportTableExport.toCsv(result), StandardCharsets.UTF_8).contains("Total"));
        var stored = json.readValue(json.writeValueAsBytes(result), new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
        try (var book = WorkbookFactory.create(new ByteArrayInputStream(ReportTableExport.toXlsxTable(stored)))) {
            assertEquals(3, book.getSheetAt(0).getLastRowNum());
            var summary = book.getSheet("Summary");
            assertEquals("<B>", summary.getRow(1).getCell(0).getStringCellValue());
            assertEquals(2.5, summary.getRow(1).getCell(1).getNumericCellValue());
            assertEquals("0.00", summary.getRow(1).getCell(1).getCellStyle().getDataFormatString());
            assertEquals(5, summary.getRow(3).getCell(1).getNumericCellValue());
        }
    }

    @Test
    void decimalTotalsSkipNullsAndCountIncludesThem() {
        var empty = new java.util.HashMap<String, Object>();
        empty.put("site", "A");
        empty.put("power", null);
        List<Map<String, Object>> rows = List.of(empty, Map.of("site", "A", "power", new BigDecimal("0.105")),
                Map.of("site", "A", "power", new BigDecimal("0.204")));
        for (var pair : Map.of("sum", "0.31", "count", "3", "avg", "0.15", "min", "0.11", "max", "0.20").entrySet()) {
            assertEquals(pair.getValue(), ((Map<?, ?>) run(pair.getKey(), rows).get("summary")).get("total"));
        }
        assertEquals("—", ((Map<?, ?>) run("sum", List.of()).get("summary")).get("total"));
    }

    @Test
    void mixedCaseFieldsReadNormalizedKeysAndNumericGroupsUsePlainLabels() {
        when(report.columns()).thenReturn(List.of(new ReportService.ReportColumn("Site", "Site"),
                new ReportService.ReportColumn("POWER", "Power")));
        when(report.layout()).thenReturn(json.writeValueAsString(Map.of("ispfSummaryV1",
                new ReportSummary.Rule("Site", "POWER", "sum", 2, "Power", "Total"))));
        List<Map<String, Object>> rows = List.of(Map.of("site", 2500, "power", 2),
                Map.of("site", new BigDecimal("2500.00"), "power", 3));
        var result = ReportSummary.present(json, report, rows, Map.of("rows", rows,
                "columns", List.of(Map.of("field", "POWER", "label", "Power"))));
        String html = new String(ReportTableExport.toHtmlTable(result), StandardCharsets.UTF_8);
        assertTrue(html.contains("<td>2500</td><td>5.00</td>"));
        assertTrue(html.contains("<td>2</td>"));
        assertTrue(new String(ReportTableExport.toCsv(result), StandardCharsets.UTF_8).contains("2\n3"));
    }

    @Test
    void groupsNonFiniteKeysWithoutCoercingThemToDecimals() {
        var result = run("count", List.of(Map.of("site", Double.NaN), Map.of("site", Float.NaN),
                Map.of("site", Double.POSITIVE_INFINITY), Map.of("site", Float.NEGATIVE_INFINITY)));
        var summary = (Map<?, ?>) result.get("summary");
        assertEquals("4", summary.get("total"));
        assertEquals(List.of(Map.of("group", "NaN", "value", "2"),
                Map.of("group", "Infinity", "value", "1"), Map.of("group", "-Infinity", "value", "1")),
                summary.get("rows"));
    }

    @Test
    void rejectsUnsupportedOrMissingFieldsAndPreservesLegacyLayouts() {
        assertThrows(IllegalArgumentException.class, () -> run("unknown", List.of()));
        assertThrows(IllegalArgumentException.class, () -> run("sum", List.of(Map.of("site", "A"))));
        assertThrows(IllegalArgumentException.class, () -> run("sum", List.of(Map.of("site", "A", "power", "bad"))));
        when(report.layout()).thenReturn("old layout");
        assertNull(ReportSummary.rule(json, report));
    }
}
