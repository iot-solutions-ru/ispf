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
            "resources", "agents", "networks", "calendars", "flow", "init", "outputs", "weather",
            "scenarios", "diagramJson", "statecharts"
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
        if (!(flowObj instanceof List<?> flow) || flow.isEmpty()) {
            errors.add(err("MISSING_FLOW", "$.flow", "flow[] with at least one block is required", "docs/en/decisions/0083-sim-model-v1-format.md"));
            return errors;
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
        return errors;
    }

    private static SimValidationError err(String code, String path, String hint, String docRef) {
        return new SimValidationError(code, path, hint, docRef);
    }

}
