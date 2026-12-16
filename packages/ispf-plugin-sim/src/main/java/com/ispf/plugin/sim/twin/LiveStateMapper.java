package com.ispf.plugin.sim.twin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Maps {@link LiveStateSnapshot} readings into simulation run inputs ({@code params} + store {@code initState}).
 */
public final class LiveStateMapper {

    public static final String DEFAULT_INIT_TARGET_SUFFIX = ".tons";

    private final List<ParameterBinding> parameters;
    private final List<InitStoreBinding> initStores;
    /** Suffix appended to storeId for {@link #initMapRows} (default {@code .tons}). */
    private final String initTargetSuffix;

    public LiveStateMapper(List<ParameterBinding> parameters, List<InitStoreBinding> initStores) {
        this(parameters, initStores, DEFAULT_INIT_TARGET_SUFFIX);
    }

    public LiveStateMapper(
            List<ParameterBinding> parameters,
            List<InitStoreBinding> initStores,
            String initTargetSuffix
    ) {
        this.parameters = List.copyOf(parameters);
        this.initStores = List.copyOf(initStores);
        this.initTargetSuffix = normalizeSuffix(initTargetSuffix);
    }

    public List<ParameterBinding> parameters() {
        return parameters;
    }

    public List<InitStoreBinding> initStores() {
        return initStores;
    }

    public String initTargetSuffix() {
        return initTargetSuffix;
    }

    @SuppressWarnings("unchecked")
    public static LiveStateMapper fromDocument(Map<String, Object> doc) {
        Objects.requireNonNull(doc, "doc");
        List<ParameterBinding> params = new ArrayList<>();
        Object p = doc.get("parameters");
        if (p instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    params.add(ParameterBinding.parse((Map<String, Object>) m));
                }
            }
        }
        List<InitStoreBinding> inits = new ArrayList<>();
        Object i = doc.get("initStores");
        if (i instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    inits.add(InitStoreBinding.parse((Map<String, Object>) m));
                }
            }
        }
        String suffix = DEFAULT_INIT_TARGET_SUFFIX;
        Object rawSuffix = doc.containsKey("initTargetSuffix")
                ? doc.get("initTargetSuffix")
                : doc.get("initTarget");
        if (rawSuffix != null) {
            suffix = String.valueOf(rawSuffix).trim();
            if (suffix.isEmpty() || "null".equals(suffix)) {
                throw new IllegalArgumentException("initTargetSuffix must be non-blank");
            }
        }
        return new LiveStateMapper(params, inits, suffix);
    }

    /** Produces merged run inputs for {@link com.ispf.plugin.sim.engine.Replication#run}. */
    public LiveStateRunInputs map(LiveStateSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        Map<String, Double> params = new LinkedHashMap<>();
        Map<String, Object> initState = new LinkedHashMap<>();

        for (ParameterBinding binding : parameters) {
            Double v = binding.resolve(snapshot);
            if (v != null) {
                params.put(binding.paramName(), v);
            }
        }
        for (InitStoreBinding binding : initStores) {
            Double v = binding.resolve(snapshot);
            if (v != null) {
                initState.put(binding.storeId(), v);
            }
        }
        return new LiveStateRunInputs(Map.copyOf(params), Map.copyOf(initState));
    }

    /**
     * Builds {@code sim-model-v1} {@code init.map} rows for model compilation overlays.
     * Target = {@code storeId + effectiveSuffix} where effectiveSuffix is per-binding override
     * or the mapper {@link #initTargetSuffix()} (default {@code .tons}).
     */
    public List<Map<String, Object>> initMapRows(LiveStateSnapshot snapshot) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (InitStoreBinding binding : initStores) {
            Double v = binding.resolve(snapshot);
            if (v == null) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("target", binding.initMapTarget(initTargetSuffix));
            row.put("value", v);
            rows.add(row);
        }
        return List.copyOf(rows);
    }

    /**
     * Reports how many mapping bindings resolved against the snapshot.
     * {@code coveragePct} = 100 * bound / total (0 when no bindings).
     */
    public CompletenessReport completeness(LiveStateSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        List<String> bound = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (ParameterBinding binding : parameters) {
            String label = "param:" + binding.paramName();
            if (binding.resolve(snapshot) != null) {
                bound.add(label);
            } else {
                missing.add(label);
            }
        }
        for (InitStoreBinding binding : initStores) {
            String label = "store:" + binding.storeId();
            if (binding.resolve(snapshot) != null) {
                bound.add(label);
            } else {
                missing.add(label);
            }
        }
        int total = bound.size() + missing.size();
        double coveragePct = total == 0 ? 0.0 : (100.0 * bound.size() / total);
        return new CompletenessReport(coveragePct, List.copyOf(missing), List.copyOf(bound), total);
    }

    public record CompletenessReport(
            double coveragePct,
            List<String> missing,
            List<String> bound,
            int totalBindings
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("coveragePct", coveragePct);
            out.put("missing", missing);
            out.put("bound", bound);
            out.put("totalBindings", totalBindings);
            return Map.copyOf(out);
        }
    }

    public record LiveStateRunInputs(Map<String, Double> params, Map<String, Object> initState) {
    }

    public sealed interface SourceBinding permits ObjectVariableSource, TableColumnSource {

        Double resolve(LiveStateSnapshot snapshot);

        @SuppressWarnings("unchecked")
        static SourceBinding parse(Map<String, Object> from) {
            String kind = String.valueOf(from.getOrDefault("kind", "variable"));
            if ("table".equals(kind)) {
                return TableColumnSource.parse(from);
            }
            return ObjectVariableSource.parse(from);
        }
    }

    public record ObjectVariableSource(String objectPath, String variableName) implements SourceBinding {

        static ObjectVariableSource parse(Map<String, Object> from) {
            Object pathRaw = from.containsKey("objectPath") ? from.get("objectPath") : from.get("path");
            Object nameRaw = from.containsKey("variableName") ? from.get("variableName") : from.get("name");
            return new ObjectVariableSource(
                    requireText(pathRaw, "objectPath"),
                    requireText(nameRaw, "variableName")
            );
        }

        @Override
        public Double resolve(LiveStateSnapshot snapshot) {
            for (LiveStateSnapshot.ObjectTreeVariable v : snapshot.objectTreeVariables()) {
                if (v.objectPath().equals(objectPath) && v.variableName().equals(variableName)) {
                    return v.asDouble();
                }
            }
            return null;
        }
    }

    public record TableColumnSource(String table, String matchColumn, String matchValue, String valueColumn)
            implements SourceBinding {

        static TableColumnSource parse(Map<String, Object> from) {
            return new TableColumnSource(
                    requireText(from.get("table"), "table"),
                    requireText(from.get("matchColumn"), "matchColumn"),
                    requireText(from.get("matchValue"), "matchValue"),
                    requireText(from.get("valueColumn"), "valueColumn")
            );
        }

        @Override
        public Double resolve(LiveStateSnapshot snapshot) {
            if (!table.equals(snapshot.tableName())) {
                return null;
            }
            for (Map<String, Object> row : snapshot.tableRows()) {
                Object key = row.get(matchColumn);
                if (key != null && String.valueOf(key).equals(matchValue)) {
                    Object raw = row.get(valueColumn);
                    if (raw instanceof Number n) {
                        return n.doubleValue();
                    }
                    if (raw instanceof String s && !s.isBlank()) {
                        try {
                            return Double.parseDouble(s.trim());
                        } catch (NumberFormatException ignored) {
                            return null;
                        }
                    }
                }
            }
            return null;
        }
    }

    public record ParameterBinding(String paramName, SourceBinding source) {

        static ParameterBinding parse(Map<String, Object> doc) {
            Object paramRaw = doc.containsKey("toParam") ? doc.get("toParam") : doc.get("param");
            String param = requireText(paramRaw, "toParam");
            Map<String, Object> from;
            if (doc.get("from") instanceof Map<?, ?> nested) {
                from = new LinkedHashMap<>((Map<String, Object>) nested);
            } else {
                from = new LinkedHashMap<>(doc);
            }
            return new ParameterBinding(param, SourceBinding.parse(from));
        }

        Double resolve(LiveStateSnapshot snapshot) {
            return source.resolve(snapshot);
        }
    }

    public record InitStoreBinding(String storeId, SourceBinding source, String targetSuffix) {

        public InitStoreBinding(String storeId, SourceBinding source) {
            this(storeId, source, null);
        }

        static InitStoreBinding parse(Map<String, Object> doc) {
            Object storeRaw = doc.containsKey("storeId") ? doc.get("storeId") : doc.get("toStore");
            String storeId = requireText(storeRaw, "storeId");
            String suffix = null;
            Object rawSuffix = doc.get("targetSuffix");
            if (rawSuffix != null) {
                suffix = String.valueOf(rawSuffix).trim();
                if (suffix.isEmpty() || "null".equals(suffix)) {
                    throw new IllegalArgumentException("targetSuffix must be non-blank");
                }
            }
            Map<String, Object> from;
            if (doc.get("from") instanceof Map<?, ?> nested) {
                from = new LinkedHashMap<>((Map<String, Object>) nested);
            } else {
                from = new LinkedHashMap<>(doc);
            }
            return new InitStoreBinding(storeId, SourceBinding.parse(from), suffix);
        }

        Double resolve(LiveStateSnapshot snapshot) {
            return source.resolve(snapshot);
        }

        String initMapTarget(String mapperDefaultSuffix) {
            String suffix = targetSuffix != null ? targetSuffix : mapperDefaultSuffix;
            return storeId + normalizeSuffix(suffix);
        }
    }

    static String requireText(Object raw, String fieldName) {
        if (raw == null) {
            throw new IllegalArgumentException(fieldName + " required");
        }
        String s = String.valueOf(raw).trim();
        if (s.isEmpty() || "null".equals(s)) {
            throw new IllegalArgumentException(fieldName + " must be non-blank");
        }
        return s;
    }

    static String normalizeSuffix(String suffix) {
        if (suffix == null || suffix.isBlank()) {
            return DEFAULT_INIT_TARGET_SUFFIX;
        }
        String s = suffix.trim();
        if (!s.startsWith(".")) {
            s = "." + s;
        }
        return s;
    }
}
