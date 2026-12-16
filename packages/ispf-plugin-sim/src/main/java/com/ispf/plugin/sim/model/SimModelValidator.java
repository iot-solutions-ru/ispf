package com.ispf.plugin.sim.model;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict structural validation for sim-model-v1 (unknown fields / missing ids). */
public final class SimModelValidator {

    private static final Set<String> ROOT_FIELDS = Set.of(
            "format", "id", "version", "time", "parameters", "inputs", "distributions",
            "resources", "agents", "networks", "calendars", "flow", "systemDynamics",
            "init", "outputs", "weather", "scenarios", "diagramJson", "statecharts"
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
        Object auxObj = sd.get("aux");
        if (auxObj instanceof List<?> auxList) {
            Set<String> auxIds = new HashSet<>();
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
                if (id.isBlank()) {
                    errors.add(err("SD_MISSING_AUX_ID", path + ".id", "Aux id required", "docs/en/sim/e6-status.md"));
                } else if (stockIds.contains(id) || !auxIds.add(id)) {
                    errors.add(err("SD_DUPLICATE_AUX", path + ".id", "Duplicate or colliding aux id '" + id + "'", "docs/en/sim/e6-status.md"));
                }
                if (!raw.containsKey("value")) {
                    errors.add(err("SD_MISSING_AUX_VALUE", path + ".value", "Aux value required", "docs/en/sim/e6-status.md"));
                }
                ai++;
            }
        }
        Object step = sd.get("stepMinutes");
        if (step instanceof Number n && (!(n.doubleValue() > 0.0) || !Double.isFinite(n.doubleValue()))) {
            errors.add(err("SD_BAD_STEP", "$.systemDynamics.stepMinutes", "stepMinutes must be positive and finite", "docs/en/sim/e6-status.md"));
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
