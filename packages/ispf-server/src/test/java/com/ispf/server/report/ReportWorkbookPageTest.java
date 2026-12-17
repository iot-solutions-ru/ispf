package com.ispf.server.report;

import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReportWorkbookPageTest {
    private static Map<String, String> block(String kind, String text, String tone, String align) {
        return Map.of("kind", kind, "text", text, "align", align, "tone", tone,
                "size", kind.equals("title") ? "large" : "normal");
    }

    private static Map<String, Object> data() {
        return new LinkedHashMap<>(Map.of(
                "title", "Сменный отчёт по выработке",
                "columns", List.of(Map.of("field", "site", "label", "Станция"),
                        Map.of("field", "Power", "label", "Выработка, МВт·ч"),
                        Map.of("field", "hours", "label", "Часы работы")),
                "rows", List.of(Map.of("site", "ТЭЦ-1", "power", 142.5, "hours", 8),
                        Map.of("site", "ТЭЦ-2", "power", 108.25, "hours", 8),
                        Map.of("site", "ГЭС-4", "power", 94, "hours", 8)),
                "summary", Map.of("label", "МВт·ч", "groupLabel", "Участок", "decimals", 2,
                        "rows", List.of(Map.of("group", "Северный", "value", "344.75")),
                        "totalLabel", "Итого за смену", "total", "344.75"),
                "page", List.of(block("title", "", "blue", "left"),
                        block("note", "Северный участок   ·   Смена № 2   ·   17 декабря 2026", "ink", "left"),
                        block("line", "", "teal", "left"), block("summary", "", "teal", "left"),
                        block("details", "", "ink", "left"), block("count", "Станций в отчёте", "blue", "right"),
                        block("note", "Показания получены с узлов коммерческого учёта.", "ink", "center"))));
    }

    @Test
    void chartSpansBothSignsAndExportsAlongsideExactValues() throws Exception {
        var result = data();
        var chart = new LinkedHashMap<>(block("chart", "<output>", "blue", "left"));
        chart.put("limit", "5");
        result.put("page", List.of(chart, block("summary", "", "ink", "left"), block("details", "", "ink", "left")));
        result.put("summary", Map.of("label", "Power", "groupLabel", "Site", "decimals", 2,
                "rows", List.of(Map.of("group", "<A>", "value", "-10"), Map.of("group", "B", "value", "30"),
                        Map.of("group", "C", "value", "—")), "totalLabel", "Total", "total", "20"));
        var model = ReportChart.from(chart, result);
        assertEquals(0.25, model.zero(), 0.00001);
        assertEquals(model.zero(), model.bars().get(2).end());
        String html = new String(ReportTableExport.toHtmlTable(result), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(html.contains("&lt;output&gt;"));
        assertTrue(html.contains("width:75.0%"));
        for (byte[] bytes : List.of(ReportTableExport.toXlsTable(result), ReportTableExport.toXlsxTable(result))) {
            try (var book = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                assertEquals(1, book.getAllPictures().size());
                assertEquals(-10, book.getSheetAt(0).getRow(3).getCell(1).getNumericCellValue());
            }
        }
    }

    @Test
    void rendersOnePrintableSheetInCanvasOrderForBothFormats() throws Exception {
        for (byte[] bytes : List.of(ReportTableExport.toXlsTable(data()), ReportTableExport.toXlsxTable(data()))) {
            try (var book = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                assertEquals(1, book.getNumberOfSheets());
                var sheet = book.getSheetAt(0);
                var title = sheet.getRow(0).getCell(0);
                assertEquals(data().get("title"), title.getStringCellValue());
                var font = book.getFontAt(title.getCellStyle().getFontIndex());
                if (font instanceof org.apache.poi.xssf.usermodel.XSSFFont xssf) {
                    assertEquals("FF185ABA", xssf.getXSSFColor().getARGBHex());
                } else {
                    assertEquals(IndexedColors.ROYAL_BLUE.getIndex(), font.getColor());
                }
                assertEquals(20, font.getFontHeightInPoints());
                assertEquals(BorderStyle.MEDIUM, sheet.getRow(2).getCell(2).getCellStyle().getBorderBottom());
                assertEquals("Северный", sheet.getRow(4).getCell(0).getStringCellValue());
                assertEquals(344.75, sheet.getRow(5).getCell(1).getNumericCellValue());
                assertEquals("0.00", sheet.getRow(5).getCell(1).getCellStyle().getDataFormatString());
                assertEquals("Станция", sheet.getRow(6).getCell(0).getStringCellValue());
                assertEquals(142.5, sheet.getRow(7).getCell(1).getNumericCellValue());
                assertEquals("Станций в отчёте 3", sheet.getRow(10).getCell(0).getStringCellValue());
                assertEquals(HorizontalAlignment.CENTER, sheet.getRow(11).getCell(0).getCellStyle().getAlignment());
                assertEquals(1, sheet.getPrintSetup().getFitWidth());
                assertEquals(0, sheet.getPrintSetup().getFitHeight());
                assertTrue(book.getPrintArea(0).contains("$C$12"));
            }
        }
    }

    @Test
    void streamsRowsWithoutGrowingStyleCountOrRequiringSummary() throws Exception {
        var result = data();
        result.remove("summary");
        result.put("rows", Collections.nCopies(1500, Map.of("site", "=1+2", "power", 123456789012345678L, "hours", true)));
        try (var book = WorkbookFactory.create(new ByteArrayInputStream(ReportTableExport.toXlsxTable(result)))) {
            var sheet = book.getSheetAt(0);
            assertEquals(3, sheet.getRepeatingRows().getFirstRow());
            assertEquals(CellType.STRING, sheet.getRow(4).getCell(0).getCellType());
            assertEquals("123456789012345678", sheet.getRow(1503).getCell(1).getStringCellValue());
            assertTrue(sheet.getRow(1503).getCell(2).getBooleanCellValue());
            assertEquals("Станций в отчёте 1500", sheet.getRow(1504).getCell(0).getStringCellValue());
            assertTrue(book.getNumCellStyles() < 30);
        }
    }

    @Test
    void validatesCombinedHeightBeforeWriting() {
        var result = data();
        result.put("rows", Collections.nCopies(65_532, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> ReportTableExport.toXlsTable(result));
    }

    @Test
    void archivedPdfUsesTheArchivedLayoutAndNeverExecutesTheQuery() {
        var reports = mock(ReportService.class);
        var templates = mock(ReportTemplateStore.class);
        var converter = mock(LibreOfficeDocumentConverter.class);
        String path = "root.platform.reports.shift";
        when(templates.find(path)).thenReturn(Optional.empty());
        when(converter.convertSpreadsheetToPdf(any(), eq("xlsx"))).thenAnswer(call -> {
            try (var book = WorkbookFactory.create(new ByteArrayInputStream(call.getArgument(0, byte[].class)))) {
                assertEquals("Станций в отчёте 3", book.getSheetAt(0).getRow(10).getCell(0).getStringCellValue());
            }
            return new byte[]{1, 2};
        });
        var exporter = new ReportExportService(reports, templates, converter, mock(ReportTemplateRouter.class));
        assertArrayEquals(new byte[]{1, 2}, exporter.exportArchived(path, ReportExportFormat.PDF, data()).content());
        verifyNoInteractions(reports);
    }
}
