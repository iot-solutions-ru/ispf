package com.ispf.plugin.sim.experiment;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Stub response shape for future simulation-based optimization (E3+).
 * Not an optimizer — documents the intended REST/library contract.
 */
public final class OptimizerApi {

    private OptimizerApi() {
    }

    public static Map<String, Object> submitPlan(Map<String, Object> request) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "STUB");
        out.put("message", "Simulation optimization is not implemented; use ExperimentRunner Monte Carlo / variation APIs.");
        out.put("receivedKeys", request != null ? request.keySet() : Map.of());
        return out;
    }
}