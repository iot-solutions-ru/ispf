package com.ispf.plugin.sim.twin;

import com.ispf.plugin.sim.engine.SimResults;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * End-of-window state exported for the next rolling-horizon window:
 * store levels → {@code initState}, resource capacities → {@code {id}Count} params.
 */
public final class WarmStartState {

    private final Map<String, Object> initState;
    private final Map<String, Double> params;

    public WarmStartState(Map<String, Object> initState, Map<String, Double> params) {
        this.initState = initState == null ? Map.of() : Map.copyOf(initState);
        this.params = params == null ? Map.of() : Map.copyOf(params);
    }

    public Map<String, Object> initState() {
        return initState;
    }

    public Map<String, Double> params() {
        return params;
    }

    public boolean isEmpty() {
        return initState.isEmpty() && params.isEmpty();
    }

    /**
     * Extracts store {@code store.<id>.tons} into init keys {@code <id>} and
     * {@code resource.<id>.capacity} into params {@code <id>Count}.
     */
    public static WarmStartState fromResults(SimResults results) {
        Map<String, Object> init = new LinkedHashMap<>();
        Map<String, Double> params = new LinkedHashMap<>();
        if (results == null || results.entityStats() == null) {
            return new WarmStartState(init, params);
        }
        for (var e : results.entityStats().entrySet()) {
            String key = e.getKey();
            Object raw = e.getValue();
            if (!(raw instanceof Number n)) {
                continue;
            }
            if (key.startsWith("store.") && key.endsWith(".tons")) {
                String storeId = key.substring("store.".length(), key.length() - ".tons".length());
                if (!storeId.isBlank()) {
                    init.put(storeId, n.doubleValue());
                }
            } else if (key.startsWith("resource.") && key.endsWith(".capacity")) {
                String resourceId = key.substring("resource.".length(), key.length() - ".capacity".length());
                if (!resourceId.isBlank()) {
                    params.put(resourceId + "Count", n.doubleValue());
                }
            }
        }
        return new WarmStartState(init, params);
    }

    /**
     * Merges optional live-state inputs under this warm-start.
     * Live values fill missing keys; warm-start wins on collisions so store/resource
     * carry is not stomped when the same snapshot is reapplied each window.
     */
    public WarmStartState mergeOverlay(Map<String, Double> liveParams, Map<String, Object> liveInit) {
        Map<String, Double> mergedParams = new LinkedHashMap<>();
        if (liveParams != null) {
            mergedParams.putAll(liveParams);
        }
        mergedParams.putAll(params);
        Map<String, Object> mergedInit = new LinkedHashMap<>();
        if (liveInit != null) {
            mergedInit.putAll(liveInit);
        }
        mergedInit.putAll(initState);
        return new WarmStartState(mergedInit, mergedParams);
    }
}
