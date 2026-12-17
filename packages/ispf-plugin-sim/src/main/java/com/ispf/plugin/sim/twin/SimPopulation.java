package com.ispf.plugin.sim.twin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Parsed {@code population} section of sim-model-v1: generate agents / resource units from an
 * Object Query {@code from} spec. Stable unit id = object path (ADR-0083).
 */
public final class SimPopulation {

    private final List<Spec> specs;

    private SimPopulation(List<Spec> specs) {
        this.specs = List.copyOf(specs);
    }

    public List<Spec> specs() {
        return specs;
    }

    public boolean isEmpty() {
        return specs.isEmpty();
    }

    @SuppressWarnings("unchecked")
    public static SimPopulation fromDocument(Map<String, Object> document) {
        Objects.requireNonNull(document, "document");
        Object raw = document.get("population");
        if (raw == null) {
            return new SimPopulation(List.of());
        }
        List<Spec> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    out.add(Spec.fromMap((Map<String, Object>) m));
                }
            }
        } else if (raw instanceof Map<?, ?> single) {
            out.add(Spec.fromMap((Map<String, Object>) single));
        }
        return new SimPopulation(out);
    }

    public record Spec(
            String resourceId,
            String agentType,
            Map<String, Object> from,
            String idFrom,
            Map<String, String> attrsFromVariables,
            int capacityPerObject,
            String capacityParam
    ) {
        public Spec {
            if ((resourceId == null || resourceId.isBlank())
                    && (agentType == null || agentType.isBlank())) {
                throw new IllegalArgumentException("population requires resourceId or agentType");
            }
            Objects.requireNonNull(from, "from");
            if (!from.containsKey("sourcePathPattern")
                    || String.valueOf(from.get("sourcePathPattern")).isBlank()) {
                throw new IllegalArgumentException("population.from.sourcePathPattern required");
            }
            idFrom = idFrom == null || idFrom.isBlank() ? "objectPath" : idFrom;
            attrsFromVariables = attrsFromVariables == null ? Map.of() : Map.copyOf(attrsFromVariables);
            if (capacityPerObject < 1) {
                capacityPerObject = 1;
            }
            from = Map.copyOf(from);
        }

        @SuppressWarnings("unchecked")
        static Spec fromMap(Map<String, Object> m) {
            String resourceId = m.get("resourceId") != null ? String.valueOf(m.get("resourceId")) : null;
            String agentType = m.get("agentType") != null ? String.valueOf(m.get("agentType")) : null;
            if (!(m.get("from") instanceof Map<?, ?> fromRaw)) {
                throw new IllegalArgumentException("population.from Object Query spec required");
            }
            Map<String, Object> from = new LinkedHashMap<>((Map<String, Object>) fromRaw);
            String idFrom = m.get("idFrom") != null ? String.valueOf(m.get("idFrom")) : "objectPath";
            Map<String, String> attrs = new LinkedHashMap<>();
            if (m.get("attrsFromVariables") instanceof Map<?, ?> am) {
                am.forEach((k, v) -> {
                    if (k != null && v != null) {
                        attrs.put(String.valueOf(k), String.valueOf(v));
                    }
                });
            }
            int cap = m.get("capacityPerObject") instanceof Number n ? Math.max(1, n.intValue()) : 1;
            String capacityParam = m.get("capacityParam") != null ? String.valueOf(m.get("capacityParam")) : null;
            return new Spec(resourceId, agentType, from, idFrom, attrs, cap, capacityParam);
        }
    }
}
