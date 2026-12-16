package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.server.bootstrap.SimForecastMixinBootstrap;
import com.ispf.server.spi.SimObjectAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Opt-in KPI/forecast write-back onto CUSTOM twins (or child forecast objects). Default off.
 * Never writes DEVICE. Caps writes per run. Current-time values only (no future history points).
 */
@Service
public class SimWriteBackService {

    private static final Logger log = LoggerFactory.getLogger(SimWriteBackService.class);
    private static final int DEFAULT_MAX_WRITES = 32;

    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final DataSchema DOUBLE_VALUE = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();

    private final SimObjectAccess access;
    private final ObjectMapper objectMapper;

    public SimWriteBackService(SimObjectAccess access, ObjectMapper objectMapper) {
        this.access = access;
        this.objectMapper = objectMapper;
    }

    @SuppressWarnings("unchecked")
    public WriteBackReport apply(
            Map<String, Object> modelDocument,
            String modelPath,
            UUID runId,
            SimResults results
    ) {
        Objects.requireNonNull(modelDocument, "modelDocument");
        Object raw = modelDocument.get("writeBack");
        if (!(raw instanceof Map<?, ?> wbRaw)) {
            return WriteBackReport.disabled();
        }
        Map<String, Object> wb = (Map<String, Object>) wbRaw;
        if (!Boolean.TRUE.equals(wb.get("enabled"))) {
            return WriteBackReport.disabled();
        }
        int maxWrites = wb.get("maxWritesPerRun") instanceof Number n
                ? Math.max(1, n.intValue())
                : DEFAULT_MAX_WRITES;
        List<Map<String, Object>> targets = new ArrayList<>();
        if (wb.get("targets") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    targets.add((Map<String, Object>) m);
                }
            }
        }
        if (targets.isEmpty()) {
            // Implicit: write mixin vars onto the model path when it is CUSTOM (rare) — skip.
            return new WriteBackReport(true, 0, maxWrites, List.of("no targets"));
        }

        List<String> notes = new ArrayList<>();
        int writes = 0;
        for (Map<String, Object> target : targets) {
            if (writes >= maxWrites) {
                notes.add("capped at maxWritesPerRun=" + maxWrites);
                break;
            }
            String objectPath = target.get("objectPath") != null
                    ? String.valueOf(target.get("objectPath"))
                    : null;
            if (objectPath == null || objectPath.isBlank()) {
                notes.add("skip target without objectPath");
                continue;
            }
            PlatformObject node = access.findByPath(objectPath).orElse(null);
            if (node == null) {
                notes.add("missing " + objectPath);
                continue;
            }
            if (node.type() == ObjectType.DEVICE) {
                notes.add("refused DEVICE " + objectPath);
                continue;
            }
            if (node.type() != ObjectType.CUSTOM && node.type() != ObjectType.SIM_MODEL) {
                // INSTANCE-stamped twins are CUSTOM; refuse other catalog types.
                notes.add("refused type " + node.type() + " at " + objectPath);
                continue;
            }

            String mode = target.get("mode") != null ? String.valueOf(target.get("mode")) : "mixin";
            try {
                if ("kpi".equalsIgnoreCase(mode) || "mixin".equalsIgnoreCase(mode)) {
                    writes += writeMixinBundle(objectPath, runId, results, maxWrites - writes);
                } else if ("kpiKey".equalsIgnoreCase(mode)) {
                    String kpiKey = String.valueOf(target.getOrDefault("kpiKey", ""));
                    String variableName = target.get("variableName") != null
                            ? String.valueOf(target.get("variableName"))
                            : SimForecastMixinBootstrap.VAR_FORECAST_VALUE;
                    Double kpiVal = results.kpi().get(kpiKey);
                    if (kpiVal != null) {
                        access.setAuthorizedVariableValue(
                                objectPath,
                                variableName,
                                DataRecord.single(DOUBLE_VALUE, Map.of("value", kpiVal))
                        );
                        writes++;
                    } else {
                        notes.add("kpiKey missing/non-numeric: " + kpiKey);
                    }
                } else {
                    notes.add("unknown writeBack mode: " + mode);
                }
            } catch (RuntimeException ex) {
                notes.add(objectPath + ": " + ex.getMessage());
                log.debug("sim write-back failed for {}: {}", objectPath, ex.toString());
            }
        }
        return new WriteBackReport(true, writes, maxWrites, notes);
    }

    private int writeMixinBundle(String objectPath, UUID runId, SimResults results, int remaining) {
        int writes = 0;
        if (remaining <= 0) {
            return 0;
        }
        String kpiJson;
        try {
            kpiJson = objectMapper.writeValueAsString(results.kpi());
        } catch (Exception ex) {
            kpiJson = "{}";
        }
        access.setAuthorizedVariableValue(
                objectPath,
                SimForecastMixinBootstrap.VAR_KPI_JSON,
                DataRecord.single(STRING_VALUE, Map.of("value", kpiJson))
        );
        writes++;
        if (writes >= remaining) {
            return writes;
        }
        // Prefer a conventional primary KPI when present; otherwise skip forecast scalar.
        Double primary = firstNumericKpi(results.kpi(), "throughput", "W", "avgWait", "departures");
        if (primary != null) {
            access.setAuthorizedVariableValue(
                    objectPath,
                    SimForecastMixinBootstrap.VAR_FORECAST_VALUE,
                    DataRecord.single(DOUBLE_VALUE, Map.of("value", primary))
            );
            writes++;
        }
        if (writes >= remaining) {
            return writes;
        }
        access.setAuthorizedVariableValue(
                objectPath,
                SimForecastMixinBootstrap.VAR_LAST_RUN_ID,
                DataRecord.single(STRING_VALUE, Map.of("value", runId != null ? runId.toString() : ""))
        );
        writes++;
        if (writes >= remaining) {
            return writes;
        }
        access.setAuthorizedVariableValue(
                objectPath,
                SimForecastMixinBootstrap.VAR_LAST_RESULTS_HASH,
                DataRecord.single(STRING_VALUE, Map.of("value", results.resultsHash() != null ? results.resultsHash() : ""))
        );
        writes++;
        return writes;
    }

    private static Double firstNumericKpi(Map<String, Double> kpi, String... keys) {
        if (kpi == null || kpi.isEmpty()) {
            return null;
        }
        for (String key : keys) {
            Double v = kpi.get(key);
            if (v != null) {
                return v;
            }
        }
        return kpi.values().iterator().next();
    }

    public record WriteBackReport(boolean enabled, int writes, int maxWrites, List<String> notes) {
        public WriteBackReport {
            notes = notes == null ? List.of() : List.copyOf(notes);
        }

        static WriteBackReport disabled() {
            return new WriteBackReport(false, 0, 0, List.of());
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("enabled", enabled);
            m.put("writes", writes);
            m.put("maxWrites", maxWrites);
            m.put("notes", notes);
            return m;
        }
    }
}
