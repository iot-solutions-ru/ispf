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
import com.ispf.plugin.sim.network.SimNetwork;
import com.ispf.plugin.sim.resource.ResourcePool;
import com.ispf.plugin.sim.resource.ResourceUnit;
import com.ispf.plugin.sim.resource.ShiftCalendar;
import com.ispf.plugin.sim.rng.SimRandom;
import com.ispf.plugin.sim.sd.CompiledSystemDynamics;
import com.ispf.plugin.sim.sd.HybridSdBridge;
import com.ispf.plugin.sim.sd.SdIntegrator;
import com.ispf.plugin.sim.sd.SdModel;
import com.ispf.plugin.sim.stats.SimStatistics;

import java.math.BigDecimal;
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

/** DES block execution, resources, move, routing, and CEL helpers. */
final class DesBlockEngine {

    private final CompiledSimModel model;
    private final ReplicationStatsSupport stats;
    private final ReplicationTraceSupport traces;
    private StatechartStepper statecharts;

    DesBlockEngine(CompiledSimModel model) {
        this.model = model;
        this.stats = new ReplicationStatsSupport(model);
        this.traces = new ReplicationTraceSupport(model);
    }

    void bindStatecharts(StatechartStepper statecharts) {
        this.statecharts = statecharts;
    }

    ReplicationTraceSupport traces() { return traces; }
    ReplicationStatsSupport stats() { return stats; }
    StatechartStepper statecharts() { return statecharts; }

    void scheduleNextArrival(ReplicationContext ctx, CompiledSimModel.BlockDef source, long now) {
    if (arrivalTable(source) != null) {
        return; // historical table is scheduled once up front
    }
    // Optional gate for stochastic sources. Historical tables retain their explicit schedule.
    if (source.raw().get("enabledByParam") instanceof String key) {
        Double value = ctx.params.get(key);
        if (value == null || !Double.isFinite(value) || value < 0) {
            throw new IllegalArgumentException("Invalid enabledByParam " + key + " at " + source.id());
        }
        if (value == 0.0) {
            return;
        }
    }
    RandomGenerator r = ctx.rng.stream(source.id());
    String distId = source.delayDist();
    if (distId == null && source.raw().get("interarrival") instanceof String ia) {
        distId = ia.startsWith("dist.") ? ia.substring(5) : ia;
    }
    Distribution dist = distId != null ? model.distributions().get(distId) : null;
    double meanMin = source.delayConstantMinutes() > 0
            ? source.delayConstantMinutes()
            : (source.raw().get("interarrival") instanceof Number n
                    ? n.doubleValue()
                    : ctx.params.getOrDefault("arrivalMeanMin", 1.0));
    if (source.raw().get("interarrival") instanceof String ia && ia.startsWith("param.")) {
        meanMin = ctx.params.getOrDefault(ia.substring("param.".length()), meanMin);
    }
    // Schedule/Enter/Source may gate arrivals on a calendar (shift / laycan window).
    if (("Schedule".equals(source.type()) || "Enter".equals(source.type()) || "Source".equals(source.type()))
            && source.untilCalendar() != null) {
        ShiftCalendar cal = calendar(ctx, source.untilCalendar());
        if (cal != null && !cal.isOpen(now)) {
            scheduleCalendarWake(ctx, cal, now, model.indexOf(source.id()));
            return;
        }
    }
    double minutes = dist != null
            ? dist.sample(r)
            : Math.max(1e-9, -Math.log(Math.max(1e-16, r.nextDouble())) * meanMin);
    long dt = Math.max(1L, Math.round(minutes * model.ticksPerMinute()));
    long tick = now + dt;
    if (tick <= ctx.horizonTicks) {
        ctx.calendar.schedule(tick, EventKinds.ARRIVAL, model.indexOf(source.id()));
    }
}

/**
 * Historical / table Source: absolute arrival minutes listed on the block.
 * Preserves original row indices so attrs stay aligned after sorting by time.
 */
    ParsedArrivals arrivalTable(CompiledSimModel.BlockDef source) {
    Object mode = source.raw().get("mode");
    Object table = source.raw().get("arrivals");
    if (table == null) {
        table = source.raw().get("arrivalTable");
    }
    if (table == null && !"historical".equals(mode) && !"table".equals(mode)) {
        return null;
    }
    if (!(table instanceof List<?> rows) || rows.isEmpty()) {
        return new ParsedArrivals(List.of(), 0);
    }
    List<HistArrival> out = new ArrayList<>(rows.size());
    int skipped = 0;
    for (int i = 0; i < rows.size(); i++) {
        Object row = rows.get(i);
        double minutes;
        if (row instanceof Number n) {
            minutes = n.doubleValue();
        } else if (row instanceof Map<?, ?> m) {
            Object t = m.get("t");
            if (t == null) {
                t = m.get("minute");
            }
            if (t == null) {
                t = m.get("time");
            }
            Double parsed = coerceMinutes(t);
            if (parsed == null) {
                skipped++;
                continue;
            }
            minutes = parsed;
        } else if (row instanceof String s) {
            Double parsed = coerceMinutes(s);
            if (parsed == null) {
                skipped++;
                continue;
            }
            minutes = parsed;
        } else {
            skipped++;
            continue;
        }
        out.add(new HistArrival(Math.max(0L, Math.round(minutes * model.ticksPerMinute())), i));
    }
    out.sort(java.util.Comparator.comparingLong(HistArrival::tick));
    return new ParsedArrivals(out, skipped);
}

    void scheduleHistoricalArrivals(ReplicationContext ctx, CompiledSimModel.BlockDef source, ParsedArrivals parsed) {
    Integer idx = model.indexOf(source.id());
    if (idx == null) {
        return;
    }
    int scheduled = 0;
    for (HistArrival ha : parsed.rows()) {
        if (ha.tick() < ctx.timeOrigin || ha.tick() > ctx.horizonTicks) {
            continue;
        }
        // arg1 = original table row index (attrs); arg2 = tick echo.
        ctx.calendar.schedule(ha.tick(), EventKinds.ARRIVAL, idx, ha.rowIndex(), ha.tick());
        scheduled++;
    }
    ctx.stats.add("historical.arrivals." + source.id(), scheduled);
    if (parsed.skipped() > 0) {
        ctx.stats.add("historical.skipped." + source.id(), parsed.skipped());
        ctx.stats.add("historical.skipped", parsed.skipped());
    }
}

    void onArrival(EventCalendar.Event ev, ReplicationContext ctx, long now) {
    CompiledSimModel.BlockDef source = model.blocks().get(ev.arg0);
    // Calendar wake probes (arg1 == -1) must not create entities while the window is closed.
    if (ev.arg1 < 0
            || (("Schedule".equals(source.type()) || "Enter".equals(source.type()) || "Source".equals(source.type()))
            && source.untilCalendar() != null
            && arrivalTable(source) == null)) {
        ShiftCalendar cal = source.untilCalendar() != null ? calendar(ctx, source.untilCalendar()) : null;
        if (cal != null && !cal.isOpen(now)) {
            scheduleCalendarWake(ctx, cal, now, model.indexOf(source.id()));
            return;
        }
        if (ev.arg1 < 0) {
            // Window just opened — schedule a real stochastic arrival from here.
            scheduleNextArrival(ctx, source, now);
            return;
        }
    }
    // Optional finite system capacity (M/M/1/K-style loss): skip create when live ≥ K.
    int systemCap = source.raw().get("systemCapacity") instanceof Number n ? n.intValue() : 0;
    if (systemCap > 0 && ctx.entities.liveCount() >= systemCap) {
        ctx.stats.increment("lost." + (source.agentType() != null ? source.agentType() : "Entity"));
        ctx.stats.increment("lost");
        if (arrivalTable(source) == null) {
            scheduleNextArrival(ctx, source, now);
        }
        return;
    }
    String agent = source.agentType() != null ? source.agentType() : "Entity";
    Entity entity = ctx.entities.create(agent, now);
    stats.updateInSystem(ctx, now);
    Map<String, Object> defaults = model.agentDefaults().get(agent);
    if (defaults != null) {
        for (var e : defaults.entrySet()) {
            if (entity.get(e.getKey()) == null) {
                entity.set(e.getKey(), e.getValue());
            }
        }
    }
    if (entity.get("tons") == null) {
        entity.set("tons", ctx.params.getOrDefault("defaultTons", 70.0));
    }
    // Apply optional per-row attrs from historical arrival table (original row index in arg1)
    // before statechart attach so initial guards see arrival attributes.
    Object table = source.raw().get("arrivals");
    if (table == null) {
        table = source.raw().get("arrivalTable");
    }
    if (table instanceof List<?> rows && ev.arg1 >= 0 && ev.arg1 < rows.size()
            && rows.get(ev.arg1) instanceof Map<?, ?> row) {
        for (var e : row.entrySet()) {
            String key = String.valueOf(e.getKey());
            if ("t".equals(key) || "minute".equals(key) || "time".equals(key)) {
                continue;
            }
            entity.set(key, e.getValue());
        }
    }
    statecharts.attachStatechart(entity, agent, ctx, now);
    ctx.stats.increment("arrivals." + agent);
    ctx.stats.increment("arrivals");
    traces.recordZone(ctx, now, entity, traces.zoneOf(source), "create");
    if (arrivalTable(source) == null) {
        scheduleNextArrival(ctx, source, now);
    }
    enter(source.next() != null ? source.next() : nextLinear(source.id()), entity, ctx, now);
}

    record HistArrival(long tick, int rowIndex) {
}

    record ParsedArrivals(List<HistArrival> rows, int skipped) {
}

    static Double coerceMinutes(Object raw) {
    if (raw instanceof Number n) {
        return n.doubleValue();
    }
    if (raw instanceof String s) {
        String t = s.trim();
        if (t.isEmpty()) {
            return null;
        }
        if (t.endsWith("m") || t.endsWith("min")) {
            t = t.endsWith("min") ? t.substring(0, t.length() - 3) : t.substring(0, t.length() - 1);
        }
        try {
            return Double.parseDouble(t.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
    return null;
}

    void enter(String blockId, Entity entity, ReplicationContext ctx, long now) {
    if (entity == null || entity.isDisposed()) {
        return;
    }
    if (blockId == null) {
        ctx.entities.dispose(entity);
        return;
    }
    Integer idx = model.indexOf(blockId);
    if (idx == null) {
        ctx.entities.dispose(entity);
        return;
    }
    CompiledSimModel.BlockDef block = model.blocks().get(idx);
    entity.setCurrentBlockId(blockId);
    traces.recordZone(ctx, now, entity, traces.zoneOf(block), "enter");
    statecharts.deliverStatechartMessage(block, entity, ctx, now);

    switch (block.type()) {
        case "Sink", "Exit" -> disposeWithPassport(entity, block, ctx, now);
        case "Queue", "Enter", "Statistics", "Calendar", "Shift", "ResourcePool" ->
                enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
        case "Custom" -> enterCustom(block, entity, ctx, now, true);
        case "Delay", "Timeout", "Event" ->
                scheduleResume(ctx, now + delayTicks(block, entity, ctx, now), EventKinds.END_DELAY, entity, idx);
        case "Hold", "Gate" -> holdOrGate(block, entity, idx, ctx, now);
        case "Service", "ResourceTask" -> beginService(block, entity, idx, ctx, now);
        case "Seize" -> {
            if (seizeAll(block, entity, ctx, now)) {
                enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
            } else {
                entity.set("waitingBlock", block.id());
                entity.set("waitingKind", "seize");
            }
        }
        case "Release" -> {
            releaseEntityResource(entity, ctx, now);
            enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
        }
        case "SelectOutput" -> enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
        case "Store", "Inventory" -> store(block, entity, idx, ctx, now);
        case "Retrieve" -> {
            String sid = block.storeId() != null ? block.storeId() : block.id();
            double tons = entity.get("tons") instanceof Number n ? n.doubleValue() : 1.0;
            if (Boolean.TRUE.equals(block.raw().get("waitForStock"))) {
                if (!Double.isFinite(tons) || tons < 0) {
                    throw new IllegalArgumentException("Invalid withdrawal at " + block.id());
                }
                if (ctx.storeTons.getOrDefault(sid, 0.0) < tons) {
                    ctx.retrieveWaiters.computeIfAbsent(sid, k -> new ArrayDeque<>()).addLast(entity.id());
                    entity.set("waitingBlock", block.id());
                    entity.set("waitingKind", "retrieve");
                    entity.set("waitingBlockIdx", idx);
                    // A previously blocked delivery may now fit by supplying this order directly.
                    wakeStore(sid, ctx, now);
                    return;
                }
            }
            ctx.storeTons.put(sid, BigDecimal.valueOf(ctx.storeTons.getOrDefault(sid, 0.0))
                    .subtract(BigDecimal.valueOf(tons)).max(BigDecimal.ZERO).doubleValue());
            ctx.stats.timeWeighted("store." + sid).setLevel(now, ctx.storeTons.get(sid));
            wakeStore(sid, ctx, now);
            enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
        }
        case "MoveTo", "Transporter" -> startMove(block, entity, idx, ctx, now);
        case "TimeMeasureStart" -> {
            entity.setMeasureStartTick(now);
            entity.setMeasureName(block.id());
            enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
        }
        case "TimeMeasureEnd" -> {
            if (entity.measureStartTick() >= 0) {
                ctx.stats.observation(entity.measureName() != null ? entity.measureName() : block.id())
                        .observe((now - entity.measureStartTick()) / model.ticksPerMinute());
                entity.setMeasureStartTick(-1);
                entity.setMeasureName(null);
            }
            enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
        }
        case "Batch" -> batchEntity(block, entity, ctx, now);
        case "Assembler" -> assembleEntity(block, entity, ctx, now);
        case "Unbatch", "Split" -> splitEntity(block, entity, ctx, now);
        case "Combine", "Match" -> combineEntity(block, entity, ctx, now);
        case "Wait" -> waitSignal(block, entity, ctx, now);
        case "Signal" -> {
            signal(block, ctx, now);
            enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
        }
        case "Schedule", "Source" -> {
            // Arrival already scheduled; treat as pass-through if an entity lands here.
            enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
        }
        default -> enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
    }
}

    void disposeWithPassport(Entity entity, CompiledSimModel.BlockDef block, ReplicationContext ctx, long now) {
    ctx.stats.increment("departures." + entity.typeId());
    ctx.stats.increment("departures");
    double sojourn = (now - entity.createdTick()) / model.ticksPerMinute();
    ctx.stats.observation("sojourn").observe(sojourn);
    if (entity.measureStartTick() >= 0) {
        ctx.stats.observation(entity.measureName() != null ? entity.measureName() : "measured")
                .observe((now - entity.measureStartTick()) / model.ticksPerMinute());
    }
    if (ctx.sdBridge != null && ctx.sdSpec != null && ctx.sdSpec.hasOnSinkCoupling()) {
        double simTime = now / model.ticksPerMinute();
        ctx.sdBridge.onDesEvent(simTime, "sink", ctx.sdSpec.onSinkDeltas());
    }
    writePassport(entity, ctx, now, traces.zoneOf(block), "sink", null, sojourn);
    traces.recordZone(ctx, now, entity, traces.zoneOf(block), "sink");
    ctx.entities.dispose(entity);
    stats.updateInSystem(ctx, now);
}

/**
 * Absorbed Batch/Transporter followers never reach Sink — still export a passport + zone
 * row, release held resources, then dispose. Cargo tons stay on the lead.
 */
    void absorbFollower(
        Entity follower, Entity lead, CompiledSimModel.BlockDef block, ReplicationContext ctx, long now, String reason
) {
    releaseEntityResource(follower, ctx, now);
    releaseMoveHeld(follower, ctx, now);
    double sojourn = (now - follower.createdTick()) / model.ticksPerMinute();
    writePassport(follower, ctx, now, traces.zoneOf(block), reason, lead != null ? lead.id() : null, sojourn);
    traces.recordZone(ctx, now, follower, traces.zoneOf(block), reason);
    ctx.entities.dispose(follower);
}

    void writePassport(
        Entity entity,
        ReplicationContext ctx,
        long now,
        String zone,
        String disposition,
        Integer absorbedInto,
        double sojournMin
) {
    if (ctx.entityPassports.size() >= 20_000) {
        return;
    }
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("id", entity.id());
    row.put("type", entity.typeId());
    row.put("sojournMin", sojournMin);
    row.put("tons", entity.get("tons"));
    row.put("createdTick", entity.createdTick());
    row.put("departTick", now);
    row.put("zone", zone);
    row.put("disposition", disposition);
    if (absorbedInto != null) {
        row.put("absorbedInto", absorbedInto);
    }
    copyAttr(entity, row, "unitIds");
    copyAttr(entity, row, "crewIds");
    copyAttr(entity, row, "name");
    copyAttr(entity, row, "factHours");
    copyAttr(entity, row, "loaded0");
    copyAttr(entity, row, "batchMembers");
    copyAttr(entity, row, "batchSize");
    ctx.entityPassports.add(row);
}

/**
 * Passport entities still waiting in incomplete combine/batch/transporter queues.
 * Does <strong>not</strong> release seized resources — the run is over; releasing would
 * {@code grantWaiters} and resume blocks after the horizon.
 */
    void flushIncompleteCombineQueues(ReplicationContext ctx, long flushTick, String disposition) {
    for (var e : ctx.combineQueues.entrySet()) {
        Deque<Integer> q = e.getValue();
        if (q == null || q.isEmpty()) {
            continue;
        }
        Integer bIdx = model.indexOf(e.getKey());
        CompiledSimModel.BlockDef block = bIdx != null ? model.blocks().get(bIdx) : null;
        String zone = block != null ? traces.zoneOf(block) : e.getKey();
        while (!q.isEmpty()) {
            Entity ent = ctx.entities.get(q.removeFirst());
            if (ent == null || ent.isDisposed()) {
                continue;
            }
            double sojourn = (flushTick - ent.createdTick()) / model.ticksPerMinute();
            writePassport(ent, ctx, flushTick, zone, disposition, null, sojourn);
            traces.recordZone(ctx, flushTick, ent, zone, disposition);
            ctx.entities.dispose(ent);
        }
    }
}

/**
 * Passport any remaining live entities (resource/hold waiters, in-transit).
 * Passport + dispose only — no pool release / grantWaiters.
 */
    void flushLiveEntitiesAtHorizon(ReplicationContext ctx, long flushTick, String disposition) {
    for (Entity ent : ctx.entities.liveSnapshot()) {
        if (ent == null || ent.isDisposed()) {
            continue;
        }
        Object wb = ent.get("waitingBlock");
        String zone = wb != null ? String.valueOf(wb) : "horizon";
        double sojourn = (flushTick - ent.createdTick()) / model.ticksPerMinute();
        writePassport(ent, ctx, flushTick, zone, disposition, null, sojourn);
        traces.recordZone(ctx, flushTick, ent, zone, disposition);
        ctx.entities.dispose(ent);
    }
    for (Deque<Integer> q : ctx.combineQueues.values()) {
        if (q != null) {
            q.clear();
        }
    }
}

    void holdOrGate(CompiledSimModel.BlockDef block, Entity entity, int idx, ReplicationContext ctx, long now) {
    ShiftCalendar cal = block.untilCalendar() != null ? calendar(ctx, block.untilCalendar()) : null;
    if (cal != null && !cal.isOpen(now)) {
        long wake = cal.nextOpenTick(now);
        if (wake <= now) {
            wake = now + Math.max(1L, (long) model.ticksPerMinute());
        }
        entity.set("waitingBlock", block.id());
        entity.set("waitingKind", "hold");
        entity.set("waitingBlockIdx", idx);
        if (wake <= ctx.horizonTicks) {
            ctx.calendar.schedule(wake, EventKinds.HOLD_CHECK, entity.id(), idx, 0L);
        }
        return;
    }
    // weatherGate = required weather state; wait until that zone (or the default zone) matches.
    if (block.weatherGate() != null && ctx.weather != null
            && !block.weatherGate().equals(ctx.weather.state(block.weatherZone()))) {
        ctx.weatherWaiters.add(entity.id());
        entity.set("waitingBlock", block.id());
        entity.set("waitingKind", "weather");
        entity.set("waitingBlockIdx", idx);
        return;
    }
    boolean hasDelay = block.delayDist() != null || block.delayConstantMinutes() > 0
            || (block.raw().get("delay") instanceof String);
    if (!hasDelay) {
        enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
    } else {
        scheduleResume(ctx, now + Math.max(1L, delayTicks(block, entity, ctx, now)), EventKinds.END_DELAY, entity, idx);
    }
}

    private record Admission(CompiledSimModel.BlockDef block, Entity delivery, List<Entity> orders) {}

    void store(CompiledSimModel.BlockDef block, Entity entity, int idx, ReplicationContext ctx, long now) {
        String sid = block.storeId() != null ? block.storeId() : block.id();
        Admission accepted = admit(sid, block, entity, idx, ctx, now);
        if (accepted == null) return;
        if (!accepted.orders().isEmpty()) wakeStore(sid, ctx, now);
        finishAdmission(accepted, ctx, now);
    }

    private Admission admit(String sid, CompiledSimModel.BlockDef block, Entity entity, int idx,
                            ReplicationContext ctx, long now) {
        double tons = entity.get("tons") instanceof Number n ? n.doubleValue() : 1.0;
        double cap = ctx.storeCap.getOrDefault(sid, block.storeCapacityTons());
        // Plan the exchange before mutating stock. A delivery can satisfy a waiting
        // withdrawal in the same event, so only the remainder needs storage space.
        BigDecimal remaining = BigDecimal.valueOf(ctx.storeTons.getOrDefault(sid, 0.0)).add(BigDecimal.valueOf(tons));
        Deque<Integer> orders = ctx.retrieveWaiters.get(sid);
        List<Entity> filled = new ArrayList<>();
        if (orders != null) {
            for (var it = orders.iterator(); it.hasNext();) {
                Entity order = ctx.entities.get(it.next());
                if (order == null || order.isDisposed()) {
                    it.remove();
                    continue;
                }
                double demand = order.get("tons") instanceof Number n ? n.doubleValue() : 1.0;
                BigDecimal requested = BigDecimal.valueOf(demand);
                if (remaining.compareTo(requested) >= 0) {
                    remaining = remaining.subtract(requested);
                    filled.add(order);
                }
            }
        }
        if (cap > 0 && remaining.doubleValue() > cap) {
            ctx.storeWaiters.computeIfAbsent(sid, k -> new ArrayDeque<>()).addLast(entity.id());
            entity.set("waitingBlock", block.id());
            entity.set("waitingKind", "store");
            entity.set("waitingBlockIdx", idx);
            return null;
        }
        ctx.storeTons.put(sid, remaining.doubleValue());
        ctx.stats.timeWeighted("store." + sid).setLevel(now, remaining.doubleValue());
        // Detach all successful orders before entering downstream blocks, which can reenter this store.
        for (Entity order : filled) orders.removeFirstOccurrence(order.id());
        return new Admission(block, entity, filled);
    }

    private void finishAdmission(Admission accepted, ReplicationContext ctx, long now) {
        Entity entity = accepted.delivery();
        var block = accepted.block();
        for (Entity order : accepted.orders()) {
            var take = model.blocks().get((Integer) order.get("waitingBlockIdx"));
            order.set("waitingBlock", null);
            order.set("waitingKind", null);
            order.set("waitingBlockIdx", null);
            enter(resolveNext(take, order, ctx, now), order, ctx, now);
        }
        enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
    }

    void splitEntity(CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now) {
    int copies = Math.max(1, block.splitCount());
    String next = resolveNext(block, entity, ctx, now);
    enter(next, entity, ctx, now);
    for (int i = 1; i < copies; i++) {
        Entity child = ctx.entities.create(entity.typeId(), now);
        stats.updateInSystem(ctx, now);
        child.set("tons", entity.get("tons"));
        child.set("splitFrom", entity.id());
        ctx.stats.increment("arrivals." + child.typeId());
        enter(next, child, ctx, now);
    }
}

    void combineEntity(CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now) {
    assembleFromQueue(block, entity, ctx, now, Math.max(2, block.batchSize() > 0 ? block.batchSize() : 2));
}

/**
 * Batch accumulates distinct entities until size is reached, then releases one lead with
 * summed tons (same queue mechanics as Assembler/Combine). Size: batchSize/size, else
 * trailerCapacity, else 3.
 */
    void batchEntity(CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now) {
    int need = block.batchSize() > 0 ? block.batchSize()
            : (block.transporterCapacity() > 0 ? block.transporterCapacity() : 3);
    assembleFromQueue(block, entity, ctx, now, Math.max(1, need));
}

/** Assembler waits until {@code batchSize} parts arrive, then emits one assembled lead entity. */
    void assembleEntity(CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now) {
    assembleFromQueue(block, entity, ctx, now, Math.max(1, block.batchSize() > 0 ? block.batchSize() : 2));
}

    void assembleFromQueue(
        CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now, int need
) {
    Deque<Integer> q = ctx.combineQueues.computeIfAbsent(block.id(), k -> new ArrayDeque<>());
    q.addLast(entity.id());
    entity.set("batchKey", block.id());
    if (q.size() < need) {
        if (block.batchTimeoutMinutes() > 0 && q.size() == 1) {
            Integer idx = model.indexOf(block.id());
            if (idx != null) {
                long ticks = Math.max(1L, Math.round(block.batchTimeoutMinutes() * model.ticksPerMinute()));
                long epoch = ctx.batchEpoch.getOrDefault(block.id(), 0L);
                long when = now + ticks;
                if (when <= ctx.horizonTicks) {
                    ctx.calendar.schedule(when, EventKinds.BATCH_TIMEOUT, entity.id(), idx, epoch);
                }
            }
        }
        return;
    }
    bumpEpoch(ctx, block.id());
    List<Entity> batch = new ArrayList<>();
    while (!q.isEmpty() && batch.size() < need) {
        Entity e = ctx.entities.get(q.removeFirst());
        if (e != null && !e.isDisposed()) {
            batch.add(e);
        }
    }
    if (batch.isEmpty()) {
        return;
    }
    Entity lead = batch.getFirst();
    double tons = 0;
    boolean anyTons = false;
    for (Entity e : batch) {
        if (e.get("tons") instanceof Number n) {
            anyTons = true;
            tons += n.doubleValue();
        }
        if (e != lead) {
            absorbFollower(e, lead, block, ctx, now, "batched");
            remember(lead, "batchMembers", String.valueOf(e.id()));
        }
    }
    stats.updateInSystem(ctx, now);
    // Only set when cargo was present — Store treats missing tons as 1.0, not 0.
    if (anyTons) {
        lead.set("tons", tons);
    }
    lead.set("batchSize", batch.size());
    lead.set("assembled", true);
    enter(resolveNext(block, lead, ctx, now), lead, ctx, now);
}

    void waitSignal(CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now) {
    String sig = block.signalName() != null ? block.signalName() : block.id();
    ctx.waitersBySignal.computeIfAbsent(sig, k -> new HashSet<>()).add(entity.id());
    entity.set("waitingSignal", sig);
    entity.set("waitingBlock", block.id());
    entity.set("waitingKind", "signal");
}

    void signal(CompiledSimModel.BlockDef block, ReplicationContext ctx, long now) {
    String sig = block.signalName() != null ? block.signalName() : block.id();
    Set<Integer> waiters = ctx.waitersBySignal.getOrDefault(sig, Set.of());
    for (Integer id : List.copyOf(waiters)) {
        Entity waiter = ctx.entities.get(id);
        if (waiter == null || waiter.isDisposed()) {
            continue;
        }
        waiter.set("waitingSignal", null);
        String wb = waiter.get("waitingBlock") != null ? String.valueOf(waiter.get("waitingBlock")) : null;
        Integer wIdx = model.indexOf(wb);
        if (wIdx == null) {
            continue;
        }
        CompiledSimModel.BlockDef wbDef = model.blocks().get(wIdx);
        waiter.set("waitingBlock", null);
        waiter.set("waitingKind", null);
        enter(resolveNext(wbDef, waiter, ctx, now), waiter, ctx, now);
    }
    ctx.waitersBySignal.remove(sig);
}

/**
 * Custom block: optional attribute map ({@code set}) plus CEL {@code onEnter}.
 * <ul>
 *   <li>string block id → route there</li>
 *   <li>{@code false} → hold and re-evaluate on {@link EventKinds#HOLD_CHECK} each tick</li>
 *   <li>{@code true} / other → continue via next / CEL route</li>
 * </ul>
 */
    @SuppressWarnings("unchecked")
    void enterCustom(CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now, boolean initial) {
    // On HOLD_CHECK re-entry skip `set` so attrs are not re-applied every tick.
    if (initial) {
        Object setObj = block.raw().get("set");
        if (setObj instanceof Map<?, ?> setMap) {
            for (var e : setMap.entrySet()) {
                entity.set(String.valueOf(e.getKey()), e.getValue());
            }
        }
    }
    String onEnter = block.raw().get("onEnter") instanceof String s ? s : null;
    if (onEnter != null && !onEnter.isBlank()) {
        try {
            Object out = evalCel(onEnter, entity, ctx, now);
            if (out instanceof String next && model.indexOf(next) != null) {
                entity.set("waitingKind", null);
                entity.set("waitingBlock", null);
                enter(next, entity, ctx, now);
                return;
            }
            if (out instanceof Boolean b && !b) {
                Integer idx = model.indexOf(block.id());
                entity.set("waitingBlock", block.id());
                entity.set("waitingKind", "custom");
                if (idx != null) {
                    ctx.calendar.schedule(
                            now + Math.max(1L, (long) model.ticksPerMinute()),
                            EventKinds.HOLD_CHECK,
                            entity.id(),
                            idx,
                            0L
                    );
                }
                return;
            }
        } catch (Exception ignored) {
            // fall through to normal routing
        }
    }
    entity.set("waitingKind", null);
    entity.set("waitingBlock", null);
    enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
}

    void beginService(CompiledSimModel.BlockDef block, Entity entity, int idx, ReplicationContext ctx, long now) {
    List<String> resources = block.seizeResources() != null ? block.seizeResources() : List.of();
    if (resources.isEmpty()) {
        long delay = delayTicks(block, entity, ctx, now);
        int prio = resolveQueuePriority(block, entity, ctx, now);
        // ResourceTask may schedule with CEL priority so higher-priority work finishes first in the calendar.
        if ("ResourceTask".equals(block.type()) && prio != 0) {
            scheduleResume(ctx, now + delay, Math.max(1, EventCalendar.DEFAULT_PRIORITY - prio),
                    EventKinds.END_SERVICE, entity, idx);
        } else {
            scheduleResume(ctx, now + delay, EventKinds.END_SERVICE, entity, idx);
        }
        return;
    }
    if (seizeAll(block, entity, ctx, now)) {
        long delay = delayTicks(block, entity, ctx, now);
        int prio = resolveQueuePriority(block, entity, ctx, now);
        if ("ResourceTask".equals(block.type()) && prio != 0) {
            scheduleResume(ctx, now + delay, Math.max(1, EventCalendar.DEFAULT_PRIORITY - prio),
                    EventKinds.END_SERVICE, entity, idx);
        } else {
            scheduleResume(ctx, now + delay, EventKinds.END_SERVICE, entity, idx);
        }
    } else {
        entity.set("waitingBlock", block.id());
        entity.set("waitingKind", "service");
        entity.set("waitingBlockIdx", idx);
    }
}

/**
     * Units to take from one pool. {@code seizeUnits} applies to every resource.
     * {@code seizeUnitsParam} names a run parameter. {@code seizeUnitsByResource} overrides one pool
     * with a number or {@code param.<name>}. A count of 0 skips that pool.
     */
    static int seizeCount(CompiledSimModel.BlockDef block, String resource, ReplicationContext ctx) {
        Object byRes = block.raw().get("seizeUnitsByResource");
        if (byRes instanceof Map<?, ?> map && map.containsKey(resource)) {
            return nonNegativeCount(map.get(resource), ctx, block.seizeUnits());
        }
        Object param = block.raw().get("seizeUnitsParam");
        if (param instanceof String name && !name.isBlank()) {
            String key = name.startsWith("param.") ? name.substring("param.".length()) : name;
            Double value = ctx.params.get(key);
            if (value != null) {
                return Math.max(0, value.intValue());
            }
        }
        return Math.max(1, block.seizeUnits());
    }

    static int nonNegativeCount(Object value, ReplicationContext ctx, int fallback) {
        if (value instanceof Number n) {
            return Math.max(0, n.intValue());
        }
        if (value instanceof String s) {
            String text = s.trim();
            if (text.startsWith("param.")) {
                Double resolved = ctx.params.get(text.substring("param.".length()));
                if (resolved != null) {
                    return Math.max(0, resolved.intValue());
                }
            }
            try {
                return Math.max(0, (int) Double.parseDouble(text));
            } catch (NumberFormatException ex) {
                return Math.max(1, fallback);
            }
        }
        return Math.max(1, fallback);
    }

    static String formatCounts(Map<String, Integer> counts) {
        StringBuilder out = new StringBuilder();
        for (var entry : counts.entrySet()) {
            if (entry.getValue() == null || entry.getValue() <= 0) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append(',');
            }
            out.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return out.toString();
    }

    static int heldCount(Entity entity, String key, String resource, int fallback) {
        Object raw = entity.get(key);
        if (raw instanceof String s) {
            for (String part : s.split(",")) {
                int eq = part.indexOf('=');
                if (eq > 0 && part.substring(0, eq).equals(resource)) {
                    try {
                        return Math.max(1, Integer.parseInt(part.substring(eq + 1).trim()));
                    } catch (NumberFormatException ex) {
                        return Math.max(1, fallback);
                    }
                }
            }
        }
        return Math.max(1, fallback);
    }

/** Seize every listed resource (all-or-nothing). Enqueues on the first pool that cannot grant.
 *  Resources already held by the entity stay held and are kept on {@code seizedResources}. */
    boolean seizeAll(CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now) {
    List<String> resources = block.seizeResources() != null ? block.seizeResources() : List.of();
    if (resources.isEmpty()) {
        stats.observeQueueWait(entity, ctx, now);
        return true;
    }
    int priority = resolveQueuePriority(block, entity, ctx, now);
    Map<String, Integer> counts = new LinkedHashMap<>();
    if (entity.get("seizedUnitsByResource") instanceof String prev) {
        for (String part : prev.split(",")) {
            int eq = part.indexOf('=');
            if (eq > 0) {
                try {
                    counts.put(part.substring(0, eq), Integer.parseInt(part.substring(eq + 1).trim()));
                } catch (NumberFormatException ignored) {
                    // skip a corrupt fragment; the pool count still comes from seizedUnits
                }
            }
        }
    }
    List<String> got = new ArrayList<>();
    if (entity.get("seizedResources") instanceof String held && !held.isBlank()) {
        for (String part : held.split(",")) {
            if (!part.isBlank() && !got.contains(part)) {
                got.add(part);
            }
        }
    }
    final int keep = got.size();
    for (String res : resources) {
        if (got.contains(res)) {
            continue;
        }
        ResourcePool pool = ctx.pools.get(res);
        if (pool == null) {
            continue;
        }
        int units = seizeCount(block, res, ctx);
        if (units <= 0) {
            continue;
        }
        ShiftCalendar cal = resourceCalendar(ctx, res);
        if (cal != null && !cal.isOpen(now)) {
            rollbackSeized(got, keep, counts, entity, ctx, now);
            enqueueWaiting(pool, entity, units, priority, res, block, ctx, now, cal);
            return false;
        }
        if (!ctx.units.canAssign(res, units, now) || !pool.trySeizeImmediate(units)) {
            rollbackSeized(got, keep, counts, entity, ctx, now);
            enqueueWaiting(pool, entity, units, priority, res, block, ctx, now, null);
            return false;
        }
        List<ResourceUnit> named = ctx.units.assign(res, entity.id(), units, now);
        if (ctx.units.hasUnits(res) && named.size() < units) {
            pool.release(units, now, false);
            rollbackSeized(got, keep, counts, entity, ctx, now);
            enqueueWaiting(pool, entity, units, priority, res, block, ctx, now, null);
            return false;
        }
        rememberUnits(entity, named);
        counts.put(res, units);
        got.add(res);
    }
    syncHeldIds(entity, ctx);
    stats.observeQueueWait(entity, ctx, now);
    entity.set("seizedResources", String.join(",", got));
    entity.set("seizedResource", got.isEmpty() ? null : got.getFirst());
    entity.set("seizedUnits", counts.isEmpty() ? Math.max(1, block.seizeUnits()) : counts.values().iterator().next());
    entity.set("seizedUnitsByResource", formatCounts(counts));
    traces.recordHeldPose(ctx, now, entity);
    return true;
}

    void rollbackSeized(
            List<String> got, int keep, Map<String, Integer> counts, Entity entity, ReplicationContext ctx, long now
    ) {
        for (int gi = keep; gi < got.size(); gi++) {
            String g = got.get(gi);
            int n = counts.getOrDefault(g, 1);
            releaseNamed(g, entity, n, true, now, ctx);
            releasePool(ctx.pools.get(g), n, now, g, ctx);
        }
    }

/**
 * Seize resources for a MoveTo/Transporter into {@code moveHeld*} without touching prior Seize holdings.
 */
    boolean seizeForMove(CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now) {
    List<String> resources = block.seizeResources() != null ? block.seizeResources() : List.of();
    if (resources.isEmpty()) {
        stats.observeQueueWait(entity, ctx, now);
        return true;
    }
    int priority = resolveQueuePriority(block, entity, ctx, now);
    List<String> got = new ArrayList<>();
    Map<String, Integer> counts = new LinkedHashMap<>();
    final int keep = 0;
    for (String res : resources) {
        ResourcePool pool = ctx.pools.get(res);
        if (pool == null) {
            continue;
        }
        int units = seizeCount(block, res, ctx);
        if (units <= 0) {
            continue;
        }
        ShiftCalendar cal = resourceCalendar(ctx, res);
        if (cal != null && !cal.isOpen(now)) {
            rollbackSeized(got, keep, counts, entity, ctx, now);
            enqueueWaiting(pool, entity, units, priority, res, block, ctx, now, cal);
            return false;
        }
        if (!ctx.units.canAssign(res, units, now) || !pool.trySeizeImmediate(units)) {
            rollbackSeized(got, keep, counts, entity, ctx, now);
            enqueueWaiting(pool, entity, units, priority, res, block, ctx, now, null);
            return false;
        }
        List<ResourceUnit> named = ctx.units.assign(res, entity.id(), units, now);
        if (ctx.units.hasUnits(res) && named.size() < units) {
            pool.release(units, now, false);
            rollbackSeized(got, keep, counts, entity, ctx, now);
            enqueueWaiting(pool, entity, units, priority, res, block, ctx, now, null);
            return false;
        }
        rememberUnits(entity, named);
        counts.put(res, units);
        got.add(res);
    }
    syncHeldIds(entity, ctx);
    stats.observeQueueWait(entity, ctx, now);
    entity.set("moveHeldResources", String.join(",", got));
    entity.set("moveHeldUnits", counts.isEmpty() ? Math.max(1, block.seizeUnits()) : counts.values().iterator().next());
    entity.set("moveHeldUnitsByResource", formatCounts(counts));
    return true;
}

    ShiftCalendar resourceCalendar(ReplicationContext ctx, String resourceId) {
        String calId = model.resourceCalendars().get(resourceId);
        return calendar(ctx, calId);
    }

    ShiftCalendar calendar(ReplicationContext ctx, String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        if (ctx.calendars != null) {
            ShiftCalendar found = ctx.calendars.get(id);
            if (found != null) {
                return found;
            }
        }
        return model.calendars().get(id);
    }

    void enqueueWaiting(
        ResourcePool pool, Entity entity, int units, int priority, String res,
        CompiledSimModel.BlockDef block, ReplicationContext ctx, long now, ShiftCalendar closedCal
) {
    long seq = pool.enqueue(units, entity.id(), priority);
    entity.set("waitingSeq", seq);
    entity.set("waitingPool", res);
    if (entity.get("queueWaitStartTick") == null) {
        entity.set("queueWaitStartTick", now);
    }
    stats.updateQueueStats(ctx, now, res);
    if (closedCal != null) {
        Integer idx = model.indexOf(block.id());
        if (idx != null) {
            scheduleResourceCalendarWake(closedCal, entity.id(), idx, ctx, now);
        }
    }
}

/**
 * Schedule a dedicated calendar-open wake (not {@link EventKinds#HOLD_CHECK}) so Hold/weather/store
 * rechecks never confuse a prior resource wait with a shift reopen.
 */
    void scheduleResourceCalendarWake(
        ShiftCalendar cal, int entityId, int blockIdx, ReplicationContext ctx, long now
) {
    if (cal == null) {
        return;
    }
    long wake = cal.nextOpenTick(now);
    if (wake == Long.MAX_VALUE) {
        return; // never opens again
    }
    if (wake <= now) {
        wake = now + Math.max(1L, (long) model.ticksPerMinute());
    }
    if (wake <= ctx.horizonTicks) {
        ctx.calendar.schedule(wake, EventKinds.RESOURCE_CALENDAR_WAKE, entityId, blockIdx, 0L);
    }
}

    void releasePool(ResourcePool pool, int units, long now, String res, ReplicationContext ctx) {
    if (pool == null) {
        return;
    }
    ShiftCalendar cal = resourceCalendar(ctx, res);
    boolean open = cal == null || cal.isOpen(now);
    List<ResourcePool.Started> started = pool.release(units, now, open);
    stats.updateQueueStats(ctx, now, res);
    if (open) {
        resumeReleasedWaiters(started, res, ctx, now);
    } else if (!pool.waitingEntityIds().isEmpty()) {
        scheduleCalendarWakeForPool(pool, res, cal, ctx, now);
    }
}

    void scheduleCalendarWakeForPool(
        ResourcePool pool, String res, ShiftCalendar cal, ReplicationContext ctx, long now
) {
    if (cal == null) {
        return;
    }
    for (Integer eid : pool.waitingEntityIds()) {
        Entity waiter = ctx.entities.get(eid);
        if (waiter == null || waiter.isDisposed()) {
            continue;
        }
        String wb = waiter.get("waitingBlock") != null ? String.valueOf(waiter.get("waitingBlock")) : null;
        Integer wIdx = model.indexOf(wb);
        if (wIdx != null) {
            scheduleResourceCalendarWake(cal, eid, wIdx, ctx, now);
        }
    }
}

/** Higher number = higher priority for resource queues / ResourceTask calendar ordering. */
    int resolveQueuePriority(CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now) {
    Object p = block.raw().get("priority");
    if (p instanceof Number n) {
        return n.intValue();
    }
    if (p instanceof String s && !s.isBlank()) {
        try {
            Object v = evalCel(s, entity, ctx, now);
            if (v instanceof Number n) {
                return n.intValue();
            }
        } catch (Exception ignored) {
            // fall through
        }
    }
    return 0;
}

    void releaseEntityResource(Entity entity, ReplicationContext ctx, long now) {
    Object multi = entity.get("seizedResources");
    int units = entity.get("seizedUnits") instanceof Number n ? n.intValue() : 1;
    // Fast path: single resource id (common M/M/c / Service) — no split/ArrayList.
    if (multi instanceof String s && !s.isBlank() && s.indexOf(',') < 0) {
        int n = heldCount(entity, "seizedUnitsByResource", s, units);
        entity.set("seizedResources", null);
        entity.set("seizedResource", null);
        entity.set("seizedUnits", 0);
        entity.set("seizedUnitsByResource", null);
        releaseNamed(s, entity, n, false, now, ctx);
        releasePool(ctx.pools.get(s), n, now, s, ctx);
        return;
    }
    List<String> resources = new ArrayList<>();
    if (multi instanceof String s && !s.isBlank()) {
        for (String part : s.split(",")) {
            if (!part.isBlank()) {
                resources.add(part);
            }
        }
    } else if (entity.get("seizedResource") != null) {
        resources.add(String.valueOf(entity.get("seizedResource")));
    }
    if (resources.isEmpty()) {
        return;
    }
    Map<String, Integer> counts = new LinkedHashMap<>();
    for (String res : resources) {
        counts.put(res, heldCount(entity, "seizedUnitsByResource", res, units));
    }
    entity.set("seizedResources", null);
    entity.set("seizedResource", null);
    entity.set("seizedUnits", 0);
    entity.set("seizedUnitsByResource", null);
    for (String res : resources) {
        int n = counts.get(res);
        releaseNamed(res, entity, n, false, now, ctx);
        releasePool(ctx.pools.get(res), n, now, res, ctx);
    }
}

    void releaseMoveHeld(Entity entity, ReplicationContext ctx, long now) {
    Object multi = entity.get("moveHeldResources");
    if (!(multi instanceof String s) || s.isBlank()) {
        return;
    }
    int units = entity.get("moveHeldUnits") instanceof Number n ? n.intValue() : 1;
    Map<String, Integer> counts = new LinkedHashMap<>();
    for (String part : s.split(",")) {
        if (!part.isBlank()) {
            counts.put(part, heldCount(entity, "moveHeldUnitsByResource", part, units));
        }
    }
    entity.set("moveHeldResources", null);
    entity.set("moveHeldUnits", 0);
    entity.set("moveHeldUnitsByResource", null);
    for (var entry : counts.entrySet()) {
        releaseNamed(entry.getKey(), entity, entry.getValue(), true, now, ctx);
        releasePool(ctx.pools.get(entry.getKey()), entry.getValue(), now, entry.getKey(), ctx);
    }
}

    void resumeReleasedWaiters(
        List<ResourcePool.Started> started, String grantedResource, ReplicationContext ctx, long now
) {
    stats.updateQueueStats(ctx, now, grantedResource);
    for (ResourcePool.Started s : started) {
        Entity waiter = ctx.entities.get(s.entityId());
        if (waiter == null || waiter.isDisposed()) {
            continue;
        }
        String waitingBlock = waiter.get("waitingBlock") != null
                ? String.valueOf(waiter.get("waitingBlock")) : null;
        String kind = waiter.get("waitingKind") != null
                ? String.valueOf(waiter.get("waitingKind")) : "service";
        Integer wIdx = model.indexOf(waitingBlock);
        if (wIdx == null) {
            continue;
        }
        CompiledSimModel.BlockDef wb = model.blocks().get(wIdx);
        waiter.set("waitingBlock", null);
        waiter.set("waitingKind", null);
        resumeAfterGranted(wb, waiter, wIdx, grantedResource, s.units(), kind, ctx, now);
    }
}

/**
 * Waiter already holds {@code grantedResource} from {@link ResourcePool#release}.
 * Seize any remaining listed resources, then continue the block.
 */
    void resumeAfterGranted(
        CompiledSimModel.BlockDef wb, Entity waiter, int wIdx, String grantedResource, int units,
        String kind, ReplicationContext ctx, long now
) {
    List<String> need = wb.seizeResources() != null ? wb.seizeResources() : List.of(grantedResource);
    List<String> got = new ArrayList<>();
    Map<String, Integer> counts = new LinkedHashMap<>();
    got.add(grantedResource);
    counts.put(grantedResource, units);
    for (String res : need) {
        if (res.equals(grantedResource)) {
            continue;
        }
        int needUnits = seizeCount(wb, res, ctx);
        if (needUnits <= 0) {
            continue;
        }
        ResourcePool pool = ctx.pools.get(res);
        if (pool == null) {
            continue;
        }
        ShiftCalendar cal = resourceCalendar(ctx, res);
        if ((cal != null && !cal.isOpen(now)) || !pool.trySeizeImmediate(needUnits)) {
            for (String g : got) {
                if (!g.equals(grantedResource)) {
                    releasePool(ctx.pools.get(g), counts.getOrDefault(g, needUnits), now, g, ctx);
                }
            }
            ResourcePool granted = ctx.pools.get(grantedResource);
            if (granted != null) {
                releasePool(granted, units, now, grantedResource, ctx);
            }
            // seq is per-pool; only reuse when requeueing into the same pool that issued it.
            String prevPool = waiter.get("waitingPool") != null
                    ? String.valueOf(waiter.get("waitingPool")) : null;
            long keepSeq = res.equals(prevPool) && waiter.get("waitingSeq") instanceof Number n
                    ? n.longValue() : -1L;
            long seq = pool.enqueue(needUnits, waiter.id(), resolveQueuePriority(wb, waiter, ctx, now), keepSeq);
            waiter.set("waitingSeq", seq);
            waiter.set("waitingPool", res);
            waiter.set("waitingBlock", wb.id());
            waiter.set("waitingKind", kind);
            if (waiter.get("queueWaitStartTick") == null) {
                waiter.set("queueWaitStartTick", now);
            }
            stats.updateQueueStats(ctx, now, res);
            if (cal != null && !cal.isOpen(now)) {
                scheduleResourceCalendarWake(cal, waiter.id(), wIdx, ctx, now);
            }
            return;
        }
        got.add(res);
        counts.put(res, needUnits);
    }
    if (!assignSeized(waiter, counts, ctx, now)) {
        for (String g : got) {
            if (!g.equals(grantedResource)) {
                int n = counts.getOrDefault(g, 1);
                releaseNamed(g, waiter, n, true, now, ctx);
                releasePool(ctx.pools.get(g), n, now, g, ctx);
            }
        }
        // Other waiters first. This entity is not queued yet, so it cannot take the slot back.
        releasePool(ctx.pools.get(grantedResource), units, now, grantedResource, ctx);
        ResourcePool requeue = ctx.pools.get(grantedResource);
        if (requeue == null) {
            return;
        }
        long seq = requeue.enqueue(
                units, waiter.id(), resolveQueuePriority(wb, waiter, ctx, now), -1L);
        waiter.set("waitingSeq", seq);
        waiter.set("waitingPool", grantedResource);
        waiter.set("waitingBlock", wb.id());
        waiter.set("waitingKind", kind);
        return;
    }
    stats.observeQueueWait(waiter, ctx, now);
    if ("move".equals(kind) || "MoveTo".equals(wb.type()) || "Transporter".equals(wb.type())) {
        waiter.set("moveHeldResources", String.join(",", got));
        waiter.set("moveHeldUnits", units);
        waiter.set("moveHeldUnitsByResource", formatCounts(counts));
        startMove(wb, waiter, wIdx, ctx, now);
        return;
    }
    waiter.set("seizedResources", String.join(",", got));
    waiter.set("seizedResource", got.getFirst());
    waiter.set("seizedUnits", units);
    waiter.set("seizedUnitsByResource", formatCounts(counts));
    traces.recordHeldPose(ctx, now, waiter);
    if ("service".equals(kind) || "Service".equals(wb.type()) || "ResourceTask".equals(wb.type())) {
        long delay = delayTicks(wb, waiter, ctx, now);
        int prio = resolveQueuePriority(wb, waiter, ctx, now);
        if ("ResourceTask".equals(wb.type()) && prio != 0) {
            scheduleResume(ctx, now + delay, Math.max(1, EventCalendar.DEFAULT_PRIORITY - prio),
                    EventKinds.END_SERVICE, waiter, wIdx);
        } else {
            scheduleResume(ctx, now + delay, EventKinds.END_SERVICE, waiter, wIdx);
        }
    } else {
        enter(resolveNext(wb, waiter, ctx, now), waiter, ctx, now);
    }
}

    void startMove(CompiledSimModel.BlockDef block, Entity entity, int idx, ReplicationContext ctx, long now) {
    if ("Transporter".equals(block.type()) && block.transporterCapacity() > 0
            && !Boolean.TRUE.equals(entity.get("transporterBatched"))) {
        Entity lead = batchTransporter(block, entity, idx, ctx, now);
        if (lead == null) {
            return;
        }
        entity = lead;
    }
    if (block.seizeResources() != null && !block.seizeResources().isEmpty()
            && entity.get("moveHeldResources") == null) {
        if (!seizeForMove(block, entity, ctx, now)) {
            entity.set("waitingBlock", block.id());
            entity.set("waitingKind", "move");
            entity.set("waitingBlockIdx", idx);
            return;
        }
    }
    SimNetwork net = ctx.networks.get(block.networkId());
    if (net == null) {
        scheduleResume(ctx, now + Math.max(1L, (long) model.ticksPerMinute()), EventKinds.MOVE_ARRIVE, entity, idx);
        return;
    }
    List<String> path = net.shortestPath(block.fromNode(), block.toNode());
    entity.set("movePath", String.join(",", path));
    entity.set("movePathIdx", 0);
    traces.recordPoseAtNode(ctx, now, entity, net, block.fromNode(), "move_start");
    advanceSegment(block, entity, idx, ctx, net, now);
}

    void advanceSegment(
        CompiledSimModel.BlockDef block, Entity entity, int idx, ReplicationContext ctx, SimNetwork net, long now
) {
    Object pathObj = entity.get("movePath");
    int pathIdx = entity.get("movePathIdx") instanceof Number n ? n.intValue() : 0;
    String[] segs = pathObj instanceof String s && !s.isBlank() ? s.split(",") : new String[0];
    if (pathIdx >= segs.length) {
        ctx.calendar.schedule(now + 1, EventKinds.MOVE_ARRIVE, entity.id(), idx, 0L);
        return;
    }
    String segId = segs[pathIdx];
    SimNetwork.Segment seg = net.segment(segId);
    if (seg == null) {
        ctx.calendar.schedule(now + 1, EventKinds.MOVE_ARRIVE, entity.id(), idx, 0L);
        return;
    }
    if (!seg.tryEnter()) {
        String key = segmentKey(net, seg.id);
        ctx.segmentWaiters.computeIfAbsent(key, k -> new ArrayDeque<>()).addLast(entity.id());
        entity.set("waitingKind", "segment");
        entity.set("waitingSegment", key);
        entity.set("waitingBlock", block.id());
        entity.set("waitingBlockIdx", idx);
        return;
    }
    entity.set("currentSegment", segId);
    traces.recordPoseAtNode(ctx, now, entity, net, seg.from, "segment_enter");
    double ticksPerSecond = model.ticksPerMinute() / 60.0;
    long travel = net.travelTicks(segId, Math.max(1e-9, ticksPerSecond));
    scheduleResume(ctx, now + Math.max(1L, travel), EventKinds.MOVE_ARRIVE, entity, idx);
}

    void onMoveArrive(EventCalendar.Event ev, ReplicationContext ctx, long now) {
    Entity entity = ctx.entities.get(ev.arg0);
    if (entity == null || entity.isDisposed()) {
        return;
    }
    CompiledSimModel.BlockDef block = model.blocks().get(ev.arg1);
    SimNetwork net = ctx.networks.get(block.networkId());
    Object segObj = entity.get("currentSegment");
    if (net != null && segObj != null) {
        SimNetwork.Segment seg = net.segment(String.valueOf(segObj));
        if (seg != null) {
            seg.leave();
            traces.recordPoseAtNode(ctx, now, entity, net, seg.to, "segment_arrive");
            wakeSegment(net, seg, ctx, now);
        }
    }
    int pathIdx = entity.get("movePathIdx") instanceof Number n ? n.intValue() : 0;
    Object pathObj = entity.get("movePath");
    String[] segs = pathObj instanceof String s && !s.isBlank() ? s.split(",") : new String[0];
    pathIdx++;
    entity.set("movePathIdx", pathIdx);
    if (pathIdx < segs.length) {
        advanceSegment(block, entity, ev.arg1, ctx, net, now);
        return;
    }
    entity.set("movePath", null);
    entity.set("movePathIdx", 0);
    entity.set("currentSegment", null);
    if (net != null) {
        traces.recordPoseAtNode(ctx, now, entity, net, block.toNode(), "move_end");
    }
    if ("Transporter".equals(block.type()) || "MoveTo".equals(block.type())) {
        // Release only resources seized by this move block — not prior Seize holdings.
        releaseMoveHeld(entity, ctx, now);
    }
    enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
}

    void onEndServiceOrDelay(EventCalendar.Event ev, ReplicationContext ctx, long now) {
    Entity entity = ctx.entities.get(ev.arg0);
    if (entity == null || entity.isDisposed()) {
        return;
    }
    CompiledSimModel.BlockDef block = model.blocks().get(ev.arg1);
    if (ev.kind == EventKinds.END_SERVICE) {
        ctx.stats.increment("served." + block.id());
        releaseEntityResource(entity, ctx, now);
    }
    enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
}

    void onHoldCheck(EventCalendar.Event ev, ReplicationContext ctx, long now) {
    Entity entity = ctx.entities.get(ev.arg0);
    if (entity == null || entity.isDisposed()) {
        return;
    }
    CompiledSimModel.BlockDef block = model.blocks().get(ev.arg1);
    if (entity.get("movePath") != null
            && ("MoveTo".equals(block.type()) || "Transporter".equals(block.type()))) {
        SimNetwork net = ctx.networks.get(block.networkId());
        if (net != null) {
            advanceSegment(block, entity, ev.arg1, ctx, net, now);
            return;
        }
    }
    // Custom soft-gate recheck: do not re-enter via enter() (would spam zoneTrace + re-apply set).
    if ("Custom".equals(block.type())
            && "custom".equals(String.valueOf(entity.get("waitingKind")))) {
        enterCustom(block, entity, ctx, now, false);
        return;
    }
    // Hold / Gate / Store recheck: re-evaluate wait conditions without enter() —
    // enter() would redeliver statechart messages / step spontaneous transitions every tick.
    if ("Hold".equals(block.type()) || "Gate".equals(block.type())) {
        holdOrGate(block, entity, ev.arg1, ctx, now);
        return;
    }
    if ("Store".equals(block.type()) || "Inventory".equals(block.type())) {
        store(block, entity, ev.arg1, ctx, now);
        return;
    }
    // Remaining HOLD_CHECK (e.g. unexpected): never treat sticky waitingPool as a resource-calendar wake.
    enter(block.id(), entity, ctx, now);
}

/**
 * Shift reopen for a resource pool. Stale wakes (entity already granted elsewhere) are no-ops —
 * they must not {@code enter()} the block again.
 */
    void onResourceCalendarWake(EventCalendar.Event ev, ReplicationContext ctx, long now) {
    Entity entity = ctx.entities.get(ev.arg0);
    if (entity == null || entity.isDisposed()) {
        return;
    }
    String kind = entity.get("waitingKind") != null ? String.valueOf(entity.get("waitingKind")) : null;
    String poolId = entity.get("waitingPool") != null ? String.valueOf(entity.get("waitingPool")) : null;
    if (poolId == null || kind == null
            || !("seize".equals(kind) || "service".equals(kind) || "move".equals(kind))) {
        return; // stale wake after grant / unrelated HOLD — ignore
    }
    ResourcePool pool = ctx.pools.get(poolId);
    ShiftCalendar cal = resourceCalendar(ctx, poolId);
    if (cal != null && !cal.isOpen(now)) {
        scheduleResourceCalendarWake(cal, entity.id(), ev.arg1, ctx, now);
        return;
    }
    if (pool != null && (cal == null || cal.isOpen(now))) {
        resumeReleasedWaiters(pool.grantWaiters(now), poolId, ctx, now);
    }
}

    String resolveNext(CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now) {
    if (block.conditionCel() != null && !block.conditionCel().isBlank()) {
        try {
            Object out = evalCel(block.conditionCel(), entity, ctx, now);
            if (out instanceof Boolean b) {
                if (b && block.nextCandidates() != null && !block.nextCandidates().isEmpty()) {
                    return block.nextCandidates().getFirst();
                }
                if (!b && block.nextCandidates() != null && block.nextCandidates().size() > 1) {
                    return block.nextCandidates().get(1);
                }
            } else if (out != null) {
                String as = String.valueOf(out);
                if (model.indexOf(as) != null) {
                    return as;
                }
            }
        } catch (Exception ignored) {
            // fall through to probabilistic / linear routing
        }
    }
    if (block.raw().get("probabilityParam") instanceof String paramName
            && block.nextCandidates() != null && block.nextCandidates().size() == 2) {
        double prob = ctx.params.getOrDefault(paramName, 0.5);
        if (prob > 1.0) {
            prob = prob / 100.0;
        }
        RandomGenerator route = ctx.rng.stream(block.id() + ":route");
        return route.nextDouble() < prob ? block.nextCandidates().getFirst() : block.nextCandidates().get(1);
    }
    if (block.nextCandidates() != null && !block.nextCandidates().isEmpty()) {
        RandomGenerator r = ctx.rng.stream(block.id() + ":route");
        if (block.nextProbabilities() != null && block.nextProbabilities().size() == block.nextCandidates().size()) {
            double u = r.nextDouble();
            double acc = 0;
            for (int i = 0; i < block.nextCandidates().size(); i++) {
                acc += block.nextProbabilities().get(i);
                if (u <= acc) {
                    return block.nextCandidates().get(i);
                }
            }
            return block.nextCandidates().get(block.nextCandidates().size() - 1);
        }
        return block.nextCandidates().get(r.nextInt(block.nextCandidates().size()));
    }
    if (block.next() != null) {
        return block.next();
    }
    return nextLinear(block.id());
}

    String nextLinear(String id) {
    Integer idx = model.indexOf(id);
    if (idx == null || idx + 1 >= model.blocks().size()) {
        return null;
    }
    return model.blocks().get(idx + 1).id();
}

    long delayTicks(CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now) {
    RandomGenerator r = ctx.rng.stream(block.id() + ":delay");
    double minutes;
    if (block.delayDist() != null && model.distributions().get(block.delayDist()) != null) {
        minutes = model.distributions().get(block.delayDist()).sample(r);
    } else if (block.delayConstantMinutes() > 0) {
        minutes = block.delayConstantMinutes();
    } else if (block.raw().get("delay") instanceof String cel
            && !cel.startsWith("dist.")
            && !cel.chars().allMatch(ch -> Character.isDigit(ch) || ch == '.')) {
        try {
            Object v = evalCel(cel, entity, ctx, now);
            minutes = v instanceof Number n ? n.doubleValue() : ctx.params.getOrDefault("serviceMeanMin", 1.0);
        } catch (Exception ex) {
            minutes = ctx.params.getOrDefault("serviceMeanMin", 1.0);
        }
    } else {
        double mean = ctx.params.getOrDefault("serviceMeanMin", 1.0);
        minutes = Math.max(1e-9, -Math.log(Math.max(1e-16, r.nextDouble())) * mean);
    }
    return Math.max(1L, Math.round(minutes * model.ticksPerMinute()));
}

/**
 * Evaluate sim CEL with entity attributes and scenario params under {@code context}/{@code input}.
 * Bare identifiers ({@code tons > 50}) are rewritten to {@code context.tons > 50} so authors
 * need not prefix every attribute. {@code now} is elapsed <em>minutes</em> (model time unit);
 * {@code nowTick} is the raw calendar tick.
 */
    Object evalCel(String expression, Entity entity, ReplicationContext ctx, long now) {
    Map<String, Object> vars = new LinkedHashMap<>();
    for (var e : ctx.params.entrySet()) {
        vars.put(e.getKey(), e.getValue());
    }
    if (entity != null) {
        for (var e : entity.attrs().entrySet()) {
            vars.put(e.getKey(), normalizeCelValue(e.getValue()));
        }
        vars.put("entityType", entity.typeId());
        vars.put("entityId", (double) entity.id());
    }
    double tpm = Math.max(1e-12, model.ticksPerMinute());
    vars.put("now", now / tpm);
    vars.put("nowTick", (double) now);
    String qualified = CelIdentQualifier.qualify(expression, "context");
    try {
        return model.expressionEngine().evaluate(qualified, null, vars);
    } catch (Exception primary) {
        String payloadExpr = CelIdentQualifier.qualify(expression, "payload");
        try {
            return model.expressionEngine().evaluateWithPayload(payloadExpr, vars);
        } catch (Exception ignored) {
            throw primary instanceof RuntimeException re ? re : new RuntimeException(primary);
        }
    }
}

    static Object normalizeCelValue(Object value) {
    if (value instanceof Number n) {
        return n.doubleValue();
    }
    return value;
}

    void scheduleCalendarWake(ReplicationContext ctx, ShiftCalendar cal, long now, Integer sourceIdx) {
        if (cal == null || sourceIdx == null) {
            return;
        }
        long wake = cal.nextOpenTick(now);
        if (wake <= now) {
            wake = now + Math.max(1L, (long) model.ticksPerMinute());
        }
        if (wake <= ctx.horizonTicks) {
            ctx.calendar.schedule(wake, EventKinds.ARRIVAL, sourceIdx, -1, 0L);
        }
    }

    void scheduleResume(ReplicationContext ctx, long tick, int kind, Entity entity, int blockIdx) {
        scheduleResume(ctx, tick, EventCalendar.DEFAULT_PRIORITY, kind, entity, blockIdx);
    }

    void scheduleResume(
            ReplicationContext ctx, long tick, int priority, int kind, Entity entity, int blockIdx
    ) {
        entity.set("resumeTick", tick);
        entity.set("resumeKind", kind);
        ctx.calendar.schedule(tick, priority, kind, entity.id(), blockIdx, 0L);
    }

    /**
     * @return the lead entity ready to haul, or null while the batch is still accumulating
     */
    Entity batchTransporter(
            CompiledSimModel.BlockDef block, Entity entity, int idx, ReplicationContext ctx, long now
    ) {
        if (entity.get("trailers") instanceof Number n && n.intValue() > block.transporterCapacity()) {
            entity.set("trailers", block.transporterCapacity());
        }
        if (block.batchPerUnit()
                && block.seizeResources() != null
                && !block.seizeResources().isEmpty()) {
            return batchPerUnit(block, entity, idx, ctx, now);
        }
        return enqueueBatch(block, entity, idx, ctx, now, block.id(), Math.max(1, block.transporterCapacity()));
    }

    Entity batchPerUnit(
            CompiledSimModel.BlockDef block, Entity entity, int idx, ReplicationContext ctx, long now
    ) {
        // A lead that already holds a unit must not be absorbed into someone else's batch.
        if (entity.get("moveHeldResources") == null) {
            String prefix = block.id() + "#";
            for (var entry : ctx.combineQueues.entrySet()) {
                if (!entry.getKey().startsWith(prefix) || entry.getValue().isEmpty()) {
                    continue;
                }
                Entity lead = ctx.entities.get(entry.getValue().peekFirst());
                int cap = lead != null && lead.get("batchCap") instanceof Number n
                        ? Math.max(1, n.intValue())
                        : Math.max(1, block.transporterCapacity());
                if (entry.getValue().size() < cap) {
                    return enqueueBatch(block, entity, idx, ctx, now, entry.getKey(), cap);
                }
            }
        }
        if (entity.get("moveHeldResources") == null && !seizeForMove(block, entity, ctx, now)) {
            entity.set("waitingBlock", block.id());
            entity.set("waitingKind", "move");
            entity.set("waitingBlockIdx", idx);
            return null;
        }
        int cap = Math.max(1, block.transporterCapacity());
        if (entity.get("moveHeldResources") instanceof String held) {
            for (String part : held.split(",")) {
                if (part.isBlank()) {
                    continue;
                }
                int unitCap = ctx.units.attachmentCapacity(part, entity.id());
                if (unitCap > 0) {
                    cap = Math.min(cap, Math.max(1, unitCap));
                }
            }
        }
        entity.set("batchCap", cap);
        if (cap <= 1) {
            entity.set("transporterBatched", true);
            entity.set("batchSize", 1);
            entity.set("trailers", 1);
            return entity;
        }
        String unitId = ctx.units.firstHeldId(entity.id());
        if (unitId == null) {
            unitId = "e" + entity.id();
        }
        return enqueueBatch(block, entity, idx, ctx, now, block.id() + "#" + unitId, cap);
    }

    Entity enqueueBatch(
            CompiledSimModel.BlockDef block, Entity entity, int idx, ReplicationContext ctx, long now,
            String key, int cap
    ) {
        Deque<Integer> q = ctx.combineQueues.computeIfAbsent(key, k -> new ArrayDeque<>());
        q.addLast(entity.id());
        entity.set("batchKey", key);
        if (q.size() >= cap) {
            bumpEpoch(ctx, key);
            return takeBatch(block, q, ctx, now);
        }
        if (block.batchTimeoutMinutes() > 0 && q.size() == 1) {
            long ticks = Math.max(1L, Math.round(block.batchTimeoutMinutes() * model.ticksPerMinute()));
            long epoch = ctx.batchEpoch.getOrDefault(key, 0L);
            long when = now + ticks;
            if (when <= ctx.horizonTicks) {
                ctx.calendar.schedule(when, EventKinds.BATCH_TIMEOUT, entity.id(), idx, epoch);
            }
        }
        return null;
    }

    void bumpEpoch(ReplicationContext ctx, String key) {
        ctx.batchEpoch.put(key, ctx.batchEpoch.getOrDefault(key, 0L) + 1);
    }

    Entity takeBatch(CompiledSimModel.BlockDef block, Deque<Integer> q, ReplicationContext ctx, long now) {
        List<Entity> batch = new ArrayList<>();
        while (!q.isEmpty()) {
            Entity e = ctx.entities.get(q.removeFirst());
            if (e != null && !e.isDisposed()) {
                batch.add(e);
            }
        }
        if (batch.isEmpty()) {
            return null;
        }
        Entity lead = batch.getFirst();
        double tons = 0;
        boolean anyTons = false;
        for (Entity e : batch) {
            if (e.get("tons") instanceof Number n) {
                anyTons = true;
                tons += n.doubleValue();
            }
            if (e != lead) {
                absorbFollower(e, lead, block, ctx, now, "transporter_batched");
                remember(lead, "batchMembers", String.valueOf(e.id()));
            }
        }
        stats.updateInSystem(ctx, now);
        if (anyTons) {
            lead.set("tons", tons);
        }
        lead.set("batchSize", batch.size());
        lead.set("trailers", batch.size());
        lead.set("transporterBatched", true);
        return lead;
    }

    void onBatchTimeout(EventCalendar.Event ev, ReplicationContext ctx, long now) {
        if (ev.arg1 < 0 || ev.arg1 >= model.blocks().size()) {
            return;
        }
        CompiledSimModel.BlockDef block = model.blocks().get(ev.arg1);
        Entity entity = ctx.entities.get(ev.arg0);
        String key = block.id();
        if (entity != null && !entity.isDisposed() && entity.get("batchKey") instanceof String s && !s.isBlank()) {
            key = s;
        }
        if (ev.arg2 != ctx.batchEpoch.getOrDefault(key, 0L)) {
            return;
        }
        Deque<Integer> q = ctx.combineQueues.get(key);
        if (q == null || q.isEmpty()) {
            return;
        }
        bumpEpoch(ctx, key);
        if ("Transporter".equals(block.type())) {
            Entity lead = takeBatch(block, q, ctx, now);
            if (lead != null) {
                lead.set("transporterBatched", true);
                startMove(block, lead, ev.arg1, ctx, now);
            }
            return;
        }
        releaseAssembled(block, q, ctx, now);
    }

    /** Partial Batch/Combine/Assembler: emit the queued entities as one lead and continue the flow. */
    void releaseAssembled(
            CompiledSimModel.BlockDef block, Deque<Integer> q, ReplicationContext ctx, long now
    ) {
        List<Entity> batch = new ArrayList<>();
        while (!q.isEmpty()) {
            Entity e = ctx.entities.get(q.removeFirst());
            if (e != null && !e.isDisposed()) {
                batch.add(e);
            }
        }
        if (batch.isEmpty()) {
            return;
        }
        Entity lead = batch.getFirst();
        double tons = 0;
        boolean anyTons = false;
        for (Entity e : batch) {
            if (e.get("tons") instanceof Number n) {
                anyTons = true;
                tons += n.doubleValue();
            }
            if (e != lead) {
                absorbFollower(e, lead, block, ctx, now, "batched");
                remember(lead, "batchMembers", String.valueOf(e.id()));
            }
        }
        stats.updateInSystem(ctx, now);
        if (anyTons) {
            lead.set("tons", tons);
        }
        lead.set("batchSize", batch.size());
        lead.set("assembled", true);
        enter(resolveNext(block, lead, ctx, now), lead, ctx, now);
    }

    void onShiftBoundary(EventCalendar.Event ev, ReplicationContext ctx, long now) {
        List<String> ids = new ArrayList<>(ctx.calendars.keySet());
        if (ev.arg0 < 0 || ev.arg0 >= ids.size()) {
            return;
        }
        ShiftCalendar cal = ctx.calendars.get(ids.get(ev.arg0));
        if (cal == null) {
            return;
        }
        if (cal.isOpen(now)) {
            for (var entry : ctx.pools.entrySet()) {
                if (ids.get(ev.arg0).equals(model.resourceCalendars().get(entry.getKey()))) {
                    resumeReleasedWaiters(entry.getValue().grantWaiters(now), entry.getKey(), ctx, now);
                }
            }
        }
        long next = cal.nextBoundary(now);
        if (next > now && next <= ctx.horizonTicks) {
            ctx.calendar.schedule(next, EventKinds.SHIFT_BOUNDARY, ev.arg0, 0, 0L);
        }
    }

    void wakeWeather(ReplicationContext ctx, long now) {
        if (ctx.weatherWaiters.isEmpty() || ctx.weather == null) {
            return;
        }
        List<Integer> ids = new ArrayList<>(ctx.weatherWaiters);
        for (Integer id : ids) {
            Entity waiter = ctx.entities.get(id);
            if (waiter == null || waiter.isDisposed()) {
                ctx.weatherWaiters.remove(id);
                continue;
            }
            int idx = waiter.get("waitingBlockIdx") instanceof Number n ? n.intValue() : -1;
            if (idx < 0 || idx >= model.blocks().size()) {
                continue;
            }
            CompiledSimModel.BlockDef block = model.blocks().get(idx);
            if (block.weatherGate() != null
                    && block.weatherGate().equals(ctx.weather.state(block.weatherZone()))) {
                ctx.weatherWaiters.remove(id);
                waiter.set("waitingKind", null);
                holdOrGate(block, waiter, idx, ctx, now);
            }
        }
    }

    void wakeStore(String storeId, ReplicationContext ctx, long now) {
        Deque<Integer> q = ctx.storeWaiters.get(storeId);
        if (q == null || q.isEmpty()) {
            return;
        }
        // Plan all admissions iteratively before resuming downstream blocks.
        // Retry rejected deliveries only when another exchange frees capacity.
        Deque<Admission> accepted = new ArrayDeque<>();
        int attempts = q.size();
        while (attempts-- > 0 && !q.isEmpty()) {
            int id = q.removeFirst();
            Entity waiter = ctx.entities.get(id);
            if (waiter == null || waiter.isDisposed()) {
                continue;
            }
            int idx = waiter.get("waitingBlockIdx") instanceof Number n ? n.intValue() : -1;
            if (idx < 0 || idx >= model.blocks().size()) {
                continue;
            }
            waiter.set("waitingKind", null);
            Admission transfer = admit(storeId, model.blocks().get(idx), waiter, idx, ctx, now);
            if (transfer == null) continue;
            accepted.addLast(transfer);
            if (!transfer.orders().isEmpty()) attempts = q.size();
        }
        for (Admission transfer : accepted) finishAdmission(transfer, ctx, now);
    }

    void wakeSegment(SimNetwork net, SimNetwork.Segment seg, ReplicationContext ctx, long now) {
        Deque<Integer> q = ctx.segmentWaiters.get(segmentKey(net, seg.id));
        if (q == null) {
            return;
        }
        while (!q.isEmpty() && seg.occupancy < seg.capacity) {
            Entity waiter = ctx.entities.get(q.removeFirst());
            if (waiter == null || waiter.isDisposed()) {
                continue;
            }
            int idx = waiter.get("waitingBlockIdx") instanceof Number n ? n.intValue() : -1;
            if (idx < 0 || idx >= model.blocks().size()) {
                continue;
            }
            waiter.set("waitingKind", null);
            advanceSegment(model.blocks().get(idx), waiter, idx, ctx, net, now);
        }
    }

    static String segmentKey(SimNetwork net, String segmentId) {
        return net.id() + "\0" + segmentId;
    }

    void releaseNamed(String poolId, Entity entity, int count, boolean newest, long now, ReplicationContext ctx) {
        if (poolId == null || entity == null || count <= 0) {
            return;
        }
        ctx.units.release(poolId, entity.id(), count, newest, now);
        syncHeldIds(entity, ctx);
    }

    void syncHeldIds(Entity entity, ReplicationContext ctx) {
        String ids = ctx.units.heldIds(entity.id());
        String crews = ctx.units.heldCrews(entity.id());
        entity.set("unitIds", ids.isBlank() ? null : ids);
        entity.set("crewIds", crews.isBlank() ? null : crews);
    }

    void rememberUnits(Entity entity, List<ResourceUnit> units) {
        // Holdings are rewritten from the roster in syncHeldIds. This keeps the call sites stable.
        if (units == null || entity == null) {
            return;
        }
    }

    void remember(Entity entity, String key, String addition) {
        if (entity == null || addition == null || addition.isBlank()) {
            return;
        }
        Object prev = entity.get(key);
        String next = prev == null || String.valueOf(prev).isBlank()
                ? addition
                : prev + "," + addition;
        if (next.length() > 480) {
            next = next.substring(next.length() - 480);
        }
        entity.set(key, next);
    }

    boolean assignSeized(Entity entity, Map<String, Integer> counts, ReplicationContext ctx, long now) {
        for (var entry : counts.entrySet()) {
            if (entry.getValue() <= 0) {
                continue;
            }
            if (!ctx.units.canAssign(entry.getKey(), entry.getValue(), now)) {
                return false;
            }
        }
        List<String> assigned = new ArrayList<>();
        for (var entry : counts.entrySet()) {
            if (entry.getValue() <= 0) {
                continue;
            }
            List<ResourceUnit> named = ctx.units.assign(entry.getKey(), entity.id(), entry.getValue(), now);
            if (ctx.units.hasUnits(entry.getKey()) && named.size() < entry.getValue()) {
                for (String g : assigned) {
                    releaseNamed(g, entity, counts.getOrDefault(g, 1), true, now, ctx);
                }
                return false;
            }
            rememberUnits(entity, named);
            assigned.add(entry.getKey());
        }
        syncHeldIds(entity, ctx);
        return true;
    }

    static void copyAttr(Entity entity, Map<String, Object> row, String key) {
        Object value = entity.get(key);
        if (value != null) {
            row.put(key, value);
        }
    }

    static boolean isLiveHold(String key) {
        return switch (key) {
            case "seizedResources", "seizedResource", "seizedUnits", "seizedUnitsByResource",
                    "moveHeldResources", "moveHeldUnits", "moveHeldUnitsByResource", "currentSegment",
                    "waitingPool", "waitingSeq", "waitingKind", "waitingBlock",
                    "waitingBlockIdx", "waitingSegment", "batchKey",
                    "resumeTick", "resumeKind", "unitIds", "crewIds" -> true;
            default -> false;
        };
    }

    void rehydrate(ReplicationContext ctx, Map<String, Object> initState, long origin) {
        if (initState == null || !(initState.get("inProcess") instanceof List<?> rows)) {
            return;
        }
        int kept = 0;
        for (Object row : rows) {
            if (kept >= 5_000 || !(row instanceof Map<?, ?> raw)) {
                continue;
            }
            kept++;
            @SuppressWarnings("unchecked")
            Map<String, Object> spec = (Map<String, Object>) raw;
            String type = spec.get("type") == null ? "Entity" : String.valueOf(spec.get("type"));
            long created = spec.get("createdTick") instanceof Number n ? n.longValue() : origin;
            Entity entity = ctx.entities.create(type, created);
            stats.updateInSystem(ctx, origin);
            if (spec.get("attrs") instanceof Map<?, ?> attrs) {
                for (var entry : attrs.entrySet()) {
                    String key = String.valueOf(entry.getKey());
                    if (!isLiveHold(key)) {
                        entity.set(key, entry.getValue());
                    }
                }
            }
            String blockId = spec.get("block") == null ? null : String.valueOf(spec.get("block"));
            Integer idx = blockId == null ? null : model.indexOf(blockId);
            if (idx == null) {
                continue;
            }
            double remaining = spec.get("remainingMinutes") instanceof Number n ? n.doubleValue() : 0;
            String phase = spec.get("phase") == null ? "enter" : String.valueOf(spec.get("phase"));
            entity.setCurrentBlockId(blockId);
            CompiledSimModel.BlockDef block = model.blocks().get(idx);
            long ticks = Math.max(1L, Math.round(remaining * model.ticksPerMinute()));
            if (remaining > 0 && "service".equals(phase)) {
                if (!seizeAll(block, entity, ctx, origin)) {
                    entity.set("waitingBlock", block.id());
                    entity.set("waitingKind", "service");
                    entity.set("waitingBlockIdx", idx);
                    continue;
                }
                scheduleResume(ctx, origin + ticks, EventKinds.END_SERVICE, entity, idx);
            } else if (remaining > 0 && "move".equals(phase)) {
                resumeCarriedMove(block, entity, idx, ctx, origin, ticks);
            } else if (remaining > 0 && "delay".equals(phase)) {
                scheduleResume(ctx, origin + ticks, EventKinds.END_DELAY, entity, idx);
            } else {
                enter(blockId, entity, ctx, origin);
            }
        }
    }

    /**
     * Continues a move that started in an earlier window: re-seize the block's units, re-enter the
     * segment still being travelled, and finish only the remaining time.
     */
    void resumeCarriedMove(
            CompiledSimModel.BlockDef block, Entity entity, int idx, ReplicationContext ctx, long origin, long ticks
    ) {
        String path = entity.get("movePath") instanceof String s ? s : "";
        if (path.isBlank()) {
            enter(block.id(), entity, ctx, origin);
            return;
        }
        if (block.seizeResources() != null && !block.seizeResources().isEmpty()
                && !seizeForMove(block, entity, ctx, origin)) {
            entity.set("waitingBlock", block.id());
            entity.set("waitingKind", "move");
            entity.set("waitingBlockIdx", idx);
            return;
        }
        int pathIdx = entity.get("movePathIdx") instanceof Number n ? n.intValue() : 0;
        String[] segs = path.split(",");
        SimNetwork net = ctx.networks.get(block.networkId());
        if (net != null && pathIdx >= 0 && pathIdx < segs.length && !segs[pathIdx].isBlank()) {
            SimNetwork.Segment seg = net.segment(segs[pathIdx]);
            if (seg != null && !seg.tryEnter()) {
                String key = segmentKey(net, seg.id);
                ctx.segmentWaiters.computeIfAbsent(key, k -> new ArrayDeque<>()).addLast(entity.id());
                entity.set("waitingKind", "segment");
                entity.set("waitingSegment", key);
                entity.set("waitingBlock", block.id());
                entity.set("waitingBlockIdx", idx);
                return;
            }
            if (seg != null) {
                entity.set("currentSegment", segs[pathIdx]);
            }
        }
        scheduleResume(ctx, origin + ticks, EventKinds.MOVE_ARRIVE, entity, idx);
    }

    List<Map<String, Object>> snapshotInProcess(ReplicationContext ctx, long flushTick) {
        List<Map<String, Object>> rows = new ArrayList<>();
        double tpm = Math.max(1e-12, model.ticksPerMinute());
        for (Entity ent : ctx.entities.liveSnapshot()) {
            if (ent == null || ent.isDisposed() || rows.size() >= 5_000) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("type", ent.typeId());
            row.put("createdTick", ent.createdTick());
            String block = ent.get("waitingBlock") != null
                    ? String.valueOf(ent.get("waitingBlock"))
                    : ent.currentBlockId();
            row.put("block", block);
            double remaining = 0;
            String phase = "enter";
            if (ent.get("resumeTick") instanceof Number n && n.longValue() > flushTick) {
                remaining = (n.longValue() - flushTick) / tpm;
                int kind = ent.get("resumeKind") instanceof Number k ? k.intValue() : EventKinds.END_DELAY;
                phase = kind == EventKinds.END_SERVICE ? "service"
                        : kind == EventKinds.MOVE_ARRIVE ? "move" : "delay";
            } else if (ent.get("waitingBlock") != null) {
                phase = "wait";
            }
            row.put("phase", phase);
            row.put("remainingMinutes", remaining);
            Map<String, Object> attrs = new LinkedHashMap<>();
            for (var entry : ent.attrs().entrySet()) {
                if (entry.getValue() instanceof String || entry.getValue() instanceof Number
                        || entry.getValue() instanceof Boolean) {
                    attrs.put(entry.getKey(), entry.getValue());
                }
            }
            row.put("attrs", attrs);
            rows.add(row);
        }
        return rows;
    }

}
