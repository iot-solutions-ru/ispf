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
 * Executes a {@link RollingHorizonPlan} as <strong>independent seeded replications</strong>
 * — one {@link Replication#run} per window, each starting at model time 0 with the compiled
 * model horizon (not the window duration).
 * <p>
 * Window {@code durationMinutes} / {@code startOffsetMinutes} are schedule metadata and
 * seed mix inputs only in this foundation; end-of-window state is <strong>not</strong>
 * carried into the next window. True rolling-horizon (window duration override + warm-start)
 * needs DES run-control changes beyond this library slice — see {@code docs/en/sim/e5-status.md}.
 */
public final class RollingHorizonRunner {

    private final CompiledSimModel model;

    public RollingHorizonRunner(CompiledSimModel model) {
        this.model = model;
    }

    /**
     * Runs each window as an independent replication; {@code liveStateAtWindow} may return null
     * to use model defaults only. Does not truncate to {@link RollingHorizonWindow#durationMinutes()}
     * or chain store/entity state across windows.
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
            out.put("independentSeededRun", true);
            return Map.copyOf(out);
        }
    }
}
