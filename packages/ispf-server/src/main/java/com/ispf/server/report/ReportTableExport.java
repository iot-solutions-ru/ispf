package com.ispf.server.report;

import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.ss.SpreadsheetVersion;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Serialises a report run result ({@code columns} / {@code rows} / {@code title} / {@code truncated}
 * map as produced by {@link ReportService#run}) into tabular download formats.
 */
final class ReportTableExport {

    private ReportTableExport() {
    }

    static byte[] toCsv(Map<String, Object> result) {
        List<Map<String, String>> columns = columns(result);
        List<Map<String, Object>> rows = rows(result);

        StringBuilder csv = new StringBuilder();
        List<String> fields = columns.stream().map(col -> col.get("field")).toList();
        csv.append(columns.stream().map(col -> escapeCsv(col.get("label"))).reduce((a, b) -> a + "," + b).orElse(""));
        csv.append('\n');
        for (Map<String, Object> row : rows) {
            for (int i = 0; i < fields.size(); i++) {
                if (i > 0) {
                    csv.append(',');
                }
                Object value = cellValue(row, fields.get(i));
                csv.append(escapeCsv(value == null ? "" : value.toString()));
            }
            csv.append('\n');
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    static byte[] toHtmlTable(Map<String, Object> result) {
        List<Map<String, String>> columns = columns(result);
        List<Map<String, Object>> rows = rows(result);
        String title = String.valueOf(result.getOrDefault("title", "Report"));
        boolean truncated = Boolean.TRUE.equals(result.get("truncated"));
        int rowCount = result.get("rowCount") instanceof Number number ? number.intValue() : rows.size();

        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html><html><head><meta charset=\"UTF-8\"><title>");
        html.append(escapeHtml(title));
        html.append("</title><style>");
        html.append("body{font-family:system-ui,sans-serif;margin:1.5rem;color:#111}");
        html.append("table{border-collapse:collapse;width:100%;font-size:14px}");
        html.append("th,td{border:1px solid #ccc;padding:0.45rem 0.65rem;text-align:left}");
        html.append("th{background:#f3f4f6}.note{color:#666;font-size:13px;margin:0 0 1rem}");
        html.append("section{margin:1em 0;overflow-wrap:anywhere}section p,section h1,section b{white-space:pre-wrap}");
        html.append(".blue{color:#185aba}.teal{color:#08766d}.small{font-size:0.85em}.large{font-size:1.2em}");
        html.append(".center{text-align:center}.right{text-align:right}section table{font:inherit}section :is(th,td){text-align:inherit}");
        html.append("hr{border:0;border-top:2px solid currentColor}</style></head><body>");
        String truncatedNote = truncated
                ? "<p class=\"note\">Показаны первые " + rowCount + " строк (результат обрезан).</p>"
                : "";
        if (result.get("page") instanceof List<?> blocks) {
            boolean noteWritten = false;
            if (!ReportPage.hasTitle(blocks)) {
                html.append("<h1>").append(escapeHtml(title)).append("</h1>").append(truncatedNote);
                noteWritten = true;
            }
            for (Object raw : blocks) {
                if (!(raw instanceof Map<?, ?> block)) continue;
                String kind = String.valueOf(block.get("kind"));
                if ("summary".equals(kind) && !result.containsKey("summary")) continue;
                String text = String.valueOf(block.get("text"));
                html.append("<section class=\"").append(escapeHtml(block.get("align") + " " + block.get("tone")
                        + " " + block.get("size"))).append("\">");
                switch (kind) {
                    case "title" -> html.append("<h1>").append(escapeHtml(text.isBlank() ? title : text)).append("</h1>");
                    case "note" -> html.append("<p>").append(escapeHtml(text)).append("</p>");
                    case "line" -> html.append("<hr>");
                    case "count" -> html.append("<b>").append(escapeHtml(text)).append(" ").append(rowCount).append("</b>");
                    case "chart" -> ReportChart.appendHtml(html, block, result);
                    case "summary" -> appendSummary(html, result);
                    case "break" -> html.append("<div style='break-after:page'></div>");
                    case "trend" -> {
                        var trend = ReportTrend.from(block, result);
                        if (trend != null) trend.html(html);
                    }
                    case "kpi" -> {
                        var card = ReportIndicators.card(block, result);
                        if (card != null) {
                            html.append("<div style='padding:1em;border-left:4px solid;break-inside:avoid;")
                                    .append(card.alert() ? "color:#861d15;background:#ffe3db" : "background:#edf4fb")
                                    .append("'>").append(escapeHtml(card.label())).append("<br><b style='font-size:1.8em'>")
                                    .append(escapeHtml(card.value())).append("</b></div>");
                        }
                    }
                    case "details" -> appendDetails(html, columns, rows, block);
                    default -> throw new IllegalArgumentException("Invalid report block");
                }
                html.append("</section>");
                if (!noteWritten && "title".equals(kind)) {
                    html.append(truncatedNote);
                    noteWritten = true;
                }
            }
            if (!noteWritten) html.append(truncatedNote);
        } else {
            html.append("<h1>").append(escapeHtml(title)).append("</h1>").append(truncatedNote);
            appendSummary(html, result);
            appendDetails(html, columns, rows, Map.of());
        }
        html.append("</body></html>");
        return html.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendSummary(StringBuilder html, Map<String, Object> result) {
        if (result.get("summary") instanceof Map<?, ?> summary) {
            html.append("<table><thead><tr><th>").append(escapeHtml(summary.get("groupLabel").toString()))
                    .append("</th><th>").append(escapeHtml(summary.get("label").toString())).append("</th></tr></thead><tbody>");
            for (var line : rows(summary)) {
                html.append("<tr><td>").append(escapeHtml(line.get("group").toString()))
                        .append("</td><td>").append(escapeHtml(line.get("value").toString())).append("</td></tr>");
            }
            html.append("</tbody><tfoot><tr><th>").append(escapeHtml(summary.get("totalLabel").toString()))
                    .append("</th><th>").append(escapeHtml(summary.get("total").toString())).append("</th></tr></tfoot></table><br>");
        }
    }

    private static void appendDetails(StringBuilder html, List<Map<String, String>> columns, List<Map<String, Object>> rows, Map<?, ?> block) {
        html.append("<table><thead><tr>");
        List<String> fields = columns.stream().map(col -> col.get("field")).toList();
        for (Map<String, String> column : columns) {
            html.append("<th>").append(escapeHtml(column.get("label"))).append("</th>");
        }
        html.append("</tr></thead><tbody>");
        for (Map<String, Object> row : rows) {
            html.append("<tr>");
            for (String field : fields) {
                Object value = cellValue(row, field);
                html.append(ReportIndicators.highlight(block, field, value)
                        ? "<td style='background:#ffe3db;color:#861d15;font-weight:bold'>" : "<td>").append(escapeHtml(value == null ? "" : value.toString())).append("</td>");
            }
            html.append("</tr>");
        }
        html.append("</tbody></table>");
    }

    /** Office Open XML (.xlsx). */
    static byte[] toXlsxTable(Map<String, Object> result) {
        checkSheetLimits(result, SpreadsheetVersion.EXCEL2007, "XLSX");
        if (rows(result).size() <= 1000) return toWorkbookTable(result, XSSFWorkbook::new, "XLSX");
        return toWorkbookTable(result, () -> {
            var workbook = new SXSSFWorkbook(100);
            workbook.setCompressTempFiles(true);
            return workbook;
        }, "XLSX");
    }

    /** Legacy BIFF (.xls). */
    static byte[] toXlsTable(Map<String, Object> result) {
        checkSheetLimits(result, SpreadsheetVersion.EXCEL97, "XLS");
        return toWorkbookTable(result, HSSFWorkbook::new, "XLS");
    }

    private static void checkSheetLimits(Map<String, Object> result, SpreadsheetVersion version, String format) {
        int maxDataRows = version.getMaxRows() - 1; // Reserve the header.
        if (result.get("page") instanceof List<?> blocks) {
            ReportWorkbookPage.checkLimits(result, blocks, version, format);
            return;
        }
        if ((result.get("summary") instanceof Map<?, ?> summary && rows(summary).size() >= maxDataRows)
                || rows(result).size() > maxDataRows || columns(result).size() > version.getMaxColumns()) {
            throw new IllegalArgumentException(format + " table exceeds " + maxDataRows
                    + " data rows or " + version.getMaxColumns() + " columns");
        }
    }

    private static byte[] toWorkbookTable(Map<String, Object> result, Supplier<Workbook> workbookFactory, String label) {
        List<Map<String, String>> columns = columns(result);
        List<Map<String, Object>> rows = rows(result);
        List<String> fields = columns.stream().map(col -> col.get("field")).toList();

        try (Workbook workbook = workbookFactory.get(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Report");
            if (result.get("page") instanceof List<?> blocks) {
                new ReportWorkbookPage(sheet, result).write(blocks);
                workbook.write(out);
                return out.toByteArray();
            }
            // Flushed SXSSF rows cannot be revisited for font-based column sizing.
            int[] widths = workbook instanceof SXSSFWorkbook ? new int[columns.size()] : null;
            Row header = sheet.createRow(0);
            for (int columnIndex = 0; columnIndex < columns.size(); columnIndex++) {
                String labelText = columns.get(columnIndex).get("label");
                header.createCell(columnIndex).setCellValue(labelText);
                if (widths != null) widths[columnIndex] = Math.max(10, labelText == null ? 0 : labelText.length());
            }
            for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
                if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                Row row = sheet.createRow(rowIndex + 1);
                Map<String, Object> values = rows.get(rowIndex);
                for (int columnIndex = 0; columnIndex < fields.size(); columnIndex++) {
                    Object value = cellValue(values, fields.get(columnIndex));
                    var cell = row.createCell(columnIndex);
                    setValue(cell, value);
                    if (widths != null && value != null && widths[columnIndex] < 60) {
                        widths[columnIndex] = Math.max(widths[columnIndex], value.toString().length());
                    }
                }
            }
            for (int columnIndex = 0; columnIndex < columns.size(); columnIndex++) {
                if (widths == null) sheet.autoSizeColumn(columnIndex);
                else sheet.setColumnWidth(columnIndex, (Math.min(widths[columnIndex], 60) + 2) * 256);
            }
            if (result.get("summary") instanceof Map<?, ?> summary) writeSummary(workbook, summary);
            workbook.write(out);
            return out.toByteArray();
        } catch (java.util.concurrent.CancellationException cancelled) {
            throw cancelled;
        } catch (Exception ex) {
            throw new IllegalStateException(label + " table export failed: " + ex.getMessage(), ex);
        }
    }

    private static boolean fitsExcelNumber(Number number) {
        double value = number.doubleValue();
        if (!Double.isFinite(value)) return false;
        BigDecimal decimal = number instanceof BigDecimal bd ? bd : new BigDecimal(number.toString());
        // Fixed-scale padding does not consume Excel's 15 significant digits.
        return decimal.stripTrailingZeros().precision() <= 15 && BigDecimal.valueOf(value).compareTo(decimal) == 0;
    }

    static void setValue(Cell cell, Object value) {
        if (value instanceof Boolean flag) {
            cell.setCellValue(flag);
        } else if (value instanceof Double decimal && Double.isFinite(decimal)) {
            cell.setCellValue(decimal);
        } else if (value instanceof Float decimal && Float.isFinite(decimal)) {
            // Widen the round-trippable decimal representation, not the binary fraction.
            cell.setCellValue(Double.parseDouble(decimal.toString()));
        } else if (value instanceof Number number && fitsExcelNumber(number)) {
            cell.setCellValue(number.doubleValue());
        } else {
            cell.setCellValue(value == null ? "" : String.valueOf(value));
        }
    }

    private static void writeSummary(Workbook workbook, Map<?, ?> summary) {
        Sheet sheet = workbook.createSheet("Summary");
        sheet.setColumnWidth(0, 32 * 256);
        sheet.setColumnWidth(1, 26 * 256);
        sheet.createFreezePane(0, 1);
        Row header = sheet.createRow(0);
        header.createCell(0).setCellValue(summary.get("groupLabel").toString());
        header.createCell(1).setCellValue(summary.get("label").toString());
        int digits = ((Number) summary.get("decimals")).intValue();
        var style = workbook.createCellStyle();
        style.setDataFormat(workbook.createDataFormat().getFormat(digits == 0 ? "0" : "0." + "0".repeat(digits)));
        int index = 1;
        for (var line : rows(summary)) {
            writeSummaryLine(sheet.createRow(index++), line.get("group"), line.get("value"), style);
        }
        writeSummaryLine(sheet.createRow(index), summary.get("totalLabel"), summary.get("total"), style);
    }

    private static void writeSummaryLine(Row row, Object label, Object value, org.apache.poi.ss.usermodel.CellStyle style) {
        row.createCell(0).setCellValue(label.toString());
        var cell = row.createCell(1);
        String text = value.toString();
        setValue(cell, "—".equals(text) ? text : new BigDecimal(text));
        cell.setCellStyle(style);
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, String>> columns(Map<String, Object> result) {
        return (List<Map<String, String>>) result.get("columns");
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> rows(Map<?, ?> result) {
        return (List<Map<String, Object>>) result.get("rows");
    }

    static Object cellValue(Map<String, Object> row, String field) {
        return row.containsKey(field) ? row.get(field) : row.get(field.toLowerCase(java.util.Locale.ROOT));
    }

    static String escapeHtml(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    static String escapeCsv(String value) {
        if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }
}
