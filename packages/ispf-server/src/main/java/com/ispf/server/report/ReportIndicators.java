package com.ispf.server.report;

import java.math.BigDecimal;
import java.util.Map;
import java.util.regex.Pattern;

import static com.ispf.server.report.ReportTableExport.rows;

final class ReportIndicators {
    private static final Pattern DECIMAL = Pattern.compile("[+-]?[0-9]+(?:[.][0-9]+)?(?:[Ee][+-]?[0-9]+)?");
    private ReportIndicators() {}

    static boolean highlight(Map<?, ?> block, Object field, Object value) {
        if (!block.containsKey("condition") || (field != null && !field.equals(block.get("field")))) return false;
        if (!(value instanceof Number) && !(value instanceof String text && DECIMAL.matcher(text).matches())) return false;
        try {
            double number = Double.parseDouble(value.toString());
            double threshold = Double.parseDouble(block.get("threshold").toString());
            return Double.isFinite(number) && ("above".equals(block.get("condition")) ? number > threshold : number < threshold);
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    record Card(String label, String value, boolean alert) {}

    static Card card(Map<?, ?> block, Map<String, Object> result) {
        String label = block.get("text").toString();
        String metric = block.get("metric").toString();
        String value;
        if ("rows".equals(metric)) {
            value = Integer.toString(rows(result).size());
        } else if (result.get("summary") instanceof Map<?, ?> summary) {
            if (label.isBlank()) label = summary.get("label").toString();
            if ("total".equals(metric)) {
                value = summary.get("total").toString();
            } else {
                BigDecimal best = null;
                for (var row : rows(summary)) {
                    String text = row.get("value").toString();
                    if ("—".equals(text)) continue;
                    var n = new BigDecimal(text);
                    best = best == null ? n : "min".equals(metric) ? best.min(n) : best.max(n);
                }
                value = best == null ? "—" : best.toPlainString();
            }
        } else {
            return null;
        }
        return new Card(label, value, highlight(block, null, value));
    }
}
