package com.ispf.plugin.sim.twin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Parsed {@code bindings} section of sim-model-v1: resolve run params / init state from
 * PlatformRef, Object Query aggregates, or historian aggregates (ADR-0083).
 */
public final class SimBindings {

    private final List<Binding> bindings;

    private SimBindings(List<Binding> bindings) {
        this.bindings = List.copyOf(bindings);
    }

    public List<Binding> bindings() {
        return bindings;
    }

    public boolean isEmpty() {
        return bindings.isEmpty();
    }

    @SuppressWarnings("unchecked")
    public static SimBindings fromDocument(Map<String, Object> document) {
        Objects.requireNonNull(document, "document");
        Object raw = document.get("bindings");
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return new SimBindings(List.of());
        }
        List<Binding> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) {
                out.add(Binding.fromMap((Map<String, Object>) m));
            }
        }
        return new SimBindings(out);
    }

    public record Binding(String toParam, String toInit, Source source) {
        public Binding {
            if ((toParam == null || toParam.isBlank()) && (toInit == null || toInit.isBlank())) {
                throw new IllegalArgumentException("bindings entry requires toParam or toInit");
            }
            Objects.requireNonNull(source, "source");
        }

        static Binding fromMap(Map<String, Object> m) {
            String toParam = m.get("toParam") != null ? String.valueOf(m.get("toParam")) : null;
            String toInit = m.get("toInit") != null ? String.valueOf(m.get("toInit")) : null;
            if (toParam != null && toParam.isBlank()) {
                toParam = null;
            }
            if (toInit != null && toInit.isBlank()) {
                toInit = null;
            }
            Object from = m.get("from");
            return new Binding(toParam, toInit, Source.from(from));
        }
    }

    public sealed interface Source permits PlatformRefSource, QueryAggregateSource, HistoryAggregateSource {
        @SuppressWarnings("unchecked")
        static Source from(Object raw) {
            if (raw instanceof String ref && !ref.isBlank()) {
                return new PlatformRefSource(ref.trim());
            }
            if (!(raw instanceof Map<?, ?>)) {
                throw new IllegalArgumentException("bindings.from must be a PlatformRef string or object");
            }
            Map<String, Object> m = (Map<String, Object>) raw;
            String kind = m.get("kind") != null ? String.valueOf(m.get("kind")) : "platformRef";
            return switch (kind) {
                case "platformRef", "ref" -> {
                    Object ref = m.containsKey("ref") ? m.get("ref") : m.get("platformRef");
                    if (ref == null || String.valueOf(ref).isBlank()) {
                        throw new IllegalArgumentException("platformRef source requires ref");
                    }
                    yield new PlatformRefSource(String.valueOf(ref));
                }
                case "queryAggregate", "oqAggregate" -> new QueryAggregateSource(
                        m.get("from") instanceof Map<?, ?> f ? (Map<String, Object>) f : Map.copyOf(m),
                        m.get("aggregate") != null ? String.valueOf(m.get("aggregate")) : "count",
                        m.get("field") != null ? String.valueOf(m.get("field")) : null
                );
                case "historyAggregate" -> new HistoryAggregateSource(
                        required(m, "objectPath"),
                        required(m, "variableName"),
                        m.get("fieldName") != null ? String.valueOf(m.get("fieldName")) : "value",
                        m.get("aggregate") != null ? String.valueOf(m.get("aggregate")) : "avg",
                        m.get("from") != null ? String.valueOf(m.get("from")) : null,
                        m.get("to") != null ? String.valueOf(m.get("to")) : null
                );
                default -> throw new IllegalArgumentException("unsupported bindings.from.kind: " + kind);
            };
        }

        private static String required(Map<String, Object> m, String key) {
            Object v = m.get(key);
            if (v == null || String.valueOf(v).isBlank()) {
                throw new IllegalArgumentException("bindings.from requires " + key);
            }
            return String.valueOf(v);
        }
    }

    public record PlatformRefSource(String ref) implements Source {
    }

    public record QueryAggregateSource(Map<String, Object> fromSpec, String aggregate, String field)
            implements Source {
        public QueryAggregateSource {
            fromSpec = fromSpec == null ? Map.of() : Map.copyOf(fromSpec);
            aggregate = aggregate == null || aggregate.isBlank() ? "count" : aggregate;
        }
    }

    public record HistoryAggregateSource(
            String objectPath,
            String variableName,
            String fieldName,
            String aggregate,
            String from,
            String to
    ) implements Source {
    }

    public Map<String, Object> toDocumentFragment() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Binding b : bindings) {
            Map<String, Object> row = new LinkedHashMap<>();
            if (b.toParam() != null) {
                row.put("toParam", b.toParam());
            }
            if (b.toInit() != null) {
                row.put("toInit", b.toInit());
            }
            row.put("from", sourceToMap(b.source()));
            rows.add(row);
        }
        return Map.of("bindings", rows);
    }

    private static Object sourceToMap(Source source) {
        if (source instanceof PlatformRefSource ref) {
            return ref.ref();
        }
        if (source instanceof QueryAggregateSource q) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", "queryAggregate");
            m.put("aggregate", q.aggregate());
            if (q.field() != null) {
                m.put("field", q.field());
            }
            m.putAll(q.fromSpec());
            return m;
        }
        if (source instanceof HistoryAggregateSource h) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", "historyAggregate");
            m.put("objectPath", h.objectPath());
            m.put("variableName", h.variableName());
            m.put("fieldName", h.fieldName());
            m.put("aggregate", h.aggregate());
            if (h.from() != null) {
                m.put("from", h.from());
            }
            if (h.to() != null) {
                m.put("to", h.to());
            }
            return m;
        }
        return Map.of();
    }
}
