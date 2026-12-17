package com.ispf.plugin.sim.io;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** RFC-style CSV (commas, quotes, escaped quotes). A semicolon header selects ';' when there is no comma. */
public final class CsvTabularSource implements TabularSource {

    public static final String ID = "csv";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public TabularTable read(InputStream in, String sheet) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(line);
            }
        }
        return parse(sb.toString());
    }

    public static TabularTable parse(String text) {
        if (text == null || text.isBlank()) {
            return TabularTable.empty("csv", "empty csv");
        }
        String body = text.charAt(0) == '\uFEFF' ? text.substring(1) : text;
        char delimiter = detectDelimiter(body);
        List<List<String>> grid = split(body, delimiter);
        if (grid.isEmpty()) {
            return TabularTable.empty("csv", "empty csv");
        }
        List<String> columns = new ArrayList<>(grid.getFirst());
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i) == null || columns.get(i).isBlank()) {
                columns.set(i, "col" + (i + 1));
            }
        }
        List<Map<String, String>> rows = new ArrayList<>();
        List<String> errors = new ArrayList<>(TabularTable.duplicateColumnErrors(columns));
        for (int r = 1; r < grid.size(); r++) {
            List<String> cells = grid.get(r);
            boolean blank = true;
            for (String cell : cells) {
                if (cell != null && !cell.isBlank()) {
                    blank = false;
                    break;
                }
            }
            if (blank) {
                continue;
            }
            if (cells.size() != columns.size()) {
                errors.add("row " + (r + 1) + " has " + cells.size() + " cells, header has " + columns.size());
            }
            Map<String, String> row = new LinkedHashMap<>();
            for (int c = 0; c < columns.size(); c++) {
                row.put(columns.get(c), c < cells.size() ? cells.get(c) : "");
            }
            rows.add(row);
        }
        return new TabularTable("csv", columns, rows, errors);
    }

    private static char detectDelimiter(String text) {
        String first = text;
        int nl = text.indexOf('\n');
        if (nl >= 0) {
            first = text.substring(0, nl);
        }
        if (first.indexOf(',') < 0 && first.indexOf(';') >= 0) {
            return ';';
        }
        return ',';
    }

    static List<List<String>> split(String text, char delimiter) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(ch);
                }
                continue;
            }
            if (ch == '"') {
                quoted = true;
            } else if (ch == delimiter) {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else {
                cell.append(ch);
            }
        }
        if (quoted) {
            row.add(cell.toString());
            rows.add(row);
        } else if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        return rows;
    }
}
