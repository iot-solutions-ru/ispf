package com.ispf.plugin.sim.twin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Normalized live plant snapshot from object-tree export or tabular MES/ERP read models.
 * Parsing is format-tolerant within supported formats; callers supply mapping rules in {@link LiveStateMapper}.
 */
public final class LiveStateSnapshot {

    public static final String FORMAT_OBJECT_TREE = "ispf-object-tree-snapshot-v1";
    public static final String FORMAT_TABLE = "ispf-table-snapshot-v1";

    private static final Set<String> SUPPORTED_FORMATS = Set.of(FORMAT_OBJECT_TREE, FORMAT_TABLE);

    private final String format;
    private final String capturedAt;
    private final List<ObjectTreeVariable> objectTreeVariables;
    private final String tableName;
    private final List<Map<String, Object>> tableRows;

    private LiveStateSnapshot(
            String format,
            String capturedAt,
            List<ObjectTreeVariable> objectTreeVariables,
            String tableName,
            List<Map<String, Object>> tableRows
    ) {
        this.format = format;
        this.capturedAt = capturedAt != null ? capturedAt : "";
        this.objectTreeVariables = List.copyOf(objectTreeVariables);
        this.tableName = tableName != null ? tableName : "";
        this.tableRows = List.copyOf(tableRows);
    }

    public String format() {
        return format;
    }

    public String capturedAt() {
        return capturedAt;
    }

    public List<ObjectTreeVariable> objectTreeVariables() {
        return objectTreeVariables;
    }

    public String tableName() {
        return tableName;
    }

    public List<Map<String, Object>> tableRows() {
        return tableRows;
    }

    /**
     * Parses a snapshot document. Supported {@code format} values:
     * <ul>
     *   <li>{@value #FORMAT_OBJECT_TREE} — {@code nodes[]} or flat {@code variables[]}</li>
     *   <li>{@value #FORMAT_TABLE} — {@code table}, {@code rows[]}</li>
     * </ul>
     *
     * @throws IllegalArgumentException when {@code format} is present but not supported
     */
    @SuppressWarnings("unchecked")
    public static LiveStateSnapshot fromDocument(Map<String, Object> doc) {
        Objects.requireNonNull(doc, "doc");
        String format = String.valueOf(doc.getOrDefault("format", FORMAT_OBJECT_TREE));
        if (!SUPPORTED_FORMATS.contains(format)) {
            throw new IllegalArgumentException(
                    "unsupported live-state format: " + format
                            + " (expected " + FORMAT_OBJECT_TREE + " or " + FORMAT_TABLE + ")"
            );
        }
        String capturedAt = doc.get("capturedAt") != null ? String.valueOf(doc.get("capturedAt")) : null;

        if (FORMAT_TABLE.equals(format)) {
            String table = String.valueOf(doc.getOrDefault("table", ""));
            List<Map<String, Object>> rows = new ArrayList<>();
            Object rawRows = doc.get("rows");
            if (rawRows instanceof List<?> list) {
                for (Object row : list) {
                    if (row instanceof Map<?, ?> m) {
                        rows.add(new LinkedHashMap<>((Map<String, Object>) m));
                    }
                }
            }
            return new LiveStateSnapshot(format, capturedAt, List.of(), table, rows);
        }

        List<ObjectTreeVariable> vars = new ArrayList<>();
        Object variables = doc.get("variables");
        if (variables instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    vars.add(ObjectTreeVariable.fromMap((Map<String, Object>) m));
                }
            }
        }
        Object nodes = doc.get("nodes");
        if (nodes instanceof List<?> nodeList) {
            for (Object node : nodeList) {
                if (!(node instanceof Map<?, ?> nodeMap)) {
                    continue;
                }
                Object pathRaw = nodeMap.containsKey("path") ? nodeMap.get("path") : nodeMap.get("objectPath");
                String objectPath = pathRaw != null ? String.valueOf(pathRaw) : "";
                Object nodeVars = nodeMap.get("variables");
                if (nodeVars instanceof List<?> vlist) {
                    for (Object item : vlist) {
                        if (item instanceof Map<?, ?> m) {
                            Map<String, Object> vm = (Map<String, Object>) m;
                            Object nameRaw = vm.containsKey("name") ? vm.get("name") : vm.get("variableName");
                            String name = nameRaw != null ? String.valueOf(nameRaw) : "";
                            vars.add(new ObjectTreeVariable(objectPath, name, vm.get("value")));
                        }
                    }
                }
            }
        }
        return new LiveStateSnapshot(format, capturedAt, vars, "", List.of());
    }

    public record ObjectTreeVariable(String objectPath, String variableName, Object value) {

        static ObjectTreeVariable fromMap(Map<String, Object> m) {
            Object pathRaw = m.containsKey("objectPath") ? m.get("objectPath") : m.getOrDefault("path", "");
            Object nameRaw = m.containsKey("variableName") ? m.get("variableName") : m.getOrDefault("name", "");
            String path = pathRaw != null ? String.valueOf(pathRaw) : "";
            String name = nameRaw != null ? String.valueOf(nameRaw) : "";
            return new ObjectTreeVariable(path, name, m.get("value"));
        }

        public Double asDouble() {
            if (value instanceof Number n) {
                return n.doubleValue();
            }
            if (value instanceof String s && !s.isBlank()) {
                try {
                    return Double.parseDouble(s.trim());
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
            return null;
        }
    }
}
