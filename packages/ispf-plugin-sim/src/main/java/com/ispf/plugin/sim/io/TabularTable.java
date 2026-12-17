package com.ispf.plugin.sim.io;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
        List<String> nextErrors = new ArrayList<>(errors);
        nextErrors.addAll(duplicateColumnErrors(nextCols));
        List<Map<String, String>> nextRows = new ArrayList<>(rows.size());
        for (Map<String, String> row : rows) {
            Map<String, String> copy = new LinkedHashMap<>();
            for (var entry : row.entrySet()) {
                String key = sourceToCanonical.getOrDefault(entry.getKey(), entry.getKey());
                copy.put(key, entry.getValue());
            }
            nextRows.add(copy);
        }
        return new TabularTable(name, nextCols, nextRows, nextErrors);
    }

    /** Names that occur more than once. Callers keep the row map but surface the collision. */
    public static List<String> duplicateColumnErrors(List<String> columns) {
        if (columns == null || columns.isEmpty()) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        List<String> errors = new ArrayList<>();
        for (String column : columns) {
            if (column != null && !seen.add(column)) {
                errors.add("duplicate column '" + column + "'");
            }
        }
        return errors;
    }
}
