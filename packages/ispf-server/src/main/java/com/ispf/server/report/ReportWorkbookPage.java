package com.ispf.server.report;

import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.xssf.usermodel.DefaultIndexedColorMap;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.PrintSetup;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;

import static com.ispf.server.report.ReportTableExport.cellValue;
import static com.ispf.server.report.ReportTableExport.columns;
import static com.ispf.server.report.ReportTableExport.rows;
import static com.ispf.server.report.ReportTableExport.setValue;

/** One continuous print area for the visual layout, also used as the PDF source. */
final class ReportWorkbookPage {
    private final Sheet sheet;
    private final Workbook book;
    private final Map<String, Object> result;
    private final List<Map<String, String>> columns;
    private final int[] widths;
    private int next;
    private int totalWidth;

    static void checkLimits(Map<String, Object> result, List<?> blocks, SpreadsheetVersion version, String format) {
        long height = ReportPage.hasTitle(blocks) ? 0 : 1;
        for (Object raw : blocks) {
            var block = (Map<?, ?>) raw;
            height += switch (block.get("kind").toString()) {
                case "break" -> 0L;
                case "trend" -> ReportTrend.from(block, result) == null ? 0L : 2L;
                case "kpi" -> ReportIndicators.card(block, result) == null ? 0L : 1L;
                case "chart" -> ReportChart.from(block, result) == null ? 0L : 2L;
                case "details" -> 1L + rows(result).size();
                case "summary" -> result.get("summary") instanceof Map<?, ?> summary ? 2L + rows(summary).size() : 0L;
                default -> 1L;
            };
        }
        if (height > version.getMaxRows() || columns(result).size() > version.getMaxColumns()) {
            throw new IllegalArgumentException(format + " layout exceeds " + version.getMaxRows()
                    + " rows or " + version.getMaxColumns() + " columns");
        }
    }

    ReportWorkbookPage(Sheet sheet, Map<String, Object> result) {
        this.sheet = sheet;
        this.book = sheet.getWorkbook();
        this.result = result;
        this.columns = columns(result);
        widths = new int[Math.max(columns.size(), result.containsKey("summary") ? 2 : 1)];
    }

    void write(List<?> blocks) {
        // Establish widths before writing, as SXSSF flushes old rows and merged cells cannot auto-size.
        for (int i = 0; i < widths.length; i++) widths[i] = Math.max(14, 86 / widths.length);
        for (int i = 0; i < columns.size(); i++) measure(i, columns.get(i).get("label"));
        for (var values : rows(result)) {
            checkCancelled();
            for (int i = 0; i < columns.size(); i++) {
                if (widths[i] < 60) measure(i, cellValue(values, columns.get(i).get("field")));
            }
        }
        if (result.get("summary") instanceof Map<?, ?> summary) {
            measure(0, summary.get("groupLabel"));
            measure(0, summary.get("totalLabel"));
            measure(1, summary.get("label"));
            measure(1, summary.get("total"));
            for (var line : rows(summary)) {
                checkCancelled();
                measure(0, line.get("group"));
                measure(1, line.get("value"));
            }
        }
        for (int i = 0; i < widths.length; i++) {
            sheet.setColumnWidth(i, widths[i] * 256);
            totalWidth += widths[i];
        }
        sheet.setDisplayGridlines(false);
        sheet.setFitToPage(true);
        var print = sheet.getPrintSetup();
        print.setPaperSize(PrintSetup.A4_PAPERSIZE);
        print.setLandscape(totalWidth > 110);
        print.setFitWidth((short) 1);
        print.setFitHeight((short) 0);
        sheet.getFooter().setRight("&P / &N");
        if (Boolean.TRUE.equals(result.get("truncated"))) {
            sheet.getFooter().setLeft("Отчёт усечён · строк показано: " + rows(result).size());
        }
        if (!ReportPage.hasTitle(blocks)) {
            fullWidth(Map.of("kind", "title", "size", "normal", "tone", "ink", "align", "left"),
                    String.valueOf(result.getOrDefault("title", "Report")), true);
        }
        boolean pageBreak = false;
        for (Object raw : blocks) {
            checkCancelled();
            var b = (Map<?, ?>) raw;
            if ("break".equals(b.get("kind"))) {
                pageBreak = next > 0;
                continue;
            }
            int start = next;
            String text = b.get("text").toString();
            switch (b.get("kind").toString()) {
                case "title" -> fullWidth(b, text.isBlank() ? String.valueOf(result.get("title")) : text, true);
                case "note" -> fullWidth(b, text, false);
                case "count" -> fullWidth(b, (text + " " + rows(result).size()).trim(), true);
                case "line" -> fullWidth(b, "", false);
                case "summary" -> {
                    if (result.get("summary") instanceof Map<?, ?> summary) writeSummary(b, summary);
                }
                case "trend" -> {
                    var trend = ReportTrend.from(b, result);
                    if (trend != null) {
                        fullWidth(b, trend.title(), true);
                        trend.draw(sheet, next++, Math.min(7, widths.length), b);
                    }
                }
                case "kpi" -> {
                    var card = ReportIndicators.card(b, result);
                    if (card != null) {
                        fullWidth(b, card.label() + "     " + card.value(), true);
                        var row = sheet.getRow(next - 1);
                        row.setHeightInPoints(Math.max(34, row.getHeightInPoints()));
                        row.getCell(0).setCellStyle(card.alert() ? alertStyle(b) : style(b, true, true));
                    }
                }
                case "chart" -> {
                    var chart = ReportChart.from(b, result);
                    if (chart != null) {
                        fullWidth(b, chart.title(), true);
                        chart.draw(sheet, next++, Math.min(7, widths.length), b);
                    }
                }
                case "details" -> writeDetails(b);
                default -> throw new IllegalArgumentException("Invalid report block");
            }
            if (pageBreak && next > start) {
                sheet.setRowBreak(start - 1);
                pageBreak = false;
            }
        }
        book.setPrintArea(0, 0, widths.length - 1, 0, next - 1);
    }

    private void measure(int index, Object value) {
        if (value != null) widths[index] = Math.max(widths[index], Math.min(60, value.toString().length() + 5));
    }

    private static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    private static XSSFColor rgb(int color) {
        return new XSSFColor(new byte[]{(byte) (color >> 16), (byte) (color >> 8), (byte) color}, new DefaultIndexedColorMap());
    }

    private static int points(Map<?, ?> b) {
        int base = "title".equals(b.get("kind")) ? 17 : 11;
        return base + switch (b.get("size").toString()) {
            case "large" -> 3;
            case "small" -> -2;
            default -> 0;
        };
    }

    private CellStyle style(Map<?, ?> b, boolean bold, boolean shaded) {
        var font = book.createFont();
        font.setFontName("Liberation Sans");
        font.setFontHeightInPoints((short) points(b));
        font.setBold(bold);
        short color = switch (b.get("tone").toString()) {
            case "blue" -> IndexedColors.ROYAL_BLUE.getIndex();
            case "teal" -> IndexedColors.TEAL.getIndex();
            default -> IndexedColors.DARK_BLUE.getIndex();
        };
        boolean detailHeading = shaded && "details".equals(b.get("kind"));
        int rgb = switch (b.get("tone").toString()) {
            case "blue" -> 0x185ABA;
            case "teal" -> 0x08766D;
            default -> 0x20364F;
        };
        if (font instanceof XSSFFont xssf) {
            xssf.setColor(rgb(detailHeading ? 0xFFFFFF : rgb));
        } else {
            font.setColor(detailHeading ? IndexedColors.WHITE.getIndex() : color);
        }
        var style = book.createCellStyle();
        style.setFont(font);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        style.setAlignment(switch (b.get("align").toString()) {
            case "right" -> HorizontalAlignment.RIGHT;
            case "center" -> HorizontalAlignment.CENTER;
            default -> HorizontalAlignment.LEFT;
        });
        style.setWrapText(true);
        if (!"center".equals(b.get("align")) && ("details".equals(b.get("kind")) || "summary".equals(b.get("kind")))) {
            style.setIndention((short) 1);
        }
        if ("details".equals(b.get("kind")) && !bold) {
            style.setBorderBottom(BorderStyle.THIN);
            style.setBottomBorderColor(IndexedColors.GREY_25_PERCENT.getIndex());
        }
        if (shaded) {
            if (style instanceof XSSFCellStyle xssf) {
                xssf.setFillForegroundColor(rgb(detailHeading ? rgb : 0xE7F3F4));
            } else {
                if (book instanceof HSSFWorkbook legacy) {
                    legacy.getCustomPalette().setColorAtIndex(IndexedColors.PALE_BLUE.getIndex(),
                            (byte) 231, (byte) 243, (byte) 244);
                }
                style.setFillForegroundColor(detailHeading ? color : IndexedColors.PALE_BLUE.getIndex());
            }
            style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        }
        if ("line".equals(b.get("kind"))) {
            style.setBorderBottom(BorderStyle.MEDIUM);
            style.setBottomBorderColor(color);
        }
        return style;
    }

    private static int lines(String value, int width, int points) {
        if (value == null || value.isEmpty()) return 1;
        int length = Math.max(1, (width - 2) * 9 / points);
        int lines = 0;
        for (String line : value.split("\\R", -1)) lines += Math.max(1, (line.length() + length - 1) / length);
        return lines;
    }

    private Row row(Map<?, ?> b, int lines) {
        Row row = sheet.createRow(next++);
        row.setHeightInPoints(Math.min(405, 8 + lines * points(b) * 1.45f));
        return row;
    }

    private void fullWidth(Map<?, ?> b, String text, boolean bold) {
        var style = style(b, bold, false);
        var row = row(b, lines(text, totalWidth, points(b)));
        if ("line".equals(b.get("kind"))) {
            row.setHeightInPoints(7);
            for (int i = 0; i < widths.length; i++) row.createCell(i).setCellStyle(style);
            return;
        }
        if (widths.length > 1) {
            sheet.addMergedRegion(new CellRangeAddress(row.getRowNum(), row.getRowNum(), 0, widths.length - 1));
        }
        var cell = row.createCell(0);
        cell.setCellValue(text);
        cell.setCellStyle(style);
    }

    private CellStyle alertStyle(Map<?, ?> b) {
        var alert = style(b, true, false);
        var font = book.getFontAt(alert.getFontIndex());
        alert.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        if (alert instanceof XSSFCellStyle xssf && font instanceof XSSFFont xfont) {
            xfont.setColor(rgb(0x861D15));
            xssf.setFillForegroundColor(rgb(0xFFE3DB));
        } else {
            if (book instanceof HSSFWorkbook legacy) {
                legacy.getCustomPalette().setColorAtIndex(IndexedColors.ROSE.getIndex(),
                        (byte) 255, (byte) 227, (byte) 219);
            }
            font.setColor(IndexedColors.DARK_RED.getIndex());
            alert.setFillForegroundColor(IndexedColors.ROSE.getIndex());
        }
        return alert;
    }

    private void writeDetails(Map<?, ?> b) {
        var alert = b.containsKey("condition") ? alertStyle(b) : null;
        var heading = style(b, true, true);
        var body = style(b, false, false);
        int headerLines = 1;
        for (int i = 0; i < columns.size(); i++) {
            headerLines = Math.max(headerLines, lines(columns.get(i).get("label"), widths[i], points(b)));
        }
        var header = row(b, headerLines);
        if (rows(result).size() > 25) {
            sheet.setRepeatingRows(new CellRangeAddress(header.getRowNum(), header.getRowNum(), -1, -1));
        }
        for (int i = 0; i < columns.size(); i++) {
            var cell = header.createCell(i);
            cell.setCellValue(columns.get(i).get("label"));
            cell.setCellStyle(heading);
        }
        for (var values : rows(result)) {
            checkCancelled();
            var row = row(b, 1);
            int height = 1;
            for (int i = 0; i < columns.size(); i++) {
                var cell = row.createCell(i);
                Object value = cellValue(values, columns.get(i).get("field"));
                setValue(cell, value);
                cell.setCellStyle(alert != null && ReportIndicators.highlight(b, columns.get(i).get("field"), value)
                        ? alert : body);
                // Use the rendered cell type. Dates and numbers that exceed Excel's
                // precision are written as text even when the source was not a String.
                if (cell.getCellType() == CellType.STRING) {
                    height = Math.max(height, lines(cell.getStringCellValue(), widths[i], points(b)));
                }
            }
            if (height > 1) row.setHeightInPoints(Math.min(405, 8 + height * points(b) * 1.45f));
        }
    }

    private void writeSummary(Map<?, ?> b, Map<?, ?> summary) {
        var bold = style(b, true, true);
        var body = style(b, false, false);
        int digits = ((Number) summary.get("decimals")).intValue();
        short format = book.createDataFormat().getFormat(digits == 0 ? "0" : "0." + "0".repeat(digits));
        var value = book.createCellStyle();
        value.cloneStyleFrom(body);
        value.setDataFormat(format);
        var total = book.createCellStyle();
        total.cloneStyleFrom(bold);
        total.setDataFormat(format);
        pair(b, summary.get("groupLabel"), summary.get("label"), bold, bold, false);
        for (var line : rows(summary)) {
            checkCancelled();
            pair(b, line.get("group"), line.get("value"), body, value, true);
        }
        pair(b, summary.get("totalLabel"), summary.get("total"), bold, total, true);
    }

    private void pair(Map<?, ?> b, Object label, Object value, CellStyle left, CellStyle right, boolean numeric) {
        var row = row(b, Math.max(lines(label.toString(), widths[0], points(b)), lines(value.toString(), widths[1], points(b))));
        var first = row.createCell(0);
        first.setCellValue(label.toString());
        first.setCellStyle(left);
        var second = row.createCell(1);
        setValue(second, numeric && !"—".equals(value) ? new BigDecimal(value.toString()) : value);
        second.setCellStyle(right);
        if (left.getFillPattern() == FillPatternType.SOLID_FOREGROUND) {
            for (int i = 2; i < widths.length; i++) row.createCell(i).setCellStyle(left);
        }
    }
}
