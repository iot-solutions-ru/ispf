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

/** Queue / in-system observation helpers for a replication. */
final class ReplicationStatsSupport {

    private final CompiledSimModel model;

    ReplicationStatsSupport(CompiledSimModel model) {
        this.model = model;
    }

    void updateInSystem(ReplicationContext ctx, long now) {
    ctx.stats.timeWeighted("inSystem").setLevel(now, ctx.entities.liveCount());
}

    void updateQueueStats(ReplicationContext ctx, long now, String poolId) {
    ResourcePool touched = poolId != null ? ctx.pools.get(poolId) : null;
    if (touched != null) {
        ctx.stats.timeWeighted("queue." + poolId).setLevel(now, touched.queueLength());
    }
    int sum = 0;
    for (ResourcePool p : ctx.pools.values()) {
        sum += p.queueLength();
    }
    ctx.stats.timeWeighted("queueLen").setLevel(now, sum);
}

    void observeQueueWait(Entity entity, ReplicationContext ctx, long now) {
    Object start = entity.get("queueWaitStartTick");
    double waitMin = 0.0;
    if (start instanceof Number n) {
        waitMin = Math.max(0.0, (now - n.longValue()) / model.ticksPerMinute());
    }
    ctx.stats.observation("queueWait").observe(waitMin);
    entity.set("queueWaitStartTick", null);
    // Clear pool wait markers on grant so later Hold/weather HOLD_CHECKs are not misrouted.
    entity.set("waitingPool", null);
    entity.set("waitingSeq", null);
}

}
