package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.server.spi.SimObjectAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Publishes sim run lifecycle events via {@link SimObjectAccess#fireAutomation}
 * ({@code runCompleted}, {@code runFailed}, {@code forecastDeviation}).
 */
@Component
public class SimRunEventPublisher {

    public static final String RUN_COMPLETED = "runCompleted";
    public static final String RUN_FAILED = "runFailed";
    public static final String FORECAST_DEVIATION = "forecastDeviation";

    private static final Logger log = LoggerFactory.getLogger(SimRunEventPublisher.class);

    private static final DataSchema EVENT_SCHEMA = DataSchema.builder("simRunEvent")
            .field("runId", FieldType.STRING)
            .field("status", FieldType.STRING)
            .field("resultsHash", FieldType.STRING)
            .field("error", FieldType.STRING)
            .field("kpiJson", FieldType.STRING)
            .build();

    private final SimObjectAccess access;
    private final ObjectMapper objectMapper;

    public SimRunEventPublisher(SimObjectAccess access, ObjectMapper objectMapper) {
        this.access = access;
        this.objectMapper = objectMapper;
    }

    public void publishCompleted(String modelPath, UUID runId, SimResults results) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("runId", runId != null ? runId.toString() : "");
        row.put("status", "COMPLETED");
        row.put("resultsHash", results != null ? results.resultsHash() : "");
        row.put("error", "");
        row.put("kpiJson", toJson(results != null ? results.kpi() : Map.of()));
        fire(modelPath, RUN_COMPLETED, row);
    }

    public void publishFailed(String modelPath, UUID runId, String error) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("runId", runId != null ? runId.toString() : "");
        row.put("status", "FAILED");
        row.put("resultsHash", "");
        row.put("error", error != null ? error : "");
        row.put("kpiJson", "{}");
        fire(modelPath, RUN_FAILED, row);
    }

    /**
     * Optional deviation signal when plan/fact compare exceeds a threshold (caller decides).
     */
    public void publishForecastDeviation(String modelPath, UUID runId, Map<String, Object> detail) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("runId", runId != null ? runId.toString() : "");
        row.put("status", "DEVIATION");
        row.put("resultsHash", detail != null ? String.valueOf(detail.getOrDefault("resultsHash", "")) : "");
        row.put("error", detail != null ? String.valueOf(detail.getOrDefault("message", "")) : "");
        Object kpi = detail != null ? detail.getOrDefault("kpiJson", "{}") : "{}";
        row.put("kpiJson", kpi instanceof String s ? s : toJson(kpi));
        fire(modelPath, FORECAST_DEVIATION, row);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value != null ? value : Map.of());
        } catch (Exception ex) {
            return "{}";
        }
    }

    private void fire(String modelPath, String eventName, Map<String, Object> row) {
        if (modelPath == null || modelPath.isBlank()) {
            return;
        }
        try {
            access.fireAutomation(modelPath, eventName, DataRecord.single(EVENT_SCHEMA, row));
        } catch (RuntimeException ex) {
            // Events are best-effort for runs: do not fail the job if no subscribers / journal off.
            log.debug("sim event {} on {} skipped: {}", eventName, modelPath, ex.toString());
        }
    }
}
