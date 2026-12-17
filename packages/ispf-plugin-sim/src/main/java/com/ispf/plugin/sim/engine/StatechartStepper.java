package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.Entity;
import com.ispf.plugin.sim.EntityManager;
import com.ispf.plugin.sim.EventCalendar;
import com.ispf.plugin.sim.EventKinds;
import com.ispf.plugin.sim.abm.AgentMailbox;
import com.ispf.plugin.sim.abm.SimMessage;
import com.ispf.plugin.sim.abm.Statechart;
import com.ispf.plugin.sim.abm.StatechartRuntime;
import com.ispf.plugin.sim.distribution.Distribution;
import com.ispf.plugin.sim.distribution.WeatherMarkov;
import com.ispf.plugin.sim.network.SimNetwork;
import com.ispf.plugin.sim.resource.ResourcePool;
import com.ispf.plugin.sim.resource.ShiftCalendar;
import com.ispf.plugin.sim.rng.SimRandom;
import com.ispf.plugin.sim.sd.CompiledSystemDynamics;
import com.ispf.plugin.sim.sd.HybridSdBridge;
import com.ispf.plugin.sim.sd.SdIntegrator;
import com.ispf.plugin.sim.sd.SdModel;
import com.ispf.plugin.sim.stats.SimStatistics;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;

/** ABM statechart attach / deliver / guard / SD coupling. */
final class StatechartStepper {

    private final CompiledSimModel model;
    private final DesBlockEngine blocks;

    StatechartStepper(CompiledSimModel model, DesBlockEngine blocks) {
        this.model = model;
        this.blocks = blocks;
    }

    void attachStatechart(Entity entity, String agentType, ReplicationContext ctx, long now) {
    String chartId = model.agentStatecharts().get(agentType);
    if (chartId == null) {
        return;
    }
    Statechart chart = model.statecharts().get(chartId);
    if (chart == null) {
        return;
    }
    StatechartRuntime rt = new StatechartRuntime(chart, new AgentMailbox(), guard ->
            evaluateStatechartGuard(guard, entity, ctx));
    ctx.statecharts.put(entity.id(), rt);
    if (rt.stepSpontaneous()) {
        ctx.stats.increment("statechart.transitions");
        applyStateTransitionSdCoupling(ctx, now);
    }
    entity.set("statechart", chartId);
    entity.set("statechart.state", rt.currentState());
}

    void deliverStatechartMessage(
        CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now
) {
    StatechartRuntime rt = ctx.statecharts.get(entity.id());
    if (rt == null) {
        return;
    }
    Object msg = block.raw().get("deliverMessage");
    if (msg == null) {
        msg = block.raw().get("postMessage");
    }
    if (msg != null) {
        String type = String.valueOf(msg);
        if (!type.isBlank() && !"null".equals(type)) {
            if (rt.onMessage(SimMessage.of(type))) {
                ctx.stats.increment("statechart.transitions");
                applyStateTransitionSdCoupling(ctx, now);
            }
        }
    } else if (rt.stepSpontaneous()) {
        ctx.stats.increment("statechart.transitions");
        applyStateTransitionSdCoupling(ctx, now);
    }
    entity.set("statechart.state", rt.currentState());
}

/**
 * When {@code desCoupling.onStateTransition} is set, apply stock deltas through the hybrid
 * bridge after a successful ABM/statechart transition. SD time must already match {@code now}
 * (Replication integrates before handling DES events that deliver messages).
 */
    void applyStateTransitionSdCoupling(ReplicationContext ctx, long now) {
    if (ctx.sdBridge == null || ctx.sdSpec == null || !ctx.sdSpec.hasOnStateTransitionCoupling()) {
        return;
    }
    double simTime = now / model.ticksPerMinute();
    // Ensure continuous state is current if attach/spontaneous fires before the DES integrate gate.
    if (ctx.sdIntegrator != null && ctx.sdModel != null
            && Double.compare(ctx.sdModel.timeMinutes(), simTime) != 0) {
        ctx.sdIntegrator.integrateTo(ctx.sdModel, simTime);
    }
    ctx.sdBridge.onDesEvent(simTime, "stateTransition", ctx.sdSpec.onStateTransitionDeltas());
}

    boolean evaluateStatechartGuard(String guard, Entity entity, ReplicationContext ctx) {
    if (guard == null || guard.isBlank()) {
        return true;
    }
    try {
        Object out = blocks.evalCel(guard, entity, ctx, ctx.now);
        if (out instanceof Boolean b) {
            return b;
        }
        if (out == null) {
            return false;
        }
        String s = String.valueOf(out);
        return !"false".equalsIgnoreCase(s) && !"0".equals(s) && !s.isBlank();
    } catch (Exception ignored) {
        Object attr = entity.get(guard);
        if (attr instanceof Boolean b) {
            return b;
        }
        return attr != null && !"false".equalsIgnoreCase(String.valueOf(attr));
    }
}

}
