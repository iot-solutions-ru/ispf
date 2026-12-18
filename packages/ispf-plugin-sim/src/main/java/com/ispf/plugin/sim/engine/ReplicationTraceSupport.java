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

/** Zone / pose / live-control / animation frame helpers. */
final class ReplicationTraceSupport {

    private final CompiledSimModel model;
    private final int zoneCapacity;
    private final int poseCapacity;

    ReplicationTraceSupport(CompiledSimModel model) {
        this.model = model;
        zoneCapacity = capacity(model.outputs().get("zoneTraceLimit"));
        poseCapacity = capacity(model.outputs().get("poseTraceLimit"));
    }

    // Keep one overflow row so truncation is observable even at the capture limit.
    static int capacity(Object request) {
        return request instanceof Number n ? Math.clamp(n.intValue(), 50_000, 150_000) : 50_000;
    }

    static String zoneOf(CompiledSimModel.BlockDef block) {
    return block.zone() != null ? block.zone() : block.id();
}

    void recordZone(List<Map<String, Object>> trace, long now, Entity entity, String zone, String action) {
    // Caller must pass ctx.zoneTrace only when tracing is enabled; defensive size cap remains.
    if (trace.size() > zoneCapacity) {
        return;
    }
    Map<String, Object> row = new HashMap<>(8);
    row.put("t", now);
    row.put("entityId", entity.id());
    row.put("type", entity.typeId());
    row.put("zone", zone);
    row.put("action", action);
    trace.add(row);
}

    void recordZone(ReplicationContext ctx, long now, Entity entity, String zone, String action) {
    if (!ctx.traceZones) {
        return;
    }
    recordZone(ctx.zoneTrace, now, entity, zone, action);
}

    void recordPoseAtNode(
        ReplicationContext ctx, long now, Entity entity, SimNetwork net, String nodeId, String action
) {
    if (!ctx.tracePoses || net == null || nodeId == null || nodeId.isBlank()) {
        return;
    }
    if (ctx.poseTrace.size() > poseCapacity) {
        return;
    }
    SimNetwork.Node node = net.node(nodeId);
    if (node == null) {
        return;
    }
    Map<String, Object> row = new LinkedHashMap<>(10);
    row.put("t", now);
    row.put("entityId", entity.id());
    row.put("type", entity.typeId());
    row.put("x", node.x);
    row.put("y", node.y);
    row.put("node", nodeId);
    row.put("action", action);
    Object seg = entity.get("currentSegment");
    if (seg != null) {
        row.put("segment", String.valueOf(seg));
    }
    if (entity.get("unitIds") != null) {
        row.put("unitIds", String.valueOf(entity.get("unitIds")));
    }
    ctx.poseTrace.add(row);
    entity.set("pose.x", node.x);
    entity.set("pose.y", node.y);
    entity.set("pose.node", nodeId);
}

    /** Pose at the entity's last coordinates, including named units held at that moment. */
    void recordHeldPose(ReplicationContext ctx, long now, Entity entity) {
        if (!ctx.tracePoses || ctx.poseTrace.size() > poseCapacity) {
            return;
        }
        if (!(entity.get("pose.x") instanceof Number x) || !(entity.get("pose.y") instanceof Number y)) {
            return;
        }
        Map<String, Object> row = new LinkedHashMap<>(10);
        row.put("t", now);
        row.put("entityId", entity.id());
        row.put("type", entity.typeId());
        row.put("x", x.doubleValue());
        row.put("y", y.doubleValue());
        row.put("action", "seize");
        if (entity.get("pose.node") != null) {
            row.put("node", String.valueOf(entity.get("pose.node")));
        }
        if (entity.get("unitIds") != null) {
            row.put("unitIds", String.valueOf(entity.get("unitIds")));
        }
        ctx.poseTrace.add(row);
    }

    /**
     * Frames contain changes since the previous frame. Sampling individual ticks loses a moving
     * entity's last update when it falls between two sample boundaries. Fold every tick in the
     * interval, retaining the newest row for each entity and the original tick for drill-down.
     */
    static List<Map<String, Object>> buildAnimationFrames(
            List<Map<String, Object>> poseTrace, int maxFrames
    ) {
        if (poseTrace.isEmpty() || maxFrames <= 0) {
            return List.of();
        }
        Map<Long, Map<Integer, Map<String, Object>>> byTick = new LinkedHashMap<>();
        for (Map<String, Object> row : poseTrace) {
            long t = row.get("t") instanceof Number n ? n.longValue() : 0L;
            int eid = row.get("entityId") instanceof Number n ? n.intValue() : -1;
            byTick.computeIfAbsent(t, k -> new LinkedHashMap<>()).put(eid, row);
        }
        List<Long> ticks = new ArrayList<>(byTick.keySet());
        int count = Math.min(maxFrames, ticks.size());
        List<Map<String, Object>> frames = new ArrayList<>(count);
        int next = 0;
        for (int i = 0; i < count; i++) {
            int end = count == 1 ? ticks.size() - 1
                    : (int) Math.round((double) i * (ticks.size() - 1) / (count - 1));
            Map<Integer, Map<String, Object>> latest = new LinkedHashMap<>();
            while (next <= end) {
                latest.putAll(byTick.get(ticks.get(next++)));
            }
            List<Map<String, Object>> entities = new ArrayList<>(latest.size());
            for (Map<String, Object> row : latest.values()) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("id", row.get("entityId"));
                e.put("x", row.get("x"));
                e.put("y", row.get("y"));
                e.put("type", row.get("type"));
                e.put("poseTick", row.get("t"));
                for (String field : List.of("node", "action", "segment", "unitIds")) {
                    if (row.get(field) != null) {
                        e.put(field, row.get(field));
                    }
                }
                entities.add(e);
            }
            Map<String, Object> frame = new LinkedHashMap<>();
            frame.put("t", ticks.get(end));
            frame.put("entities", entities);
            frames.add(frame);
        }
        return frames;
    }

    void publishLiveControl(ReplicationContext ctx, long now, RunControl runControl) {
    List<Map<String, Object>> entities = new ArrayList<>();
    for (Entity e : ctx.entities.liveSnapshot()) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", e.id());
        row.put("type", e.typeId());
        String blockId = e.currentBlockId();
        if (blockId != null) {
            row.put("block", blockId);
        }
        Object state = e.get("statechart.state");
        if (state != null) {
            row.put("state", state);
        }
        Object x = e.get("pose.x");
        Object y = e.get("pose.y");
        if (x instanceof Number nx) {
            row.put("x", nx.doubleValue());
        }
        if (y instanceof Number ny) {
            row.put("y", ny.doubleValue());
        }
        entities.add(row);
    }
    Map<String, Object> poses = new LinkedHashMap<>();
    poses.put("t", now);
    poses.put("entities", entities);
    runControl.publishPoses(poses);

    Integer inspectId = runControl.inspectEntityId();
    if (inspectId == null) {
        runControl.publishInspect(Map.of());
        return;
    }
    Entity target = ctx.entities.get(inspectId);
    if (target == null || target.isDisposed()) {
        runControl.publishInspect(Map.of("entityId", inspectId, "missing", true));
        return;
    }
    Map<String, Object> snap = new LinkedHashMap<>();
    snap.put("entityId", target.id());
    snap.put("type", target.typeId());
    String blockId = target.currentBlockId();
    if (blockId != null) {
        snap.put("block", blockId);
    }
    Object state = target.get("statechart.state");
    if (state != null) {
        snap.put("state", state);
    }
    snap.put("t", now);
    snap.put("attrs", new LinkedHashMap<>(target.attrs()));
    runControl.publishInspect(snap);
}

}
