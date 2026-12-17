package com.ispf.server.report;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ReportPageTest {
    private final ObjectMapper json = new ObjectMapper();

    private Map<String, String> block(String kind, String text) {
        return Map.of("kind", kind, "text", text, "align", "center", "size", "large", "tone", "teal");
    }

    private String layout(List<?> blocks) {
        return json.writeValueAsString(Map.of("ispfPageV1", blocks, "legacySetting", 1));
    }

    @Test
    void exportsOrderedBlocksIncludingArchivedPagesWithoutInterpretingMarkup() {
        var page = layout(List.of(block("title", ""), block("details", ""), block("note", "<b>After</b>"),
                block("line", ""), block("count", "Records"), block("summary", "")));
        Map<String, Object> input = Map.of("title", "A & B", "columns", List.of(Map.of("field", "id", "label", "Number")),
                "rows", List.of(Map.of("id", 100)), "rowCount", 1,
                "summary", Map.of("groupLabel", "", "label", "Amount", "totalLabel", "Grand total",
                        "total", "5.00", "rows", List.of()));
        var result = ReportPage.attach(json, page, input);
        var archived = json.readValue(json.writeValueAsBytes(result), new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
        String html = new String(ReportTableExport.toHtmlTable(archived), StandardCharsets.UTF_8);
        assertTrue(html.contains("<h1>A &amp; B</h1>"));
        assertTrue(html.contains("<td>100</td>"));
        assertTrue(html.contains("&lt;b&gt;After&lt;/b&gt;"));
        assertTrue(html.contains("Records 1"));
        assertTrue(html.contains("Grand total"));
        assertTrue(html.indexOf("100</td>") < html.indexOf("After"));
        assertTrue(html.indexOf("After") < html.indexOf("Grand total"));
        assertArrayEquals(ReportTableExport.toCsv(input), ReportTableExport.toCsv(result));
    }

    @Test
    void preservesLegacyReportsAndBoundsThePage() {
        assertTrue(ReportPage.read(json, "legacy").isEmpty());
        assertTrue(ReportPage.read(json, "{\"landscape\":true}").isEmpty());
        var table = block("details", "");
        var summary = block("summary", "");
        assertThrows(IllegalArgumentException.class, () -> ReportPage.read(json, layout(List.of(table))));
        assertThrows(IllegalArgumentException.class, () -> ReportPage.read(json, layout(List.of(table, summary, table))));
        assertThrows(IllegalArgumentException.class, () -> ReportPage.read(json, layout(List.of(table, summary, block("note", "x".repeat(2001))))));
        assertThrows(IllegalArgumentException.class, () -> ReportPage.read(json, layout(java.util.Collections.nCopies(25, table))));
        assertThrows(IllegalArgumentException.class, () -> ReportPage.read(json, layout(List.of(table, summary, block("unknown", "")))));
        assertThrows(IllegalArgumentException.class, () -> ReportPage.read(json, layout(List.of(table, summary)).replace("teal", "invalid")));
    }
}
