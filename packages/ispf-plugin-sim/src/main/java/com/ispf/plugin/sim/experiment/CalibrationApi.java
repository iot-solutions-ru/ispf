package com.ispf.plugin.sim.experiment;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Stub response shape for future parameter calibration against observations (E3+).
 */
public final class CalibrationApi {

    private CalibrationApi() {
    }

    public static Map<String, Object> submitCalibration(Map<String, Object> request) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "STUB");
        out.put("message", "Calibration is not implemented; use CRN paired comparison and sensitivity tables for now.");
        out.put("receivedKeys", request != null ? request.keySet() : Map.of());
        return out;
    }
}