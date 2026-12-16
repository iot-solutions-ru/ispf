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

    public void mirrorCompleted(String modelPath, UUID runId, SimResults results) {
        if (modelPath == null || modelPath.isBlank() || results == null) {
            return;
        }
        try {
            writeString(modelPath, VAR_LAST_RUN_STATUS, "COMPLETED");
            writeString(modelPath, SimForecastMixinBootstrap.VAR_LAST_RUN_ID,
                    runId != null ? runId.toString() : "");
            writeString(modelPath, SimForecastMixinBootstrap.VAR_LAST_RESULTS_HASH,
                    results.resultsHash() != null ? results.resultsHash() : "");
            String kpiJson;
            try {
                kpiJson = objectMapper.writeValueAsString(results.kpi() != null ? results.kpi() : Map.of());
            } catch (Exception ex) {
                kpiJson = "{}";
            }
            writeString(modelPath, SimForecastMixinBootstrap.VAR_KPI_JSON, kpiJson);
            Double primary = firstNumericKpi(results.kpi(), "throughput", "W", "avgWait", "departures");
            if (primary != null) {
                access.setSystemVariableValue(
                        modelPath,
                        SimForecastMixinBootstrap.VAR_FORECAST_VALUE,
                        DataRecord.single(DOUBLE_VALUE, Map.of("value", primary))
                );
            }
        } catch (RuntimeException ex) {
            log.debug("sim result mirror skipped for {}: {}", modelPath, ex.toString());
        }
    }

    public void mirrorFailed(String modelPath, UUID runId, String error) {
        if (modelPath == null || modelPath.isBlank()) {
            return;
        }
        try {
            writeString(modelPath, VAR_LAST_RUN_STATUS, "FAILED");
            writeString(modelPath, SimForecastMixinBootstrap.VAR_LAST_RUN_ID,
                    runId != null ? runId.toString() : "");
            Map<String, Object> kpi = new LinkedHashMap<>();
            kpi.put("error", error != null ? error : "");
            try {
                writeString(modelPath, SimForecastMixinBootstrap.VAR_KPI_JSON,
                        objectMapper.writeValueAsString(kpi));
            } catch (Exception ex) {
                writeString(modelPath, SimForecastMixinBootstrap.VAR_KPI_JSON, "{}");
            }
        } catch (RuntimeException ex) {
            log.debug("sim failure mirror skipped for {}: {}", modelPath, ex.toString());
        }
    }

    private void writeString(String modelPath, String variable, String value) {
        access.setSystemVariableValue(
                modelPath,
                variable,
                DataRecord.single(STRING_VALUE, Map.of("value", value != null ? value : ""))
        );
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
}
