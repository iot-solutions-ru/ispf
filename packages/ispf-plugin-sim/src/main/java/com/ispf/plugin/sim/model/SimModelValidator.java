package com.ispf.plugin.sim.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict structural validation for sim-model-v1 (unknown fields / missing ids). */
public final class SimModelValidator {

    private static final Set<String> ROOT_FIELDS = Set.of(
            "format", "id", "version", "time", "parameters", "inputs", "distributions",
            "resources", "agents", "networks", "calendars", "flow", "systemDynamics",
            "init", "outputs", "weather", "scenarios", "diagramJson", "statecharts",
            "treeBindings"
    );

    private static final Set<String> KNOWN_BLOCKS = Set.of(
            "Source", "Sink", "Enter", "Exit", "Queue", "Delay", "Hold", "Gate", "Wait", "Signal",
            "Seize", "Release", "Service", "ResourcePool", "ResourceTask", "Calendar", "Shift",
            "SelectOutput", "Split", "Combine", "Match", "Batch", "Unbatch", "Assembler",
            "Store", "Retrieve", "Inventory", "Event", "Timeout", "Schedule",
            "TimeMeasureStart", "TimeMeasureEnd", "Statistics", "Custom",
            "MoveTo", "Transporter"
    );

    /** Built-in DES block types (not including {@code SimBlockProvider} macros). */
    public static Set<String> knownBlockTypes() {
        return KNOWN_BLOCKS;
    }

    public List<SimValidationError> validate(Map<String, Object> doc) {
        List<SimValidationError> errors = new ArrayList<>();
        if (doc == null) {
            errors.add(err("MODEL_NULL", "$", "Document is null", "docs/en/decisions/0083-sim-model-v1-format.md"));
            return errors;
        }
        for (String key : doc.keySet()) {
            if (!ROOT_FIELDS.contains(key)) {
                errors.add(err("UNKNOWN_FIELD", "$." + key, "Unknown root field '" + key + "'", "docs/en/decisions/0083-sim-model-v1-format.md"));
            }
        }
        if (!"sim-model-v1".equals(String.valueOf(doc.get("format")))) {
            errors.add(err("BAD_FORMAT", "$.format", "Expected format sim-model-v1", "docs/en/decisions/0083-sim-model-v1-format.md"));
        }
        if (doc.get("id") == null || String.valueOf(doc.get("id")).isBlank()) {
            errors.add(err("MISSING_ID", "$.id", "Model id is required", "docs/en/decisions/0083-sim-model-v1-format.md"));
        }
        Object flowObj = doc.get("flow");
        boolean hasFlow = flowObj instanceof List<?> flowList && !flowList.isEmpty();
        boolean hasSd = doc.get("systemDynamics") instanceof Map<?, ?> sdMap && !sdMap.isEmpty();
        if (!hasFlow && !hasSd) {
            errors.add(err(
                    "MISSING_FLOW",
                    "$.flow",
                    "flow[] with at least one block is required unless systemDynamics is present",
                    "docs/en/sim/e6-status.md"
            ));
            return errors;
        }
        if (hasSd) {
            validateSystemDynamics(map(doc.get("systemDynamics")), errors);
        }
        if (doc.get("treeBindings") instanceof Map<?, ?>) {
            validateTreeBindings(map(doc.get("treeBindings")), errors);
        }
        Set<String> calendarIds = new HashSet<>();
        Object calObj = doc.get("calendars");
        if (calObj instanceof Map<?, ?> cm) {
            for (Object k : cm.keySet()) {
                calendarIds.add(String.valueOf(k));
            }
        }
        Object resourcesObj = doc.get("resources");
        if (resourcesObj instanceof List<?> resources) {
            int ri = 0;
            for (Object item : resources) {
                String path = "$.resources[" + ri + "]";
                if (item instanceof Map<?, ?> raw) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> res = (Map<String, Object>) raw;
                    Object calRef = res.get("calendar");
                    if (calRef != null) {
                        String cid = String.valueOf(calRef);
                        if (!cid.isBlank() && !calendarIds.contains(cid)) {
                            errors.add(err(
                                    "UNKNOWN_RESOURCE_CALENDAR",
                                    path + ".calendar",
                                    "Unknown calendar id '" + cid + "'",
                                    "docs/en/decisions/0083-sim-model-v1-format.md"
                            ));
                        }
                    }
                }
                ri++;
            }
        }
        if (hasFlow) {
            @SuppressWarnings("unchecked")
            List<?> flow = (List<?>) flowObj;
            Set<String> ids = new HashSet<>();
            int i = 0;
            for (Object item : flow) {
                String path = "$.flow[" + i + "]";
                if (!(item instanceof Map<?, ?> raw)) {
                    errors.add(err("BAD_BLOCK", path, "Block must be an object", "docs/en/decisions/0083-sim-model-v1-format.md"));
                    i++;
                    continue;
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> block = (Map<String, Object>) raw;
                String id = String.valueOf(block.getOrDefault("id", ""));
                String type = String.valueOf(block.getOrDefault("block", ""));
                if (id.isBlank()) {
                    errors.add(err("MISSING_BLOCK_ID", path + ".id", "Block id required", "docs/en/decisions/0083-sim-model-v1-format.md"));
                } else if (!ids.add(id)) {
                    errors.add(err("DUPLICATE_BLOCK_ID", path + ".id", "Duplicate block id '" + id + "'", "docs/en/decisions/0083-sim-model-v1-format.md"));
                }
                if (!KNOWN_BLOCKS.contains(type)) {
                    errors.add(err("UNKNOWN_BLOCK", path + ".block", "Unknown block type '" + type + "'", "docs/en/sim/validation-plan.md"));
                }
                i++;
            }
        }
        return errors;
    }

    private void validateSystemDynamics(Map<String, Object> sd, List<SimValidationError> errors) {
        Object stocksObj = sd.get("stocks");
        if (!(stocksObj instanceof List<?> stocks) || stocks.isEmpty()) {
            errors.add(err("SD_MISSING_STOCKS", "$.systemDynamics.stocks", "stocks[] with at least one stock is required", "docs/en/sim/e6-status.md"));
            return;
        }
        Set<String> stockIds = new HashSet<>();
        int si = 0;
        for (Object item : stocks) {
            String path = "$.systemDynamics.stocks[" + si + "]";
            if (!(item instanceof Map<?, ?> raw)) {
                errors.add(err("SD_BAD_STOCK", path, "Stock must be an object", "docs/en/sim/e6-status.md"));
                si++;
                continue;
            }
            Object idObj = raw.get("id");
            String id = idObj == null ? "" : String.valueOf(idObj);
            if (id.isBlank()) {
                errors.add(err("SD_MISSING_STOCK_ID", path + ".id", "Stock id required", "docs/en/sim/e6-status.md"));
            } else if (!stockIds.add(id)) {
                errors.add(err("SD_DUPLICATE_STOCK", path + ".id", "Duplicate stock id '" + id + "'", "docs/en/sim/e6-status.md"));
            }
            si++;
        }

        // First pass: collect aux ids in declaration order (needed for formula refs + cycles).
        List<String> auxOrder = new ArrayList<>();
        Map<String, Integer> auxIndex = new LinkedHashMap<>();
        Map<String, Object> auxValues = new HashMap<>();
        Object auxObj = sd.get("aux");
        if (auxObj instanceof List<?> auxList) {
            int ai = 0;
            for (Object item : auxList) {
                String path = "$.systemDynamics.aux[" + ai + "]";
                if (!(item instanceof Map<?, ?> raw)) {
                    errors.add(err("SD_BAD_AUX", path, "Aux must be an object", "docs/en/sim/e6-status.md"));
                    ai++;
                    continue;
                }
                Object idObj = raw.get("id");
                String id = idObj == null ? "" : String.valueOf(idObj);
                boolean hasValue = raw.containsKey("value");
                if (!hasValue) {
                    errors.add(err("SD_MISSING_AUX_VALUE", path + ".value", "Aux value required", "docs/en/sim/e6-status.md"));
                }
                if (id.isBlank()) {
                    errors.add(err("SD_MISSING_AUX_ID", path + ".id", "Aux id required", "docs/en/sim/e6-status.md"));
                } else if (stockIds.contains(id) || auxIndex.containsKey(id)) {
                    errors.add(err("SD_DUPLICATE_AUX", path + ".id", "Duplicate or colliding aux id '" + id + "'", "docs/en/sim/e6-status.md"));
                } else {
                    auxIndex.put(id, auxOrder.size());
                    auxOrder.add(id);
                    if (hasValue) {
                        auxValues.put(id, raw.get("value"));
                    }
                }
                ai++;
            }
        }
        Set<String> auxIds = auxIndex.keySet();

        // Aux formula refs + declaration order / cycles (later aux may read earlier aux only).
        Map<String, Set<String>> auxDeps = new LinkedHashMap<>();
        for (String auxId : auxOrder) {
            if (!auxValues.containsKey(auxId)) {
                continue; // missing value already reported
            }
            String path = "$.systemDynamics.aux[" + auxIndex.get(auxId) + "].value";
            Set<String> deps = new LinkedHashSet<>();
            validateSdFormula(auxValues.get(auxId), path, stockIds, auxIds, deps, errors);
            for (String dep : deps) {
                Integer depIdx = auxIndex.get(dep);
                Integer selfIdx = auxIndex.get(auxId);
                if (depIdx == null || selfIdx == null) {
                    continue;
                }
                if (depIdx >= selfIdx) {
                    errors.add(err(
                            "SD_AUX_ORDER",
                            path,
                            "Aux '" + auxId + "' must only reference earlier aux (saw '" + dep + "')",
                            "docs/en/sim/e6-status.md"
                    ));
                }
            }
            auxDeps.put(auxId, deps);
        }
        detectAuxCycles(auxDeps, errors);

        Object flowsObj = sd.get("flows");
        if (flowsObj instanceof List<?> flows) {
            int fi = 0;
            for (Object item : flows) {
                String path = "$.systemDynamics.flows[" + fi + "]";
                if (!(item instanceof Map<?, ?> raw)) {
                    errors.add(err("SD_BAD_FLOW", path, "Flow must be an object", "docs/en/sim/e6-status.md"));
                    fi++;
                    continue;
                }
                Object idObj = raw.get("id");
                String id = idObj == null ? "" : String.valueOf(idObj);
                if (id.isBlank()) {
                    errors.add(err("SD_MISSING_FLOW_ID", path + ".id", "Flow id required", "docs/en/sim/e6-status.md"));
                }
                if (!raw.containsKey("rate")) {
                    errors.add(err("SD_MISSING_RATE", path + ".rate", "Flow rate required", "docs/en/sim/e6-status.md"));
                } else {
                    validateSdFormula(raw.get("rate"), path + ".rate", stockIds, auxIds, null, errors);
                }
                Object src = raw.get("source");
                Object tgt = raw.get("target");
                if (src == null && tgt == null) {
                    errors.add(err("SD_FLOW_ENDPOINTS", path, "Flow must set source and/or target", "docs/en/sim/e6-status.md"));
                }
                if (src != null && !String.valueOf(src).isBlank() && !stockIds.contains(String.valueOf(src))) {
                    errors.add(err("SD_UNKNOWN_SOURCE", path + ".source", "Unknown source stock '" + src + "'", "docs/en/sim/e6-status.md"));
                }
                if (tgt != null && !String.valueOf(tgt).isBlank() && !stockIds.contains(String.valueOf(tgt))) {
                    errors.add(err("SD_UNKNOWN_TARGET", path + ".target", "Unknown target stock '" + tgt + "'", "docs/en/sim/e6-status.md"));
                }
                fi++;
            }
        }

        Object coupling = sd.get("desCoupling");
        if (coupling instanceof Map<?, ?>) {
            Map<String, Object> c = map(coupling);
            validateSdDeltas(c.get("onSink"), "onSink", "SD_UNKNOWN_ONSINK", "SD_BAD_ONSINK", stockIds, errors);
            validateSdDeltas(
                    c.get("onStateTransition"),
                    "onStateTransition",
                    "SD_UNKNOWN_ONSTATETRANSITION",
                    "SD_BAD_ONSTATETRANSITION",
                    stockIds,
                    errors
            );
        }

        // Match SimModelCompiler default when stepMinutes is omitted.
        final double defaultStepMinutes = 0.05;
        Object step = sd.get("stepMinutes");
        double stepVal = defaultStepMinutes;
        boolean stepExplicitBad = false;
        if (step instanceof Number n) {
            stepVal = n.doubleValue();
            if (!(stepVal > 0.0) || !Double.isFinite(stepVal)) {
                stepExplicitBad = true;
                errors.add(err("SD_BAD_STEP", "$.systemDynamics.stepMinutes", "stepMinutes must be positive and finite", "docs/en/sim/e6-status.md"));
            }
        }
        Object minStep = sd.get("adaptiveMinStepMinutes");
        if (minStep instanceof Number mn) {
            double minVal = mn.doubleValue();
            if (!(minVal > 0.0) || !Double.isFinite(minVal)) {
                errors.add(err(
                        "SD_BAD_ADAPTIVE_MIN_STEP",
                        "$.systemDynamics.adaptiveMinStepMinutes",
                        "adaptiveMinStepMinutes must be positive and finite",
                        "docs/en/sim/e6-status.md"
                ));
            } else if (!stepExplicitBad && minVal > stepVal) {
                errors.add(err(
                        "SD_BAD_ADAPTIVE_MIN_STEP",
                        "$.systemDynamics.adaptiveMinStepMinutes",
                        "adaptiveMinStepMinutes must be <= stepMinutes (default "
                                + defaultStepMinutes + " when omitted)",
                        "docs/en/sim/e6-status.md"
                ));
            }
        }
    }

    /**
     * Validate formula shape for proportional/linear/const. CEL strings are compile-checked later.
     * When {@code auxDepsOut} is non-null, records aux→aux edges for cycle/order checks.
     */
    private void validateSdFormula(
            Object spec,
            String path,
            Set<String> stockIds,
            Set<String> auxIds,
            Set<String> auxDepsOut,
            List<SimValidationError> errors
    ) {
        if (spec == null) {
            errors.add(err("SD_BAD_FORMULA", path, "Formula is required", "docs/en/sim/e6-status.md"));
            return;
        }
        if (spec instanceof Number || spec instanceof String) {
            return;
        }
        if (!(spec instanceof Map<?, ?>)) {
            errors.add(err("SD_BAD_FORMULA", path, "Unsupported formula shape", "docs/en/sim/e6-status.md"));
            return;
        }
        Map<String, Object> m = map(spec);
        if (m.containsKey("const")) {
            if (!(m.get("const") instanceof Number)) {
                errors.add(err("SD_BAD_CONST", path + ".const", "const must be numeric", "docs/en/sim/e6-status.md"));
            }
            return;
        }
        if (m.containsKey("proportional")) {
            Object propObj = m.get("proportional");
            if (!(propObj instanceof Map<?, ?>)) {
                errors.add(err("SD_BAD_FORMULA", path + ".proportional", "proportional must be an object", "docs/en/sim/e6-status.md"));
                return;
            }
            Map<String, Object> p = map(propObj);
            boolean hasStock = p.get("stock") != null;
            boolean hasAux = p.get("aux") != null;
            if (hasStock == hasAux) {
                errors.add(err("SD_BAD_FORMULA", path + ".proportional", "proportional requires exactly one of stock or aux", "docs/en/sim/e6-status.md"));
                return;
            }
            if (hasStock) {
                String stockId = String.valueOf(p.get("stock"));
                if (!stockIds.contains(stockId)) {
                    errors.add(err("SD_UNKNOWN_STOCK_REF", path + ".proportional.stock", "Unknown stock '" + stockId + "'", "docs/en/sim/e6-status.md"));
                }
            } else {
                String auxId = String.valueOf(p.get("aux"));
                if (!auxIds.contains(auxId)) {
                    errors.add(err("SD_UNKNOWN_AUX_REF", path + ".proportional.aux", "Unknown aux '" + auxId + "'", "docs/en/sim/e6-status.md"));
                } else if (auxDepsOut != null) {
                    auxDepsOut.add(auxId);
                }
            }
            if (p.containsKey("k") && !(p.get("k") instanceof Number)) {
                errors.add(err("SD_BAD_CONST", path + ".proportional.k", "k must be numeric", "docs/en/sim/e6-status.md"));
            }
            return;
        }
        if (m.containsKey("linear")) {
            Object linObj = m.get("linear");
            if (!(linObj instanceof Map<?, ?>)) {
                errors.add(err("SD_BAD_FORMULA", path + ".linear", "linear must be an object", "docs/en/sim/e6-status.md"));
                return;
            }
            Map<String, Object> lin = map(linObj);
            if (lin.containsKey("const") && !(lin.get("const") instanceof Number)) {
                errors.add(err("SD_BAD_CONST", path + ".linear.const", "const must be numeric", "docs/en/sim/e6-status.md"));
            }
            Object termsObj = lin.get("terms");
            if (termsObj == null) {
                return;
            }
            if (!(termsObj instanceof List<?> terms)) {
                errors.add(err("SD_BAD_FORMULA", path + ".linear.terms", "terms must be an array", "docs/en/sim/e6-status.md"));
                return;
            }
            int ti = 0;
            for (Object t : terms) {
                String tPath = path + ".linear.terms[" + ti + "]";
                if (!(t instanceof Map<?, ?>)) {
                    errors.add(err("SD_BAD_FORMULA", tPath, "term must be an object", "docs/en/sim/e6-status.md"));
                    ti++;
                    continue;
                }
                Map<String, Object> tm = map(t);
                boolean hasStock = tm.get("stock") != null;
                boolean hasAux = tm.get("aux") != null;
                if (hasStock == hasAux) {
                    errors.add(err("SD_BAD_FORMULA", tPath, "term requires exactly one of stock or aux", "docs/en/sim/e6-status.md"));
                } else if (hasStock) {
                    String stockId = String.valueOf(tm.get("stock"));
                    if (!stockIds.contains(stockId)) {
                        errors.add(err("SD_UNKNOWN_STOCK_REF", tPath + ".stock", "Unknown stock '" + stockId + "'", "docs/en/sim/e6-status.md"));
                    }
                } else {
                    String auxId = String.valueOf(tm.get("aux"));
                    if (!auxIds.contains(auxId)) {
                        errors.add(err("SD_UNKNOWN_AUX_REF", tPath + ".aux", "Unknown aux '" + auxId + "'", "docs/en/sim/e6-status.md"));
                    } else if (auxDepsOut != null) {
                        auxDepsOut.add(auxId);
                    }
                }
                if (tm.containsKey("k") && !(tm.get("k") instanceof Number)) {
                    errors.add(err("SD_BAD_CONST", tPath + ".k", "k must be numeric", "docs/en/sim/e6-status.md"));
                }
                ti++;
            }
            return;
        }
        if (m.containsKey("cel") || m.containsKey("expr")) {
            return;
        }
        errors.add(err("SD_BAD_FORMULA", path, "Unsupported formula shape", "docs/en/sim/e6-status.md"));
    }

    private void detectAuxCycles(Map<String, Set<String>> deps, List<SimValidationError> errors) {
        Set<String> visiting = new HashSet<>();
        Set<String> visited = new HashSet<>();
        for (String start : deps.keySet()) {
            if (visited.contains(start)) {
                continue;
            }
            List<String> stack = new ArrayList<>();
            if (dfsAuxCycle(start, deps, visiting, visited, stack)) {
                errors.add(err(
                        "SD_AUX_CYCLE",
                        "$.systemDynamics.aux",
                        "Aux dependency cycle involving '" + String.join("' → '", stack) + "'",
                        "docs/en/sim/e6-status.md"
                ));
                return;
            }
        }
    }

    private boolean dfsAuxCycle(
            String node,
            Map<String, Set<String>> deps,
            Set<String> visiting,
            Set<String> visited,
            List<String> stack
    ) {
        if (visiting.contains(node)) {
            stack.add(node);
            return true;
        }
        if (visited.contains(node)) {
            return false;
        }
        visiting.add(node);
        stack.add(node);
        for (String next : deps.getOrDefault(node, Set.of())) {
            if (dfsAuxCycle(next, deps, visiting, visited, stack)) {
                return true;
            }
        }
        stack.remove(stack.size() - 1);
        visiting.remove(node);
        visited.add(node);
        return false;
    }

    private void validateSdDeltas(
            Object deltasRaw,
            String field,
            String unknownCode,
            String badCode,
            Set<String> stockIds,
            List<SimValidationError> errors
    ) {
        if (deltasRaw == null) {
            return;
        }
        if (!(deltasRaw instanceof Map<?, ?> deltas)) {
            errors.add(err(
                    badCode,
                    "$.systemDynamics.desCoupling." + field,
                    field + " must be an object of stockId → number",
                    "docs/en/sim/e6-status.md"
            ));
            return;
        }
        for (Map.Entry<?, ?> e : deltas.entrySet()) {
            String key = String.valueOf(e.getKey());
            String path = "$.systemDynamics.desCoupling." + field + "." + key;
            if (!stockIds.contains(key)) {
                errors.add(err(
                        unknownCode,
                        path,
                        "Unknown " + field + " stock '" + key + "'",
                        "docs/en/sim/e6-status.md"
                ));
            }
            if (!(e.getValue() instanceof Number)) {
                errors.add(err(
                        badCode,
                        path,
                        field + " values must be numbers",
                        "docs/en/sim/e6-status.md"
                ));
            }
        }
    }

    /**
     * {@code treeBindings} — generate pool capacity / agent populations from object-tree twins
     * (ADR-0084). Structural only; live ACL is enforced by the server adapter.
     */
    @SuppressWarnings("unchecked")
    private void validateTreeBindings(Map<String, Object> tb, List<SimValidationError> errors) {
        String docRef = "docs/en/decisions/0084-object-tree-sim-twin-binding.md";
        if (tb.get("resources") instanceof List<?> resources) {
            int i = 0;
            for (Object item : resources) {
                String path = "$.treeBindings.resources[" + i + "]";
                if (!(item instanceof Map<?, ?> raw)) {
                    errors.add(err("TREE_BIND_BAD_RESOURCE", path, "resource binding must be an object", docRef));
                    i++;
                    continue;
                }
                Map<String, Object> row = (Map<String, Object>) raw;
                Object id = row.containsKey("resourceId") ? row.get("resourceId") : row.get("id");
                if (id == null || String.valueOf(id).isBlank()) {
                    errors.add(err("TREE_BIND_MISSING_RESOURCE", path + ".resourceId", "resourceId required", docRef));
                }
                validateTreeSelector(row.get("selector"), path + ".selector", errors, docRef);
                i++;
            }
        } else if (tb.containsKey("resources")) {
            errors.add(err("TREE_BIND_BAD_RESOURCES", "$.treeBindings.resources", "resources must be an array", docRef));
        }
        if (tb.get("agents") instanceof List<?> agents) {
            int i = 0;
            for (Object item : agents) {
                String path = "$.treeBindings.agents[" + i + "]";
                if (!(item instanceof Map<?, ?> raw)) {
                    errors.add(err("TREE_BIND_BAD_AGENT", path, "agent binding must be an object", docRef));
                    i++;
                    continue;
                }
                Map<String, Object> row = (Map<String, Object>) raw;
                Object type = row.containsKey("agentType") ? row.get("agentType") : row.get("id");
                if (type == null || String.valueOf(type).isBlank()) {
                    errors.add(err("TREE_BIND_MISSING_AGENT", path + ".agentType", "agentType required", docRef));
                }
                validateTreeSelector(row.get("selector"), path + ".selector", errors, docRef);
                i++;
            }
        } else if (tb.containsKey("agents")) {
            errors.add(err("TREE_BIND_BAD_AGENTS", "$.treeBindings.agents", "agents must be an array", docRef));
        }
        if (tb.get("writeBack") instanceof Map<?, ?> wbRaw) {
            Map<String, Object> wb = (Map<String, Object>) wbRaw;
            if (wb.containsKey("enabled") && !(wb.get("enabled") instanceof Boolean)) {
                errors.add(err(
                        "TREE_BIND_BAD_WRITEBACK",
                        "$.treeBindings.writeBack.enabled",
                        "enabled must be boolean (default false)",
                        docRef
                ));
            }
            if (Boolean.TRUE.equals(wb.get("enabled"))) {
                boolean hasVars = wb.get("variables") instanceof List<?> vl && !vl.isEmpty();
                boolean hasPerUnit = wb.get("perUnit") instanceof List<?> pl && !pl.isEmpty();
                if (!hasVars && !hasPerUnit) {
                    errors.add(err(
                            "TREE_BIND_EMPTY_WRITEBACK",
                            "$.treeBindings.writeBack",
                            "enabled writeBack requires variables[] and/or perUnit[]",
                            docRef
                    ));
                }
            }
        } else if (tb.containsKey("writeBack")) {
            errors.add(err("TREE_BIND_BAD_WRITEBACK", "$.treeBindings.writeBack", "writeBack must be an object", docRef));
        }
    }

    @SuppressWarnings("unchecked")
    private void validateTreeSelector(Object raw, String path, List<SimValidationError> errors, String docRef) {
        if (!(raw instanceof Map<?, ?>)) {
            errors.add(err("TREE_BIND_MISSING_SELECTOR", path, "selector object with parentPath required", docRef));
            return;
        }
        Map<String, Object> sel = (Map<String, Object>) raw;
        Object parent = sel.get("parentPath");
        if (parent == null || String.valueOf(parent).isBlank()) {
            errors.add(err("TREE_BIND_MISSING_PARENT", path + ".parentPath", "parentPath required", docRef));
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        if (o instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        return Map.of();
    }

    private static SimValidationError err(String code, String path, String hint, String docRef) {
        return new SimValidationError(code, path, hint, docRef);
    }

}
