package com.ispf.server.report;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Presentation only. Raw detail rows remain available to CSV, Band1 and API consumers. */
final class ReportSummary {
    private ReportSummary() {}

    record Rule(String group, String field, String operation, int decimals, String label, String totalLabel) {}

    static Rule rule(ObjectMapper mapper, ReportService.ReportView report) {
        String layout = report.layout();
        if (layout == null || !layout.contains("ispfSummaryV1")) return null;
        return validate(mapper, mapper.readTree(layout), report.columns());
    }

    static Rule validate(ObjectMapper mapper, JsonNode layout, List<ReportService.ReportColumn> columns) {
        if (layout == null) return null;
        var node = layout.get("ispfSummaryV1");
        if (node == null) return null;
        if (!node.isObject() || !node.path("decimals").isIntegralNumber()) {
            throw new IllegalArgumentException("Invalid report summary settings");
        }
        Rule rule;
        try {
            rule = mapper.treeToValue(node, Rule.class);
        } catch (tools.jackson.core.JacksonException ex) {
            throw new IllegalArgumentException("Invalid report summary settings", ex);
        }
        if (rule == null || rule.operation() == null ||
                !Set.of("sum", "avg", "min", "max", "count").contains(rule.operation())
                || rule.decimals() < 0 || rule.decimals() > 6 || rule.label() == null || rule.label().isBlank()
                || rule.totalLabel() == null || rule.totalLabel().isBlank() || rule.group() == null) {
            throw new IllegalArgumentException("Invalid report summary settings");
        }
        var fields = columns.stream().map(ReportService.ReportColumn::field).toList();
        if ((!rule.group().isEmpty() && !fields.contains(rule.group()))
                || (!"count".equals(rule.operation()) && (rule.field() == null || !fields.contains(rule.field())))) {
            throw new IllegalArgumentException("Select an existing report column for the summary");
        }
        return rule;
    }

    static Map<String, Object> present(ObjectMapper mapper, ReportService.ReportView report,
                                       List<Map<String, Object>> rows, Map<String, Object> detail) {
        Rule rule = rule(mapper, report);
        var page = ReportPage.attach(mapper, report.layout(), detail);
        if (rule == null) return page;
        var groups = new LinkedHashMap<Object, Aggregate>();
        var total = new Aggregate();
        String groupKey = rule.group().toLowerCase(java.util.Locale.ROOT);
        String measureKey = "count".equals(rule.operation()) ? "" : rule.field().toLowerCase(java.util.Locale.ROOT);
        for (var row : rows) {
            BigDecimal number = "count".equals(rule.operation()) ? BigDecimal.ONE : numeric(row, measureKey);
            total.add(number, rule.operation());
            if (!rule.group().isEmpty()) {
                if (!row.containsKey(groupKey)) throw new IllegalArgumentException("Missing group field: " + rule.group());
                Object key = row.get(groupKey);
                if (key instanceof Number n) {
                    if ((n instanceof Float || n instanceof Double) && !Double.isFinite(n.doubleValue())) {
                        // Canonicalize Float/Double NaN and infinities without merging them with text labels.
                        key = n.doubleValue();
                    } else {
                        key = new BigDecimal(n.toString()).stripTrailingZeros();
                    }
                }
                groups.computeIfAbsent(key, ignored -> new Aggregate()).add(number, rule.operation());
            }
        }
        String groupLabel = report.columns().stream().filter(c -> c.field().equals(rule.group()))
                .map(ReportService.ReportColumn::label).findFirst().orElse("");
        List<Map<String, String>> lines = new ArrayList<>();
        groups.forEach((key, group) -> lines.add(Map.of("group", key == null ? "—" :
                key instanceof BigDecimal decimal ? decimal.toPlainString() : key.toString(),
                "value", group.format(rule))));
        var result = new LinkedHashMap<>(page);
        result.put("summary", Map.of("groupLabel", groupLabel, "label", rule.label(), "rows", lines,
                "totalLabel", rule.totalLabel(), "total", total.format(rule), "decimals",
                "count".equals(rule.operation()) ? 0 : rule.decimals()));
        return result;
    }

    private static BigDecimal numeric(Map<String, Object> row, String field) {
        if (!row.containsKey(field)) throw new IllegalArgumentException("Missing summary field: " + field);
        Object value = row.get(field);
        if (value == null) return null;
        if (value instanceof Number n) {
            try {
                return new BigDecimal(n.toString());
            } catch (NumberFormatException ignored) {
                // Infinity and NaN have no decimal aggregate.
            }
        }
        throw new IllegalArgumentException("Expected numeric values for summary field: " + field);
    }

    private static final class Aggregate {
        private BigDecimal value;
        private int count;

        void add(BigDecimal n, String op) {
            if (n == null) return;
            count++;
            value = value == null ? n : switch (op) {
                case "min" -> value.min(n);
                case "max" -> value.max(n);
                default -> value.add(n);
            };
        }

        String format(Rule rule) {
            if ("count".equals(rule.operation())) return Integer.toString(count);
            if (value == null) return "—";
            return ("avg".equals(rule.operation())
                    ? value.divide(BigDecimal.valueOf(count), rule.decimals(), RoundingMode.HALF_UP)
                    : value.setScale(rule.decimals(), RoundingMode.HALF_UP)).toPlainString();
        }
    }
}
