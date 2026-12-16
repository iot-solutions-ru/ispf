package com.ispf.plugin.sim.twin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Expands a sim-model-v1 document using matched population units (object paths + attrs).
 * Sets resource pool capacities from unit counts; records {@code outputs.treeUnits}.
 * <p>
 * Multiple {@code population} specs for the same {@code resourceId} are <strong>summed</strong>
 * for unique object paths only (the same path matched by two specs counts once toward capacity).
 * A spec that matches zero units does <strong>not</strong> overwrite the resource's existing
 * capacity (warning recorded under {@code outputs.populationWarnings}).
 * <p>
 * Units must be tagged with the originating {@code specIndex} from the per-spec Object Query
 * (see {@link #MatchedUnit}); soft re-filters against a concatenated unit list are not used,
 * so relative {@code sourcePathPattern} / OQ {@code filter} / {@code objectTypes} stay intact.
 */
public final class SimPopulationExpander {

    private SimPopulationExpander() {
    }

    public record MatchedUnit(
            String objectPath,
            String objectType,
            String templateId,
            Map<String, Object> attrs,
            int specIndex
    ) {
        public MatchedUnit {
            Objects.requireNonNull(objectPath, "objectPath");
            objectType = objectType == null ? "" : objectType;
            templateId = templateId == null ? "" : templateId;
            attrs = attrs == null ? Map.of() : Map.copyOf(attrs);
        }

        /** Convenience for tests that exercise a single-spec expand. */
        public MatchedUnit(String objectPath, String objectType, String templateId, Map<String, Object> attrs) {
            this(objectPath, objectType, templateId, attrs, 0);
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
        List<String> warnings = new ArrayList<>();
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
                List<IndexedSpec> specsForResource = new ArrayList<>();
                List<SimPopulation.Spec> allSpecs = population.specs();
                for (int i = 0; i < allSpecs.size(); i++) {
                    SimPopulation.Spec s = allSpecs.get(i);
                    if (resourceId.equals(s.resourceId())) {
                        specsForResource.add(new IndexedSpec(i, s));
                    }
                }
                if (!specsForResource.isEmpty()) {
                    int capacity = 0;
                    int unitCount = 0;
                    List<MatchedUnit> combined = new ArrayList<>();
                    Set<String> seenPaths = new LinkedHashSet<>();
                    String capacityParam = null;
                    boolean anyMatch = false;
                    for (IndexedSpec indexed : specsForResource) {
                        List<MatchedUnit> matched = filterForSpec(units, indexed.index());
                        if (matched.isEmpty()) {
                            warnings.add(
                                    "population matched 0 units for resourceId=" + resourceId
                                            + " (templateId="
                                            + String.valueOf(indexed.spec().from().getOrDefault("templateId", ""))
                                            + "); keeping existing capacity"
                            );
                            continue;
                        }
                        anyMatch = true;
                        for (MatchedUnit u : matched) {
                            if (seenPaths.add(u.objectPath())) {
                                capacity += indexed.spec().capacityPerObject();
                                unitCount++;
                                combined.add(u);
                            }
                            // Same path already counted for this resource: skip capacity + treeUnits row.
                        }
                        if (capacityParam == null
                                && indexed.spec().capacityParam() != null
                                && !indexed.spec().capacityParam().isBlank()) {
                            capacityParam = indexed.spec().capacityParam();
                        }
                    }
                    if (anyMatch) {
                        if (capacityParam != null) {
                            ensureParamDefault(out, capacityParam, capacity);
                            res.put("capacity", "param." + capacityParam);
                        } else {
                            res.put("capacity", capacity);
                        }
                        res.put("treeUnitCount", unitCount);
                        treeUnitsMeta.put(resourceId, unitRows(combined, specsForResource.getFirst().spec()));
                    }
                }
                next.add(res);
            }
            out.put("resources", next);
        }
        Map<String, Object> agentPop = new LinkedHashMap<>();
        List<SimPopulation.Spec> allSpecs = population.specs();
        for (int i = 0; i < allSpecs.size(); i++) {
            SimPopulation.Spec spec = allSpecs.get(i);
            if (spec.agentType() == null || spec.agentType().isBlank()) {
                continue;
            }
            List<MatchedUnit> matched = filterForSpec(units, i);
            if (matched.isEmpty()) {
                warnings.add(
                        "population matched 0 units for agentType=" + spec.agentType()
                                + " (templateId="
                                + String.valueOf(spec.from().getOrDefault("templateId", ""))
                                + ")"
                );
                continue;
            }
            agentPop.put(spec.agentType(), unitRows(matched, spec));
        }
        if (!agentPop.isEmpty()) {
            treeUnitsMeta.put("agents", agentPop);
        }
        Map<String, Object> outputs = out.get("outputs") instanceof Map<?, ?> o
                ? deepCopyMap((Map<String, Object>) o)
                : new LinkedHashMap<>();
        outputs.put("treeUnits", treeUnitsMeta);
        if (!warnings.isEmpty()) {
            outputs.put("populationWarnings", List.copyOf(warnings));
        }
        out.put("outputs", outputs);
        return out;
    }

    /**
     * Units are already produced by a per-spec Object Query on the server and tagged with
     * {@link MatchedUnit#specIndex()}. Do not soft-refilter by template/pattern here — that
     * drops relative patterns and ignores OQ filters / objectTypes.
     */
    private static List<MatchedUnit> filterForSpec(List<MatchedUnit> units, int specIndex) {
        List<MatchedUnit> out = new ArrayList<>();
        for (MatchedUnit u : units) {
            if (u.specIndex() == specIndex) {
                out.add(u);
            }
        }
        out.sort((a, b) -> a.objectPath().compareTo(b.objectPath()));
        return out;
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

    private record IndexedSpec(int index, SimPopulation.Spec spec) {
    }
}
