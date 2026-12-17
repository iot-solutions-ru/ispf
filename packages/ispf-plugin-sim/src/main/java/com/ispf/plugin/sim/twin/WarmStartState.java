package com.ispf.plugin.sim.twin;

import com.ispf.plugin.sim.engine.SimResults;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * End-of-window state exported for the next rolling-horizon window:
 * store levels → {@code initState}, resource capacities → {@code {id}Count} params,
 * in-process entities → {@code initState.inProcess}.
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
     * Prefer {@link #fromResults(SimResults, Map)} when the model declares named
     * {@code resourceCapacityParams} so Replication applies the carried capacity.
     */
    public static WarmStartState fromResults(SimResults results) {
        return fromResults(results, Map.of());
    }

    /**
     * Like {@link #fromResults(SimResults)}, and also writes each resource's capacity
     * under its compiled named param (e.g. {@code craneCount}) when
     * {@code resourceCapacityParams} maps {@code resourceId → paramName}.
     * Replication prefers the named param over {@code {id}Count}, so warm-start must
     * populate that key or later windows keep the model default / live capacity.
     */
    public static WarmStartState fromResults(SimResults results, Map<String, String> resourceCapacityParams) {
        Map<String, Object> init = new LinkedHashMap<>();
        Map<String, Double> params = new LinkedHashMap<>();
        Map<String, String> named = resourceCapacityParams == null ? Map.of() : resourceCapacityParams;
        if (results == null || results.entityStats() == null) {
            return new WarmStartState(init, params);
        }
        Object carried = results.entityStats().get("inProcess");
        if (carried instanceof List<?> list && !list.isEmpty()) {
            init.put("inProcess", list);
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
                    double capacity = n.doubleValue();
                    params.put(resourceId + "Count", capacity);
                    String paramName = named.get(resourceId);
                    if (paramName != null && !paramName.isBlank()) {
                        params.put(paramName, capacity);
                    }
                }
            }
        }
        return new WarmStartState(init, params);
    }

    /**
     * Merges optional live-state inputs under this warm-start with {@link WarmStartCollisionMode#CARRY_WINS}.
     * Live values fill missing keys; warm-start wins on collisions so store/resource
     * carry is not stomped when the same snapshot is reapplied each window.
     */
    public WarmStartState mergeOverlay(Map<String, Double> liveParams, Map<String, Object> liveInit) {
        return mergeOverlay(liveParams, liveInit, WarmStartCollisionMode.CARRY_WINS);
    }

    /**
     * Merges optional live-state inputs with this warm-start under {@code mode}.
     * <ul>
     *   <li>{@link WarmStartCollisionMode#CARRY_WINS} — live first, carry overwrites collisions</li>
     *   <li>{@link WarmStartCollisionMode#LIVE_WINS} — carry first, live overwrites collisions</li>
     * </ul>
     */
    public WarmStartState mergeOverlay(
            Map<String, Double> liveParams,
            Map<String, Object> liveInit,
            WarmStartCollisionMode mode
    ) {
        WarmStartCollisionMode effective = mode != null ? mode : WarmStartCollisionMode.CARRY_WINS;
        Map<String, Double> mergedParams = new LinkedHashMap<>();
        Map<String, Object> mergedInit = new LinkedHashMap<>();
        if (effective == WarmStartCollisionMode.LIVE_WINS) {
            mergedParams.putAll(params);
            if (liveParams != null) {
                mergedParams.putAll(liveParams);
            }
            mergedInit.putAll(initState);
            if (liveInit != null) {
                mergedInit.putAll(liveInit);
            }
        } else {
            if (liveParams != null) {
                mergedParams.putAll(liveParams);
            }
            mergedParams.putAll(params);
            if (liveInit != null) {
                mergedInit.putAll(liveInit);
            }
            mergedInit.putAll(initState);
        }
        return new WarmStartState(mergedInit, mergedParams);
    }
}
