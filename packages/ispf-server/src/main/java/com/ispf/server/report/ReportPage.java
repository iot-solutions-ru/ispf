package com.ispf.server.report;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ReportPage {
    static boolean hasTitle(List<?> blocks) {
        return blocks.stream().anyMatch(raw -> raw instanceof Map<?, ?> b && "title".equals(b.get("kind")));
    }

    private static final Set<String> KINDS = Set.of("title", "note", "count", "line", "chart", "trend", "kpi", "break", "summary", "details");
    private static final Set<String> ALIGN = Set.of("left", "center", "right");
    private static final Set<String> TONES = Set.of("ink", "blue", "teal");
    private static final Set<String> SIZES = Set.of("small", "normal", "large");
    private static final String KEY = "ispfPageV1";

    private ReportPage() {}

    static List<Map<String, String>> read(ObjectMapper mapper, String layout) {
        if (layout == null || !layout.contains(KEY)) return List.of();
        return validate(mapper.readTree(layout));
    }

    static List<Map<String, String>> validate(JsonNode layout) {
        if (layout == null || !layout.has(KEY)) return List.of();
        var page = layout.get(KEY);
        if (!page.isArray() || page.size() > 24) throw new IllegalArgumentException("Expected up to 24 report blocks");
        List<Map<String, String>> blocks = new ArrayList<>();
        int details = 0;
        int summaries = 0;
        int charts = 0;
        int trends = 0;
        for (var item : page) {
            if (!item.isObject() || !item.path("text").isString()) {
                throw new IllegalArgumentException("Expected a report block with plain text");
            }
            String kind = option(item, "kind", KINDS);
            String text = item.get("text").asString();
            if (text.length() > 2000) throw new IllegalArgumentException("Report block exceeds 2000 characters");
            if (kind.equals("details")) details++;
            if (kind.equals("summary")) summaries++;
            var block = new LinkedHashMap<>(Map.of("kind", kind, "text", text, "align", option(item, "align", ALIGN),
                    "tone", option(item, "tone", TONES), "size", option(item, "size", SIZES)));
            if (kind.equals("chart")) {
                if (++charts > 1) throw new IllegalArgumentException("Only one chart per report");
                block.put("limit", option(item, "limit", Set.of("5", "10", "15")));
            }
            if (kind.equals("trend")) {
                if (++trends > 1) throw new IllegalArgumentException("Only one trend per report");
                block.put("axis", option(item, "axis", Set.of("time", "order")));
            }
            if (kind.equals("kpi")) block.put("metric", option(item, "metric", Set.of("total", "rows", "min", "max")));
            if (item.has("condition")) {
                if (!kind.equals("kpi") && !kind.equals("details")) throw new IllegalArgumentException("Invalid highlight target");
                block.put("condition", option(item, "condition", Set.of("above", "below")));
                var threshold = item.path("threshold");
                if (!threshold.isString() || threshold.asString().length() > 40 ||
                        !threshold.asString().matches("-?[0-9]+(?:[.][0-9]+)?")) {
                    throw new IllegalArgumentException("Invalid report threshold");
                }
                block.put("threshold", threshold.asString());
                if (kind.equals("details")) {
                    if (!item.path("field").isString() || item.get("field").asString().isBlank()) {
                        throw new IllegalArgumentException("Missing highlight column");
                    }
                    block.put("field", item.get("field").asString());
                }
            }
            blocks.add(block);
        }
        if (details != 1 || summaries != 1) {
            throw new IllegalArgumentException("Report layout needs one detail table and one summary slot");
        }
        return blocks;
    }

    static void checkFields(List<Map<String, String>> blocks, List<ReportService.ReportColumn> columns) {
        for (var block : blocks) {
            String field = block.get("field");
            if (field != null && columns.stream().noneMatch(column -> field.equals(column.field()))) {
                throw new IllegalArgumentException("Select an existing report column for highlighting: " + field);
            }
        }
    }

    private static String option(JsonNode block, String name, Set<String> choices) {
        var value = block.path(name);
        if (!value.isString() || !choices.contains(value.asString())) {
            throw new IllegalArgumentException("Invalid report block " + name);
        }
        return value.asString();
    }

    static Map<String, Object> attach(ObjectMapper mapper, String layout, Map<String, Object> detail) {
        var blocks = read(mapper, layout);
        if (blocks.isEmpty()) return detail;
        var result = new LinkedHashMap<>(detail);
        result.put("page", blocks);
        return result;
    }
}
