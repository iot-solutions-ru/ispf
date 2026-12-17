package com.ispf.server.report;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.ispf.server.report.ReportTableExport.escapeHtml;
import static com.ispf.server.report.ReportTableExport.rows;

/** Only the visible groups determine the scale. The full summary retains exact decimal strings. */
record ReportChart(String title, List<Bar> bars, double zero) {
    record Bar(String group, String value, double end) {}

    static ReportChart from(Map<?, ?> block, Map<String, Object> result) {
        if (!(result.get("summary") instanceof Map<?, ?> summary)) return null;
        var groups = rows(summary);
        if (groups.isEmpty()) return null;
        int n = Math.min(groups.size(), switch (String.valueOf(block.get("limit"))) {
            case "5" -> 5;
            case "15" -> 15;
            default -> 10;
        });
        String text = String.valueOf(block.get("text"));
        String title = (text.isBlank() ? summary.get("label").toString() : text)
                + (n < groups.size() ? " · " + n + "/" + groups.size() : "");
        double max = 0;
        double min = 0;
        double[] values = new double[n];
        for (int i = 0; i < n; i++) {
            String value = groups.get(i).get("value").toString();
            if ("—".equals(value)) continue;
            double v = Double.parseDouble(value);
            if (!Double.isFinite(v)) continue;
            values[i] = v;
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        double scale = Math.max(-min, max);
        if (scale == 0) scale = 1;
        double range = max == min ? 1 : max / scale - min / scale;
        double zero = -min / scale / range;
        var bars = new ArrayList<Bar>();
        for (int i = 0; i < n; i++) {
            var row = groups.get(i);
            bars.add(new Bar(row.get("group").toString(), row.get("value").toString(),
                    zero + values[i] / scale / range));
        }
        return new ReportChart(title, bars, zero);
    }

    static void appendHtml(StringBuilder html, Map<?, ?> block, Map<String, Object> result) {
        var chart = from(block, result);
        if (chart == null) return;
        html.append("<b>").append(escapeHtml(chart.title)).append("</b>");
        for (var bar : chart.bars) {
            html.append("<div style='display:grid;grid-template-columns:26% 1fr 22%;gap:1%;align-items:center;margin:.45em 0;overflow-wrap:anywhere'><span>")
                    .append(escapeHtml(bar.group)).append("</span><div style='position:relative;height:.8em;background:#edf2f7'>")
                    .append("<div style='position:absolute;border-left:1px solid;height:100%;left:").append(chart.zero * 100)
                    .append("%'></div><div style='height:100%;background:currentColor;margin-left:")
                    .append(Math.min(chart.zero, bar.end) * 100).append("%;width:")
                    .append(Math.abs(chart.zero - bar.end) * 100).append("%'></div></div><strong style='text-align:right'>")
                    .append(escapeHtml(bar.value)).append("</strong></div>");
        }
    }

    void draw(Sheet sheet, int row, int columns, Map<?, ?> block) {
        int step = switch (String.valueOf(block.get("size"))) {
            case "small" -> 48;
            case "large" -> 66;
            default -> 56;
        };
        int height = step * bars.size() + 20;
        var image = new BufferedImage(1200, height, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, 1200, height);
            var ink = new Color(0x172D44);
            var accent = switch (String.valueOf(block.get("tone"))) {
                case "blue" -> new Color(0x185ABA);
                case "teal" -> new Color(0x08766D);
                default -> ink;
            };
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, step / 2));
            int axis = 330 + (int) Math.round(zero * 600);
            int y = step / 2 + 10;
            for (var bar : bars) {
                int end = 330 + (int) Math.round(bar.end * 600);
                g.setColor(new Color(0xEDF2F7));
                g.fillRect(330, y - step / 4, 600, step / 2);
                g.setColor(accent);
                g.fillRect(Math.min(axis, end), y - step / 4, Math.abs(axis - end), step / 2);
                g.setColor(ink);
                g.drawLine(axis, y - step / 3, axis, y + step / 3);
                g.drawString(fit(g, bar.group, 300), 10, y + step / 6);
                String label = fit(g, bar.value, 240);
                g.drawString(label, 1190 - g.getFontMetrics().stringWidth(label), y + step / 6);
                y += step;
            }
        } finally {
            g.dispose();
        }
        place(sheet, row, columns, image);
    }

    static void place(Sheet sheet, int row, int columns, BufferedImage image) {
        int height = image.getHeight();
        var book = sheet.getWorkbook();
        var anchor = book.getCreationHelper().createClientAnchor();
        anchor.setCol1(0);
        anchor.setCol2(columns);
        anchor.setRow1(row);
        anchor.setRow2(row + 1);
        sheet.createRow(row).setHeightInPoints(height * 0.375f);
        try (var bytes = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", bytes);
            sheet.createDrawingPatriarch().createPicture(anchor, book.addPicture(bytes.toByteArray(), Workbook.PICTURE_TYPE_PNG));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    static String fit(Graphics2D g, String text, int width) {
        int end = Math.min(64, text.length());
        while (end > 0) {
            String value = end == text.length() ? text : text.substring(0, end) + "…";
            if (g.getFontMetrics().stringWidth(value) <= width) return value;
            end--;
        }
        return "…";
    }
}
