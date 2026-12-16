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
 * Executes a {@link RollingHorizonPlan} by re-running the compiled model once per window with re-seeded RNG
 * and optional live-state inputs per window index.
 */
public final class RollingHorizonRunner {

    private final CompiledSimModel model;

    public RollingHorizonRunner(CompiledSimModel model) {
        this.model = model;
    }

    /**
     * Runs each window; {@code liveStateAtWindow} may return null to use model defaults only.
     */
    public List<WindowRunResult> run(
            RollingHorizonPlan plan,
            IntFunction<LiveStateMapper.LiveStateRunInputs> liveStateAtWindow,
            AtomicBoolean cancel
    ) {
        List<WindowRunResult> results = new ArrayList<>();
        Replication replication = new Replication(model);
        for (int i = 0; i < plan.windowCount(); i++) {
            if (cancel != null && cancel.get()) {
                break;
            }
            long seed = plan.forecastSeedForWindow(i);
            LiveStateMapper.LiveStateRunInputs inputs = liveStateAtWindow != null
                    ? liveStateAtWindow.apply(i)
                    : null;
            Map<String, Double> params = inputs != null ? inputs.params() : Map.of();
            Map<String, Object> init = inputs != null ? inputs.initState() : Map.of();
            SimResults sim = replication.run(seed, params, init, cancel);
            results.add(new WindowRunResult(i, plan.window(i), seed, sim));
        }
        return List.copyOf(results);
    }

    public record WindowRunResult(int windowIndex, RollingHorizonWindow window, long forecastSeed, SimResults results) {

        public Map<String, Object> summaryStub() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("windowIndex", windowIndex);
            out.put("forecastSeed", forecastSeed);
            out.put("startOffsetMinutes", window.startOffsetMinutes());
            out.put("durationMinutes", window.durationMinutes());
            out.put("kpi", results.kpi());
            return Map.copyOf(out);
        }
    }
}