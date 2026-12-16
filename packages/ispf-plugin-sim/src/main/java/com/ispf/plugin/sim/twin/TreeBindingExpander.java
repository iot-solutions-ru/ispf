package com.ispf.plugin.sim.twin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Expands a {@code sim-model-v1} document using matched object-tree twin units:
 * sets resource pool capacities from unit counts and records per-unit metadata
 * ({@code treeUnits}) for KPI / write-back. Does not change models without {@code treeBindings}.
 */
public final class TreeBindingExpander {

    private TreeBindingExpander() {
    }

    /**
     * @param matchedUnits object paths (and attrs) already ACL-filtered by the server adapter
     * @return deep-copied document with capacities / agent population metadata applied
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> expand(Map<String, Object> document, List<MatchedTwinUnit> matchedUnits) {
        Objects.requireNonNull(document, "document");
        List<MatchedTwinUnit> units = matchedUnits == null ? List.of() : List.copyOf(matchedUnits);
        Map<String, Object> out = deepCopyMap(document);
        if (!(out.get("treeBindings") instanceof Map<?, ?>)) {
            return out;
        }
        TreeBindings bindings = TreeBindings.fromDocument(out);
        Map<String, List<MatchedTwinUnit>> byParentType = indexUnits(units);

        Map<String, Object> treeUnitsMeta = new LinkedHashMap<>();
        if (out.get("resources") instanceof List<?> resources) {
            List<Object> nextResources = new ArrayList<>();
            for (Object item : resources) {
                if (!(item instanceof Map<?, ?>)) {
                    nextResources.add(item);
                    continue;
                }
                Map<String, Object> res = deepCopyMap((Map<String, Object>) item);
                String resourceId = String.valueOf(res.getOrDefault("id", ""));
                TreeBindings.ResourceBinding binding = bindings.resources().stream()
                        .filter(b -> b.resourceId().equals(resourceId))
                        .findFirst()
                        .orElse(null);
                if (binding != null) {
                    List<MatchedTwinUnit> matched = selectUnits(binding.selector(), byParentType, units);
                    int capacity = matched.size() * binding.capacityPerObject();
                    if (binding.capacityParam() != null && !binding.capacityParam().isBlank()) {
                        ensureParamDefault(out, binding.capacityParam(), capacity);
                        res.put("capacity", "param." + binding.capacityParam());
                    } else {
                        res.put("capacity", capacity);
                    }
                    List<Map<String, Object>> unitRows = new ArrayList<>();
                    for (MatchedTwinUnit u : matched) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("objectPath", u.objectPath());
                        row.put("unitId", unitId(u.objectPath(), binding.unitIdFrom()));
                        row.put("objectType", u.objectType());
                        row.put("attrs", u.attrs());
                        unitRows.add(row);
                    }
                    treeUnitsMeta.put(resourceId, unitRows);
                    res.put("treeUnitCount", matched.size());
                }
                nextResources.add(res);
            }
            out.put("resources", nextResources);
        }

        if (!bindings.agents().isEmpty()) {
            Map<String, Object> agentPopulations = new LinkedHashMap<>();
            for (TreeBindings.AgentBinding agentBinding : bindings.agents()) {
                List<MatchedTwinUnit> matched = selectUnits(agentBinding.selector(), byParentType, units);
                List<Map<String, Object>> rows = new ArrayList<>();
                for (MatchedTwinUnit u : matched) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", unitId(u.objectPath(), agentBinding.idFrom()));
                    row.put("objectPath", u.objectPath());
                    Map<String, Object> attrs = new LinkedHashMap<>(u.attrs());
                    agentBinding.attrsFromVariables().forEach((attr, varName) -> {
                        if (u.attrs().containsKey(varName)) {
                            attrs.put(attr, u.attrs().get(varName));
                        }
                    });
                    row.put("attrs", attrs);
                    rows.add(row);
                }
                agentPopulations.put(agentBinding.agentType(), rows);
            }
            treeUnitsMeta.put("agents", agentPopulations);
        }

        Map<String, Object> outputs = out.get("outputs") instanceof Map<?, ?> o
                ? deepCopyMap((Map<String, Object>) o)
                : new LinkedHashMap<>();
        outputs.put("treeUnits", treeUnitsMeta);
        out.put("outputs", outputs);
        return out;
    }

    public record MatchedTwinUnit(String objectPath, String objectType, Map<String, Object> attrs) {
        public MatchedTwinUnit {
            Objects.requireNonNull(objectPath, "objectPath");
            objectType = objectType == null ? "" : objectType;
            attrs = attrs == null ? Map.of() : Map.copyOf(attrs);
        }
    }

    private static List<MatchedTwinUnit> selectUnits(
            TreeBindings.TreeSelector selector,
            Map<String, List<MatchedTwinUnit>> ignored,
            List<MatchedTwinUnit> all
    ) {
        String parent = selector.parentPath();
        String prefix = parent.endsWith(".") ? parent : parent + ".";
        String expectedType = selector.objectType() == null || selector.objectType().isBlank()
                ? null
                : selector.objectType().trim().toUpperCase(Locale.ROOT);
        List<MatchedTwinUnit> out = new ArrayList<>();
        for (MatchedTwinUnit u : all) {
            boolean under = selector.includeDescendants()
                    ? u.objectPath().startsWith(prefix)
                    : parentPath(u.objectPath()).equals(parent);
            if (!under) {
                continue;
            }
            if (expectedType != null && !expectedType.equalsIgnoreCase(u.objectType())) {
                continue;
            }
            out.add(u);
        }
        out.sort((a, b) -> a.objectPath().compareTo(b.objectPath()));
        return out;
    }

    private static Map<String, List<MatchedTwinUnit>> indexUnits(List<MatchedTwinUnit> units) {
        Map<String, List<MatchedTwinUnit>> map = new LinkedHashMap<>();
        for (MatchedTwinUnit u : units) {
            map.computeIfAbsent(parentPath(u.objectPath()), k -> new ArrayList<>()).add(u);
        }
        return map;
    }

    private static String parentPath(String path) {
        int dot = path.lastIndexOf('.');
        return dot <= 0 ? "" : path.substring(0, dot);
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
                row.put("sourceRationale", "treeBindings capacity from object-tree unit count");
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
