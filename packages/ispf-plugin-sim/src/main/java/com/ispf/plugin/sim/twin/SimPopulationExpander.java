package com.ispf.plugin.sim.twin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Expands a sim-model-v1 document using matched population units (object paths + attrs).
 * Sets resource pool capacities from unit counts; records {@code outputs.treeUnits}.
 */
public final class SimPopulationExpander {

    private SimPopulationExpander() {
    }

    public record MatchedUnit(String objectPath, String objectType, String templateId, Map<String, Object> attrs) {
        public MatchedUnit {
            Objects.requireNonNull(objectPath, "objectPath");
            objectType = objectType == null ? "" : objectType;
            templateId = templateId == null ? "" : templateId;
            attrs = attrs == null ? Map.of() : Map.copyOf(attrs);
        }
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> expand(Map<String, Object> document, List<MatchedUnit> allMatched) {
        Objects.requireNonNull(document, "document");
        List<MatchedUnit> units = allMatched == null ? List.of() : List.copyOf(allMatched);
        Map<String, Object> out = deepCopyMap(document);
        SimPopulation population = SimPopulation.fromDocument(out);
        if (population.isEmpty()) {
            return out;
        }
        Map<String, Object> treeUnitsMeta = new LinkedHashMap<>();
        if (out.get("resources") instanceof List<?> resources) {
            List<Object> next = new ArrayList<>();
            for (Object item : resources) {
                if (!(item instanceof Map<?, ?>)) {
                    next.add(item);
                    continue;
                }
                Map<String, Object> res = deepCopyMap((Map<String, Object>) item);
                String resourceId = String.valueOf(res.getOrDefault("id", ""));
                SimPopulation.Spec spec = population.specs().stream()
                        .filter(s -> resourceId.equals(s.resourceId()))
                        .findFirst()
                        .orElse(null);
                if (spec != null) {
                    List<MatchedUnit> matched = filterForSpec(units, spec);
                    int capacity = matched.size() * spec.capacityPerObject();
                    if (spec.capacityParam() != null && !spec.capacityParam().isBlank()) {
                        ensureParamDefault(out, spec.capacityParam(), capacity);
                        res.put("capacity", "param." + spec.capacityParam());
                    } else {
                        res.put("capacity", capacity);
                    }
                    res.put("treeUnitCount", matched.size());
                    treeUnitsMeta.put(resourceId, unitRows(matched, spec));
                }
                next.add(res);
            }
            out.put("resources", next);
        }
        Map<String, Object> agentPop = new LinkedHashMap<>();
        for (SimPopulation.Spec spec : population.specs()) {
            if (spec.agentType() == null || spec.agentType().isBlank()) {
                continue;
            }
            List<MatchedUnit> matched = filterForSpec(units, spec);
            agentPop.put(spec.agentType(), unitRows(matched, spec));
        }
        if (!agentPop.isEmpty()) {
            treeUnitsMeta.put("agents", agentPop);
        }
        Map<String, Object> outputs = out.get("outputs") instanceof Map<?, ?> o
                ? deepCopyMap((Map<String, Object>) o)
                : new LinkedHashMap<>();
        outputs.put("treeUnits", treeUnitsMeta);
        out.put("outputs", outputs);
        return out;
    }

    private static List<MatchedUnit> filterForSpec(List<MatchedUnit> units, SimPopulation.Spec spec) {
        // Units are already resolved per-spec by the server; optional soft template filter only.
        String templateId = spec.from().get("templateId") != null
                ? String.valueOf(spec.from().get("templateId"))
                : null;
        List<MatchedUnit> out = new ArrayList<>();
        for (MatchedUnit u : units) {
            if (templateId != null && !templateId.isBlank() && !templateId.equals(u.templateId())) {
                continue;
            }
            out.add(u);
        }
        out.sort((a, b) -> a.objectPath().compareTo(b.objectPath()));
        return out.isEmpty() ? List.copyOf(units) : out;
    }

    private static List<Map<String, Object>> unitRows(List<MatchedUnit> matched, SimPopulation.Spec spec) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (MatchedUnit u : matched) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("objectPath", u.objectPath());
            row.put("unitId", unitId(u.objectPath(), spec.idFrom()));
            row.put("objectType", u.objectType());
            row.put("templateId", u.templateId());
            Map<String, Object> attrs = new LinkedHashMap<>(u.attrs());
            spec.attrsFromVariables().forEach((attr, varName) -> {
                if (u.attrs().containsKey(varName)) {
                    attrs.put(attr, u.attrs().get(varName));
                }
            });
            row.put("attrs", attrs);
            rows.add(row);
        }
        return rows;
    }

    private static String unitId(String objectPath, String mode) {
        if ("lastSegment".equals(mode)) {
            int dot = objectPath.lastIndexOf('.');
            return dot < 0 ? objectPath : objectPath.substring(dot + 1);
        }
        return objectPath;
    }

    @SuppressWarnings("unchecked")
    private static void ensureParamDefault(Map<String, Object> doc, String paramName, int value) {
        Object raw = doc.get("parameters");
        if (raw instanceof List<?> list) {
            List<Object> next = new ArrayList<>();
            boolean found = false;
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    Map<String, Object> row = deepCopyMap((Map<String, Object>) m);
                    if (paramName.equals(String.valueOf(row.get("name")))) {
                        row.put("default", value);
                        found = true;
                    }
                    next.add(row);
                } else {
                    next.add(item);
                }
            }
            if (!found) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", paramName);
                row.put("type", "int");
                row.put("default", value);
                row.put("source", "SYNTHETIC");
                next.add(row);
            }
            doc.put("parameters", next);
            return;
        }
        Map<String, Object> params = raw instanceof Map<?, ?> m
                ? deepCopyMap((Map<String, Object>) m)
                : new LinkedHashMap<>();
        params.put(paramName, value);
        doc.put("parameters", params);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepCopyMap(Map<String, Object> in) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : in.entrySet()) {
            Object v = e.getValue();
            if (v instanceof Map<?, ?> m) {
                out.put(e.getKey(), deepCopyMap((Map<String, Object>) m));
            } else if (v instanceof List<?> list) {
                List<Object> copy = new ArrayList<>(list.size());
                for (Object item : list) {
                    if (item instanceof Map<?, ?> m) {
                        copy.add(deepCopyMap((Map<String, Object>) m));
                    } else {
                        copy.add(item);
                    }
                }
                out.put(e.getKey(), copy);
            } else {
                out.put(e.getKey(), v);
            }
        }
        return out;
    }
}
