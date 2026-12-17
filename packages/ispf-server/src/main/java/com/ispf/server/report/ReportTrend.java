package com.ispf.server.report;

import org.apache.poi.ss.usermodel.Sheet;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static com.ispf.server.report.ReportTableExport.escapeHtml;
import static com.ispf.server.report.ReportTableExport.rows;

record ReportTrend(String title, List<Point> points, String low, String high) {
    private static final Pattern EPOCH = Pattern.compile("-?[0-9]{1,15}");
    record Sample(long time, String group, String value, double number) {}
    record Point(String group, int x, int y) {}

    private static long timestamp(String group) {
        if (EPOCH.matcher(group).matches()) return Long.parseLong(group);
        if (group.length() == 10) return LocalDate.parse(group).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli();
        var iso = group.replace(' ', 'T');
        if (iso.endsWith("Z") || iso.indexOf('+', 10) >= 0 || iso.indexOf('-', 10) >= 0) {
            return OffsetDateTime.parse(iso).toInstant().toEpochMilli();
        }
        return LocalDateTime.parse(iso).toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    static ReportTrend from(Map<?, ?> block, Map<String, Object> result) {
        if (!(result.get("summary") instanceof Map<?, ?> summary)) return null;
        var samples = new ArrayList<Sample>();
        boolean time = "time".equals(block.get("axis"));
        for (var row : rows(summary)) {
            var group = row.get("group").toString();
            var value = row.get("value").toString();
            try {
                samples.add(new Sample(time ? timestamp(group) : samples.size(), group, value,
                        "—".equals(value) ? Double.NaN : Double.parseDouble(value)));
            } catch (DateTimeException | ArithmeticException | NumberFormatException ex) {
                return null;
            }
        }
        if (time) samples.sort(Comparator.comparingLong(Sample::time));
        var window = samples.subList(Math.max(0, samples.size() - 120), samples.size());
        var valid = window.stream().filter(s -> Double.isFinite(s.number)).toList();
        if (valid.isEmpty()) return null;
        var min = valid.stream().min(Comparator.comparingDouble(Sample::number)).orElseThrow();
        var max = valid.stream().max(Comparator.comparingDouble(Sample::number)).orElseThrow();
        double scale = Math.max(Math.abs(min.number), Math.abs(max.number));
        double start = window.getFirst().time;
        double span = window.getLast().time - start;
        var points = new ArrayList<Point>();
        for (var s : window) {
            int x = span == 0 ? 350 : 100 + (int) Math.round(500 * (s.time - start) / span);
            int y = min.number == max.number ? 90 : 20 + (int) Math.round(140 *
                    (max.number / scale - s.number / scale) / (max.number / scale - min.number / scale));
            points.add(new Point(s.group, x, Double.isFinite(s.number) ? y : -1));
        }
        String text = block.get("text").toString();
        return new ReportTrend((text.isBlank() ? summary.get("label").toString() : text)
                + (samples.size() > 120 ? " · 120/" + samples.size() : ""), points, min.value, max.value);
    }

    void html(StringBuilder out) {
        out.append("<b>").append(escapeHtml(title)).append("</b><svg viewBox='0 0 620 200' width='100%' fill='currentColor' font-size='13'>")
                .append("<path d='M100 20h500M100 90h500M100 160h500' stroke='currentColor' opacity='.16'/>");
        Point prev = null;
        for (Point p : points) {
            if (p.y >= 0) {
                if (prev != null && prev.y >= 0) out.append("<path stroke='currentColor' stroke-width='2' d='M")
                        .append(prev.x).append(" ").append(prev.y).append("L").append(p.x).append(" ").append(p.y).append("'/>");
                out.append("<circle r='3' cx='").append(p.x).append("' cy='").append(p.y).append("'/>");
            }
            prev = p;
        }
        out.append("<text x='92' y='25' text-anchor='end'>").append(escapeHtml(high)).append("</text>")
                .append("<text x='92' y='165' text-anchor='end'>").append(escapeHtml(low)).append("</text>")
                .append("<text x='100' y='188'>").append(escapeHtml(shortGroup(points.getFirst()))).append("</text>")
                .append("<text x='600' y='188' text-anchor='end'>").append(escapeHtml(shortGroup(points.getLast()))).append("</text></svg>");
    }

    private static String shortGroup(Point point) {
        return point.group.substring(0, Math.min(28, point.group.length()));
    }

    void draw(Sheet sheet, int row, int columns, Map<?, ?> block) {
        var image = new BufferedImage(1240, 400, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, 1240, 400);
            g.setColor(new Color(0xDCE6EF));
            for (int y : new int[]{40, 180, 320}) g.drawLine(200, y, 1200, y);
            g.setColor(new Color(0x172D44));
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 26));
            g.drawString(ReportChart.fit(g, high, 180), 4, 50);
            g.drawString(ReportChart.fit(g, low, 180), 4, 330);
            g.drawString(ReportChart.fit(g, points.getFirst().group, 460), 200, 378);
            String last = ReportChart.fit(g, points.getLast().group, 460);
            g.drawString(last, 1200 - g.getFontMetrics().stringWidth(last), 378);
            g.setColor(new Color(switch (block.get("tone").toString()) {
                case "teal" -> 0x08766D;
                case "blue" -> 0x185ABA;
                default -> 0x172D44;
            }));
            g.setStroke(new BasicStroke(4));
            Point prev = null;
            for (var p : points) {
                if (p.y >= 0) {
                    if (prev != null && prev.y >= 0) g.drawLine(prev.x * 2, prev.y * 2, p.x * 2, p.y * 2);
                    g.fillOval(p.x * 2 - 6, p.y * 2 - 6, 12, 12);
                }
                prev = p;
            }
        } finally {
            g.dispose();
        }
        ReportChart.place(sheet, row, columns, image);
    }
}
