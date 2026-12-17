package com.ispf.plugin.sim.io;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Rectangular table read from CSV or XLSX. Cell values are strings; callers coerce types. */
public record TabularTable(
        String name,
        List<String> columns,
        List<Map<String, String>> rows,
        List<String> errors
) {
    public TabularTable {
        columns = columns == null ? List.of() : List.copyOf(columns);
        rows = rows == null ? List.of() : List.copyOf(rows);
        errors = errors == null ? List.of() : List.copyOf(errors);
        name = name == null ? "" : name;
    }

    public static TabularTable empty(String name, String error) {
        return new TabularTable(name, List.of(), List.of(), error == null ? List.of() : List.of(error));
    }

    /**
     * Renames columns using a caller-supplied map ({@code sourceHeader -> canonicalName}).
     * Unlisted columns keep their header. This does not interpret any industry schema.
     */
    public TabularTable rename(Map<String, String> sourceToCanonical) {
        if (sourceToCanonical == null || sourceToCanonical.isEmpty()) {
            return this;
        }
        List<String> nextCols = new ArrayList<>(columns.size());
        for (String column : columns) {
            nextCols.add(sourceToCanonical.getOrDefault(column, column));
        }
        List<Map<String, String>> nextRows = new ArrayList<>(rows.size());
        for (Map<String, String> row : rows) {
            Map<String, String> copy = new LinkedHashMap<>();
            for (var entry : row.entrySet()) {
                copy.put(sourceToCanonical.getOrDefault(entry.getKey(), entry.getKey()), entry.getValue());
            }
            nextRows.add(copy);
        }
        return new TabularTable(name, nextCols, nextRows, errors);
    }
}
