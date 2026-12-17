package com.ispf.plugin.sim.twin;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.Replication;
import com.ispf.plugin.sim.engine.SimResults;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntFunction;

/**
 * Executes a {@link RollingHorizonPlan} with per-window horizon override and optional
 * warm-start: each window's DES horizon is {@link RollingHorizonWindow#durationMinutes()},
 * and end-of-window store levels (plus resource capacities as {@code {id}Count} params)
 * seed the next window's {@code initState}/{@code params}.
 * <p>
 * Each window starts at {@link RollingHorizonWindow#startOffsetMinutes()} so shift calendars
 * stay on one clock. In-process entities are carried when warm-start is on. When both
 * warm-start carry and live-state inputs are present, collision resolution follows
 * {@link WarmStartCollisionMode} (default {@link WarmStartCollisionMode#CARRY_WINS}).
 */
public final class RollingHorizonRunner {

    private final CompiledSimModel model;
    private final boolean warmStart;
    private final WarmStartCollisionMode collisionMode;

    public RollingHorizonRunner(CompiledSimModel model) {
        this(model, true);
    }

    public RollingHorizonRunner(CompiledSimModel model, boolean warmStart) {
        this(model, warmStart, WarmStartCollisionMode.CARRY_WINS);
    }

    public RollingHorizonRunner(
            CompiledSimModel model,
            boolean warmStart,
            WarmStartCollisionMode collisionMode
    ) {
        this.model = model;
        this.warmStart = warmStart;
        this.collisionMode = collisionMode != null ? collisionMode : WarmStartCollisionMode.CARRY_WINS;
    }

    public WarmStartCollisionMode collisionMode() {
        return collisionMode;
    }

    /**
     * Runs each window with horizon = window {@code durationMinutes}.
     * When warm-start is enabled, window {@code i+1} inherits store/resource state from window {@code i}.
     * {@code cancel} may be set by the caller at any time; checked before each window and inside DES.
     */
    public List<WindowRunResult> run(
            RollingHorizonPlan plan,
            IntFunction<LiveStateMapper.LiveStateRunInputs> liveStateAtWindow,
            AtomicBoolean cancel
    ) {
        List<WindowRunResult> results = new ArrayList<>();
        Replication replication = new Replication(model);
        WarmStartState carry = null;
        for (int i = 0; i < plan.windowCount(); i++) {
            if (cancel != null && cancel.get()) {
                break;
            }
            long seed = plan.forecastSeedForWindow(i);
            LiveStateMapper.LiveStateRunInputs inputs = liveStateAtWindow != null
                    ? liveStateAtWindow.apply(i)
                    : null;
            Map<String, Double> liveParams = inputs != null ? inputs.params() : Map.of();
            Map<String, Object> liveInit = inputs != null ? inputs.initState() : Map.of();
            boolean usedCarry = warmStart && carry != null && !carry.isEmpty();
            Map<String, Double> params;
            Map<String, Object> init;
            if (usedCarry) {
                WarmStartState merged = carry.mergeOverlay(liveParams, liveInit, collisionMode);
                params = merged.params();
                init = merged.initState();
            } else {
                params = liveParams;
                init = liveInit;
            }
            double horizonMinutes = plan.window(i).durationMinutes();
            double originMinutes = plan.window(i).startOffsetMinutes();
            SimResults sim = replication.run(seed, params, init, cancel, null, horizonMinutes, originMinutes);
            results.add(new WindowRunResult(i, plan.window(i), seed, sim, usedCarry));
            if (warmStart) {
                carry = WarmStartState.fromResults(sim, model.resourceCapacityParams());
            }
        }
        return List.copyOf(results);
    }

    public record WindowRunResult(
            int windowIndex,
            RollingHorizonWindow window,
            long forecastSeed,
            SimResults results,
            boolean warmStarted
    ) {

        public WindowRunResult(int windowIndex, RollingHorizonWindow window, long forecastSeed, SimResults results) {
            this(windowIndex, window, forecastSeed, results, false);
        }

        public Map<String, Object> summaryStub() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("windowIndex", windowIndex);
            out.put("forecastSeed", forecastSeed);
            out.put("startOffsetMinutes", window.startOffsetMinutes());
            out.put("durationMinutes", window.durationMinutes());
            out.put("kpi", results.kpi());
            out.put("horizonTicks", results.horizonTicks());
            out.put("warmStarted", warmStarted);
            out.put("independentSeededRun", !warmStarted);
            return Map.copyOf(out);
        }
    }
}
