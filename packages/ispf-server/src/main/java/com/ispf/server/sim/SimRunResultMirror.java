package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.server.bootstrap.SimForecastMixinBootstrap;
import com.ispf.server.spi.SimObjectAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Always mirrors run status / KPIs / forecast scalar onto the SIM_MODEL hub variables
 * (platform-visible; history on {@code simForecastValue} when blueprint enables it).
 * Opt-in CUSTOM twin write-back remains in {@link SimWriteBackService}.
 */
@Service
public class SimRunResultMirror {

    public static final String VAR_LAST_RUN_STATUS = "simLastRunStatus";

    private static final Logger log = LoggerFactory.getLogger(SimRunResultMirror.class);

    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final DataSchema DOUBLE_VALUE = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();

    private final SimObjectAccess access;
    private final ObjectMapper objectMapper;

    public SimRunResultMirror(SimObjectAccess access, ObjectMapper objectMapper) {
        this.access = access;
        this.objectMapper = objectMapper;
    }

    public void mirrorCompleted(String modelPath, UUID runId, SimResults results, Map<String, Object> document) {
        if (modelPath == null || modelPath.isBlank() || results == null) {
            return;
        }
        mirrorWithTerminal(modelPath, "COMPLETED", () -> {
            writeString(modelPath, SimForecastMixinBootstrap.VAR_LAST_RUN_ID,
                    runId != null ? runId.toString() : "");
            writeString(modelPath, SimForecastMixinBootstrap.VAR_LAST_RESULTS_HASH,
                    results.resultsHash() != null ? results.resultsHash() : "");
            writeString(modelPath, SimForecastMixinBootstrap.VAR_KPI_JSON, kpiJson(results.kpi()));
            String key = forecastKey(document, results.kpi());
            Double primary = results.kpi().get(key);
            boolean valid = primary != null && Double.isFinite(primary);
            access.setSystemVariableValue(modelPath, SimForecastMixinBootstrap.VAR_FORECAST_VALUE,
                    DataRecord.single(DOUBLE_VALUE, Map.of("value", valid ? primary : 0.0d)));
            Map<?, ?> outputs = document.get("outputs") instanceof Map<?, ?> map ? map : Map.of();
            writeString(modelPath, "simForecastMetaJson", kpiJson(Map.of(
                    "runId", runId == null ? "" : runId.toString(), "key", key, "valid", valid,
                    "unit", java.util.Objects.toString(outputs.get("forecastUnit"), ""),
                    "horizonTicks", results.horizonTicks())));
        });
    }

    public void mirrorFailed(String modelPath, UUID runId, String error) {
        if (modelPath == null || modelPath.isBlank()) {
            return;
        }
        mirrorWithTerminal(modelPath, "FAILED", () -> {
            writeString(modelPath, SimForecastMixinBootstrap.VAR_LAST_RUN_ID,
                    runId != null ? runId.toString() : "");
            Map<String, Object> kpi = new LinkedHashMap<>();
            kpi.put("error", error != null ? error : "");
            writeString(modelPath, SimForecastMixinBootstrap.VAR_KPI_JSON, kpiJson(kpi));
            // Clear stale success mirrors so FAILED is not shown with a prior forecast/hash.
            writeString(modelPath, SimForecastMixinBootstrap.VAR_LAST_RESULTS_HASH, "");
            clearForecast(modelPath);
        });
    }

    public void mirrorCancelled(String modelPath, UUID runId) {
        if (modelPath == null || modelPath.isBlank()) {
            return;
        }
        mirrorWithTerminal(modelPath, "CANCELLED", () -> {
            writeString(modelPath, SimForecastMixinBootstrap.VAR_LAST_RUN_ID,
                    runId != null ? runId.toString() : "");
            writeString(modelPath, SimForecastMixinBootstrap.VAR_KPI_JSON, "{}");
            writeString(modelPath, SimForecastMixinBootstrap.VAR_LAST_RESULTS_HASH, "");
            clearForecast(modelPath);
        });
    }

    /**
     * Writes PUBLISHING, runs body updates, then always attempts the terminal status
     * so a mid-mirror failure cannot leave the hub stuck on PUBLISHING.
     */
    private void mirrorWithTerminal(String modelPath, String terminalStatus, Runnable body) {
        try {
            writeString(modelPath, VAR_LAST_RUN_STATUS, "PUBLISHING");
            body.run();
            writeString(modelPath, VAR_LAST_RUN_STATUS, terminalStatus);
        } catch (RuntimeException ex) {
            log.warn("sim result mirror incomplete for {} (forcing {}): {}", modelPath, terminalStatus, ex.toString());
            try {
                writeString(modelPath, VAR_LAST_RUN_STATUS, terminalStatus);
            } catch (RuntimeException ignored) {
                log.warn("sim result mirror could not set terminal status {} for {}", terminalStatus, modelPath);
            }
        }
    }

    private String kpiJson(Object kpi) {
        try {
            return objectMapper.writeValueAsString(kpi != null ? kpi : Map.of());
        } catch (Exception ex) {
            return "{}";
        }
    }

    private void clearForecast(String modelPath) {
        writeString(modelPath, "simForecastMetaJson", "{\"valid\":false}");
        access.setSystemVariableValue(
                modelPath,
                SimForecastMixinBootstrap.VAR_FORECAST_VALUE,
                DataRecord.single(DOUBLE_VALUE, Map.of("value", 0.0d))
        );
    }

    private void writeString(String modelPath, String variable, String value) {
        access.setSystemVariableValue(
                modelPath,
                variable,
                DataRecord.single(STRING_VALUE, Map.of("value", value != null ? value : ""))
        );
    }

    static String forecastKey(Map<String, Object> document, Map<String, Double> kpi) {
        if (document.get("outputs") instanceof Map<?, ?> outputs
                && outputs.get("forecastKpi") instanceof String key && !key.isBlank()) {
            return key;
        }
        // Compatibility with pre-existing models. Never pick an arbitrary map entry.
        for (String key : java.util.List.of("throughput", "W", "avgWait", "departures")) {
            if (kpi.containsKey(key)) {
                return key;
            }
        }
        return "";
    }
}
