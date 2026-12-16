package com.ispf.server.function;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.sim.SimExperimentService;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Built-in hub function to start a sim run via BFF ({@code /api/v1/bff/invoke}).
 * Host must be SINGLETON/INSTANCE (not DEVICE) per ADR-0060.
 */
@Component
public class SimRunFunctionHandler implements FunctionHandler {

    private static final DataSchema OUT = DataSchema.builder("simRunResult")
            .field("error_code", FieldType.STRING)
            .field("error_message", FieldType.STRING)
            .field("runId", FieldType.STRING)
            .field("jobId", FieldType.STRING)
            .field("status", FieldType.STRING)
            .build();

    private final ObjectManager objectManager;
    private final SimExperimentService experimentService;

    public SimRunFunctionHandler(ObjectManager objectManager, SimExperimentService experimentService) {
        this.objectManager = objectManager;
        this.experimentService = experimentService;
    }

    @Override
    public boolean supports(String objectPath, String functionName) {
        if (!"sim_run".equals(functionName) && !"simRun".equals(functionName)) {
            return false;
        }
        PlatformObject node = objectManager.tree().findByPath(objectPath).orElse(null);
        return node != null && node.functions().containsKey(functionName);
    }

    @Override
    public DataRecord invoke(String objectPath, String functionName, DataRecord input) {
        Map<String, Object> in = input != null ? input.firstRow() : Map.of();
        String modelPath = String.valueOf(in.getOrDefault("modelPath", ""));
        if (modelPath.isBlank()) {
            throw new IllegalArgumentException("modelPath is required");
        }
        boolean async = !Boolean.FALSE.equals(in.get("async"));
        Long seed = in.get("seed") instanceof Number n ? n.longValue() : null;
        @SuppressWarnings("unchecked")
        Map<String, Double> params = in.get("params") instanceof Map<?, ?> m
                ? (Map<String, Double>) m
                : Map.of();
        Map<String, Object> result = experimentService.createAndQueueRun(modelPath, params, seed, "bff", async);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("error_code", "OK");
        out.put("error_message", "");
        out.put("runId", String.valueOf(result.getOrDefault("runId", "")));
        out.put("jobId", String.valueOf(result.getOrDefault("jobId", "")));
        out.put("status", String.valueOf(result.getOrDefault("status", "")));
        return DataRecord.single(OUT, out);
    }
}
