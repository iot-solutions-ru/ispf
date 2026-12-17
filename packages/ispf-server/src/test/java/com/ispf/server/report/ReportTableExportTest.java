package com.ispf.server.report;

import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportTableExportTest {

    private static Map<String, Object> result() {
        Map<String, Object> row1 = new LinkedHashMap<>();
        row1.put("device", "pump-1");
        row1.put("note", "a,b \"quoted\"");
        Map<String, Object> row2 = new LinkedHashMap<>();
        row2.put("device", "<tank>");
        row2.put("note", null);
        return Map.of(
                "title", "Shift & report",
                "columns", List.of(Map.of("field", "device", "label", "Device"), Map.of("field", "note", "label", "Note")),
                "rows", List.of(row1, row2),
                "rowCount", 2,
                "truncated", true
        );
    }

    @Test
    void decimalPaddingDoesNotChangeTheExcelCellType() throws Exception {
        var data = new LinkedHashMap<>(result());
        var precise = new BigDecimal("1234567890123456.0000");
        data.put("rows", List.of(
                Map.of("device", new BigDecimal("12.50"), "note", new BigDecimal("12.500000000000000000")),
                Map.of("device", new BigDecimal("123456789012345.000"), "note", precise),
                Map.of("device", BigDecimal.ZERO.setScale(20), "note", new BigDecimal("1E-400"))));
        try (Workbook xlsx = new XSSFWorkbook(new ByteArrayInputStream(ReportTableExport.toXlsxTable(data)));
             Workbook xls = new HSSFWorkbook(new ByteArrayInputStream(ReportTableExport.toXlsTable(data)))) {
            for (var book : List.of(xlsx, xls)) {
                var sheet = book.getSheetAt(0);
                assertEquals(12.5, sheet.getRow(1).getCell(0).getNumericCellValue());
                assertEquals(12.5, sheet.getRow(1).getCell(1).getNumericCellValue());
                assertEquals(123456789012345d, sheet.getRow(2).getCell(0).getNumericCellValue());
                assertEquals(precise.toString(), sheet.getRow(2).getCell(1).getStringCellValue());
                assertEquals(0d, sheet.getRow(3).getCell(0).getNumericCellValue());
                assertEquals("1E-400", sheet.getRow(3).getCell(1).getStringCellValue());
            }
        }
    }

    @Test
    void streamedWorkbookKeepsFlushedAndFinalRowsAndTypes() throws Exception {
        var data = new LinkedHashMap<>(result());
        data.put("rows", java.util.stream.IntStream.rangeClosed(1, 1500)
                .mapToObj(i -> Map.of("device", "Датчик " + i, "note", i)).toList());
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(ReportTableExport.toXlsxTable(data)))) {
            var sheet = wb.getSheet("Report");
            assertEquals(1500, sheet.getLastRowNum());
            assertEquals("Датчик 1", sheet.getRow(1).getCell(0).getStringCellValue());
            assertEquals(1500.0, sheet.getRow(1500).getCell(1).getNumericCellValue());
            assertTrue(sheet.getColumnWidth(0) >= 12 * 256);
        }
    }

    @Test
    void interruptedStreamingExportStopsBeforeConsumingAnotherRow() {
        var data = new LinkedHashMap<>(result());
        data.put("rows", new java.util.AbstractList<Map<String, Object>>() {
            @Override
            public int size() {
                return 1500;
            }

            @Override
            public Map<String, Object> get(int index) {
                if (index == 250) Thread.currentThread().interrupt();
                if (index > 250) throw new AssertionError("Read after cancellation");
                return Map.of("device", index);
            }
        });
        try {
            org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.CancellationException.class,
                    () -> ReportTableExport.toXlsxTable(data));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void rejectsLegacySheetOverflowBeforeAllocatingRows() {
        var data = new LinkedHashMap<>(result());
        data.put("rows", java.util.Collections.nCopies(65_536, Map.of()));
        var failure = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> ReportTableExport.toXlsTable(data));
        assertTrue(failure.getMessage().contains("65535"));
    }

    @Test
    void csvEscapesDelimitersAndQuotesAndBlanksNulls() {
        String csv = new String(ReportTableExport.toCsv(result()), StandardCharsets.UTF_8);
        assertEquals("Device,Note\npump-1,\"a,b \"\"quoted\"\"\"\n<tank>,\n", csv);
    }

    @Test
    void htmlEscapesMarkupAndReportsTruncation() {
        String html = new String(ReportTableExport.toHtmlTable(result()), StandardCharsets.UTF_8);
        assertTrue(html.contains("<title>Shift &amp; report</title>"));
        assertTrue(html.contains("<td>&lt;tank&gt;</td>"));
        assertTrue(html.contains("(результат обрезан)"));
        assertFalse(html.contains("truncated"));
        assertTrue(html.indexOf("</h1>") < html.indexOf("class=\"note\""));
        assertFalse(html.contains("<tank>"));
    }

    @Test
    void xlsxAndXlsProduceTheSameSheetThroughDifferentContainers() throws Exception {
        try (Workbook xlsx = new XSSFWorkbook(new ByteArrayInputStream(ReportTableExport.toXlsxTable(result())));
             Workbook xls = new HSSFWorkbook(new ByteArrayInputStream(ReportTableExport.toXlsTable(result())))) {
            for (Workbook workbook : List.of(xlsx, xls)) {
                Sheet sheet = workbook.getSheet("Report");
                assertEquals("Device", sheet.getRow(0).getCell(0).getStringCellValue());
                assertEquals("Note", sheet.getRow(0).getCell(1).getStringCellValue());
                assertEquals("pump-1", sheet.getRow(1).getCell(0).getStringCellValue());
                assertEquals("", sheet.getRow(2).getCell(1).getStringCellValue());
                assertEquals(2, sheet.getLastRowNum());
            }
        }
    }
}
