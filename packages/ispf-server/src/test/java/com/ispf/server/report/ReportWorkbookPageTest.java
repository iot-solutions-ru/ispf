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
        result.put("truncated", true);
        result.put("page", List.of(chart, block("summary", "", "ink", "left"), block("details", "", "ink", "left")));
        result.put("summary", Map.of("label", "Power", "groupLabel", "Site", "decimals", 2,
                "rows", List.of(Map.of("group", "<A>", "value", "-10"), Map.of("group", "B", "value", "30"),
                        Map.of("group", "C", "value", "—")), "totalLabel", "Total", "total", "20"));
        var model = ReportChart.from(chart, result);
        assertEquals(0.25, model.zero(), 0.00001);
        assertEquals(model.zero(), model.bars().get(2).end());
        String html = new String(ReportTableExport.toHtmlTable(result), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(html.contains("<h1>" + result.get("title") + "</h1>"));
        assertTrue(html.contains("&lt;output&gt;"));
        assertTrue(html.contains("width:75.0%"));
        for (byte[] bytes : List.of(ReportTableExport.toXlsTable(result), ReportTableExport.toXlsxTable(result))) {
            try (var book = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                assertEquals(1, book.getAllPictures().size());
                assertEquals(result.get("title"), book.getSheetAt(0).getRow(0).getCell(0).getStringCellValue());
                assertTrue(book.getSheetAt(0).getFooter().getLeft().contains("Отчёт усечён"));
                assertEquals(-10, book.getSheetAt(0).getRow(4).getCell(1).getNumericCellValue());
            }
        }
    }

    @Test
    void highlightingComparesExactDecimalsWithoutRoundingToDouble() {
        var rule = Map.of("condition", "above", "threshold", "9007199254740992");
        assertTrue(ReportIndicators.highlight(rule, null, 9007199254740993L));
        assertTrue(ReportIndicators.highlight(rule, null, "9007199254740992.000001"));
        assertFalse(ReportIndicators.highlight(rule, null, "9.007199254740992E15"));
        assertFalse(ReportIndicators.highlight(rule, null, Double.NaN));
    }

    @Test
    void timelineAndCardsRetainGapsThresholdsAndManualPageBreaks() throws Exception {
        var result = data();
        var trend = new LinkedHashMap<>(block("trend", "<MW>", "blue", "left"));
        trend.put("axis", "time");
        var kpi = new LinkedHashMap<>(block("kpi", "Peak", "blue", "left"));
        kpi.putAll(Map.of("metric", "max", "condition", "above", "threshold", "110"));
        var detail = new LinkedHashMap<>(block("details", "", "ink", "left"));
        detail.putAll(Map.of("field", "Power", "condition", "above", "threshold", "110"));
        var split = block("break", "", "ink", "left");
        var page = List.of(trend, kpi, split, detail, block("summary", "", "teal", "left"));
        var mapper = new tools.jackson.databind.ObjectMapper();
        result.put("page", ReportPage.validate(mapper.valueToTree(Map.of("ispfPageV1", page))));
        result.put("summary", Map.of("label", "Power", "groupLabel", "Time", "decimals", 2,
                "rows", List.of(Map.of("group", "2026-01-01 04:00", "value", "112"),
                        Map.of("group", "2026-01-01T00:00Z", "value", "90"),
                        Map.of("group", "2026-01-01T01:00Z", "value", "—")), "totalLabel", "Total", "total", "202"));
        var validated = ReportPage.validate(mapper.valueToTree(Map.of("ispfPageV1", page)));
        assertThrows(IllegalArgumentException.class, () -> ReportPage.checkFields(validated, List.of()));
        ReportPage.checkFields(validated, List.of(new ReportService.ReportColumn("Power", "Power")));
        var plot = ReportTrend.from(trend, result);
        assertEquals(225, plot.points().get(1).x());
        assertEquals(-1, plot.points().get(1).y());
        assertEquals("112", ReportIndicators.card(kpi, result).value());
        assertFalse(ReportIndicators.highlight(detail, "Power", 110));
        assertFalse(ReportIndicators.highlight(detail, "Power", null));
        String html = new String(ReportTableExport.toHtmlTable(result), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(html.contains("&lt;MW&gt;"));
        assertTrue(html.contains("break-after:page"));
        assertFalse(html.contains("stroke-width='2'"));
        for (byte[] bytes : List.of(ReportTableExport.toXlsTable(result), ReportTableExport.toXlsxTable(result))) {
            try (var book = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                var sheet = book.getSheetAt(0);
                assertEquals(1, book.getAllPictures().size());
                assertArrayEquals(new int[]{3}, sheet.getRowBreaks());
                for (var cell : List.of(sheet.getRow(3).getCell(0), sheet.getRow(5).getCell(1))) {
                    var color = cell.getCellStyle().getFillForegroundColorColor();
                    if (color instanceof org.apache.poi.xssf.usermodel.XSSFColor xssf) {
                        assertEquals("FFFFE3DB", xssf.getARGBHex());
                    } else {
                        assertEquals(IndexedColors.ROSE.getIndex(), cell.getCellStyle().getFillForegroundColor());
                    }
                }
                assertEquals(142.5, sheet.getRow(5).getCell(1).getNumericCellValue());
            }
        }
        kpi.put("threshold", "NaN");
        assertThrows(IllegalArgumentException.class, () -> ReportPage.validate(mapper.valueToTree(Map.of("ispfPageV1", page))));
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
    void wrapsDatesAndHighPrecisionNumbersWrittenAsText() throws Exception {
        var result = data();
        var stamp = java.sql.Timestamp.valueOf("2026-01-02 12:34:56.123456789");
        var amount = new java.math.BigInteger("1234567890123456789012345678901234567890");
        result.put("rows", List.of(Map.of("hours", 1), Map.of("site", stamp), Map.of("hours", amount)));
        for (byte[] bytes : List.of(ReportTableExport.toXlsTable(result), ReportTableExport.toXlsxTable(result))) {
            try (var book = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                var sheet = book.getSheetAt(0);
                assertEquals(stamp.toString(), sheet.getRow(8).getCell(0).getStringCellValue());
                assertEquals(amount.toString(), sheet.getRow(9).getCell(2).getStringCellValue());
                assertTrue(sheet.getRow(8).getHeight() > sheet.getRow(7).getHeight());
                assertTrue(sheet.getRow(9).getHeight() > sheet.getRow(7).getHeight());
            }
        }
    }

    @Test
    void omittedAndEmptyColumnLabelsLeaveDataAligned() throws Exception {
        var result = data();
        result.put("columns", List.of(Map.of("field", "site"), Map.of("field", "Power", "label", "")));
        for (byte[] bytes : List.of(ReportTableExport.toXlsTable(result), ReportTableExport.toXlsxTable(result))) {
            try (var book = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                var sheet = book.getSheetAt(0);
                assertEquals("", sheet.getRow(6).getCell(0).getStringCellValue());
                assertEquals("", sheet.getRow(6).getCell(1).getStringCellValue());
                assertEquals(142.5, sheet.getRow(7).getCell(1).getNumericCellValue());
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
