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
    // Schedule/Enter/Source may gate arrivals on a calendar (shift / laycan window).
    if (("Schedule".equals(source.type()) || "Enter".equals(source.type()) || "Source".equals(source.type()))
            && source.untilCalendar() != null) {
        ShiftCalendar cal = model.calendars().get(source.untilCalendar());
        if (cal != null && !cal.isOpen(now)) {
            long retry = now + Math.max(1L, (long) model.ticksPerMinute());
            if (retry <= ctx.horizonTicks) {
                // arg1=-1 marks a calendar wake (must not create an entity).
                ctx.calendar.schedule(retry, EventKinds.ARRIVAL, model.indexOf(source.id()), -1, 0L);
            }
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
        if (ha.tick() > ctx.horizonTicks) {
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
        ShiftCalendar cal = source.untilCalendar() != null ? model.calendars().get(source.untilCalendar()) : null;
        if (cal != null && !cal.isOpen(now)) {
            long retry = now + Math.max(1L, (long) model.ticksPerMinute());
            if (retry <= ctx.horizonTicks) {
                ctx.calendar.schedule(retry, EventKinds.ARRIVAL, model.indexOf(source.id()), -1, 0L);
            }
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
                ctx.calendar.schedule(now + delayTicks(block, entity, ctx, now), EventKinds.END_DELAY, entity.id(), idx, 0L);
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
        case "Retrieve" -> retrieve(block, entity, idx, ctx, now);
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
    ShiftCalendar cal = block.untilCalendar() != null ? model.calendars().get(block.untilCalendar()) : null;
    if (cal != null && !cal.isOpen(now)) {
        ctx.calendar.schedule(now + Math.max(1L, (long) model.ticksPerMinute()), EventKinds.HOLD_CHECK,
                entity.id(), idx, 0L);
        return;
    }
    // weatherGate = required weather state name; wait while current differs.
    if (block.weatherGate() != null && ctx.weather != null
            && !block.weatherGate().equals(ctx.weather.state())) {
        ctx.calendar.schedule(now + Math.max(1L, (long) model.ticksPerMinute()), EventKinds.HOLD_CHECK,
                entity.id(), idx, 0L);
        return;
    }
    boolean hasDelay = block.delayDist() != null || block.delayConstantMinutes() > 0
            || (block.raw().get("delay") instanceof String);
    if (!hasDelay) {
        enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
    } else {
        ctx.calendar.schedule(now + Math.max(1L, delayTicks(block, entity, ctx, now)), EventKinds.END_DELAY,
                entity.id(), idx, 0L);
    }
}

    /** Opt in per block so existing models keep their non-blocking withdrawal semantics. */
    void retrieve(CompiledSimModel.BlockDef block, Entity entity, int idx, ReplicationContext ctx, long now) {
        String sid = block.storeId() != null ? block.storeId() : block.id();
        double tons = entity.get("tons") instanceof Number n ? n.doubleValue() : 1.0;
        double available = ctx.storeTons.getOrDefault(sid, 0.0);
        if (Boolean.TRUE.equals(block.raw().get("waitForStock"))) {
            if (!Double.isFinite(tons) || tons < 0) {
                throw new IllegalArgumentException("Invalid withdrawal at " + block.id());
            }
            if (available < tons) {
                entity.set("waitingBlock", block.id());
                ctx.calendar.schedule(now + Math.max(1L, (long) model.ticksPerMinute()),
                        EventKinds.HOLD_CHECK, entity.id(), idx, 0L);
                return;
            }
            entity.set("waitingBlock", null);
        }
        ctx.storeTons.put(sid, Math.max(0, available - tons));
        ctx.stats.timeWeighted("store." + sid).setLevel(now, ctx.storeTons.get(sid));
        enter(resolveNext(block, entity, ctx, now), entity, ctx, now);
    }

    void store(CompiledSimModel.BlockDef block, Entity entity, int idx, ReplicationContext ctx, long now) {
    String sid = block.storeId() != null ? block.storeId() : block.id();
    double tons = entity.get("tons") instanceof Number n ? n.doubleValue() : 1.0;
    double cap = ctx.storeCap.getOrDefault(sid, block.storeCapacityTons());
    double cur = ctx.storeTons.getOrDefault(sid, 0.0);
    if (cap > 0 && cur + tons > cap) {
        ctx.calendar.schedule(now + Math.max(1L, (long) model.ticksPerMinute()), EventKinds.HOLD_CHECK,
                entity.id(), idx, 0L);
        return;
    }
    ctx.storeTons.put(sid, cur + tons);
    ctx.stats.timeWeighted("store." + sid).setLevel(now, ctx.storeTons.get(sid));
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
    if (q.size() < need) {
        return;
    }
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
            ctx.calendar.schedule(now + delay, Math.max(1, EventCalendar.DEFAULT_PRIORITY - prio),
                    EventKinds.END_SERVICE, entity.id(), idx, 0L);
        } else {
            ctx.calendar.schedule(now + delay, EventKinds.END_SERVICE, entity.id(), idx, 0L);
        }
        return;
    }
    if (seizeAll(block, entity, ctx, now)) {
        long delay = delayTicks(block, entity, ctx, now);
        int prio = resolveQueuePriority(block, entity, ctx, now);
        if ("ResourceTask".equals(block.type()) && prio != 0) {
            ctx.calendar.schedule(now + delay, Math.max(1, EventCalendar.DEFAULT_PRIORITY - prio),
                    EventKinds.END_SERVICE, entity.id(), idx, 0L);
        } else {
            ctx.calendar.schedule(now + delay, EventKinds.END_SERVICE, entity.id(), idx, 0L);
        }
    } else {
        entity.set("waitingBlock", block.id());
        entity.set("waitingKind", "service");
        entity.set("waitingBlockIdx", idx);
    }
}

/** Seize every listed resource (all-or-nothing). Enqueues on the first pool that cannot grant. */
    boolean seizeAll(CompiledSimModel.BlockDef block, Entity entity, ReplicationContext ctx, long now) {
    List<String> resources = block.seizeResources() != null ? block.seizeResources() : List.of();
    if (resources.isEmpty()) {
        stats.observeQueueWait(entity, ctx, now);
        return true;
    }
    int units = Math.max(1, block.seizeUnits());
    int priority = resolveQueuePriority(block, entity, ctx, now);
    List<String> got = new ArrayList<>();
    for (String res : resources) {
        ResourcePool pool = ctx.pools.get(res);
        if (pool == null) {
            continue;
        }
        ShiftCalendar cal = resourceCalendar(res);
        if (cal != null && !cal.isOpen(now)) {
            for (String g : got) {
                releasePool(ctx.pools.get(g), units, now, g, ctx);
            }
            enqueueWaiting(pool, entity, units, priority, res, block, ctx, now, cal);
            return false;
        }
        if (!pool.trySeizeImmediate(units)) {
            for (String g : got) {
                releasePool(ctx.pools.get(g), units, now, g, ctx);
            }
            enqueueWaiting(pool, entity, units, priority, res, block, ctx, now, null);
            return false;
        }
        got.add(res);
    }
    stats.observeQueueWait(entity, ctx, now);
    entity.set("seizedResources", String.join(",", got));
    entity.set("seizedResource", got.isEmpty() ? null : got.getFirst());
    entity.set("seizedUnits", units);
    return true;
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
    int units = Math.max(1, block.seizeUnits());
    int priority = resolveQueuePriority(block, entity, ctx, now);
    List<String> got = new ArrayList<>();
    for (String res : resources) {
        ResourcePool pool = ctx.pools.get(res);
        if (pool == null) {
            continue;
        }
        ShiftCalendar cal = resourceCalendar(res);
        if (cal != null && !cal.isOpen(now)) {
            for (String g : got) {
                releasePool(ctx.pools.get(g), units, now, g, ctx);
            }
            enqueueWaiting(pool, entity, units, priority, res, block, ctx, now, cal);
            return false;
        }
        if (!pool.trySeizeImmediate(units)) {
            for (String g : got) {
                releasePool(ctx.pools.get(g), units, now, g, ctx);
            }
            enqueueWaiting(pool, entity, units, priority, res, block, ctx, now, null);
            return false;
        }
        got.add(res);
    }
    stats.observeQueueWait(entity, ctx, now);
    entity.set("moveHeldResources", String.join(",", got));
    entity.set("moveHeldUnits", units);
    return true;
}

    ShiftCalendar resourceCalendar(String resourceId) {
    String calId = model.resourceCalendars().get(resourceId);
    return calId != null ? model.calendars().get(calId) : null;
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
    ShiftCalendar cal = resourceCalendar(res);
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
        entity.set("seizedResources", null);
        entity.set("seizedResource", null);
        entity.set("seizedUnits", 0);
        releasePool(ctx.pools.get(s), units, now, s, ctx);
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
    entity.set("seizedResources", null);
    entity.set("seizedResource", null);
    entity.set("seizedUnits", 0);
    for (String res : resources) {
        releasePool(ctx.pools.get(res), units, now, res, ctx);
    }
}

    void releaseMoveHeld(Entity entity, ReplicationContext ctx, long now) {
    Object multi = entity.get("moveHeldResources");
    if (!(multi instanceof String s) || s.isBlank()) {
        return;
    }
    int units = entity.get("moveHeldUnits") instanceof Number n ? n.intValue() : 1;
    entity.set("moveHeldResources", null);
    entity.set("moveHeldUnits", 0);
    for (String part : s.split(",")) {
        if (part.isBlank()) {
            continue;
        }
        releasePool(ctx.pools.get(part), units, now, part, ctx);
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
    got.add(grantedResource);
    for (String res : need) {
        if (res.equals(grantedResource)) {
            continue;
        }
        ResourcePool pool = ctx.pools.get(res);
        if (pool == null) {
            continue;
        }
        ShiftCalendar cal = resourceCalendar(res);
        if ((cal != null && !cal.isOpen(now)) || !pool.trySeizeImmediate(units)) {
            for (String g : got) {
                if (!g.equals(grantedResource)) {
                    releasePool(ctx.pools.get(g), units, now, g, ctx);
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
            long seq = pool.enqueue(units, waiter.id(), resolveQueuePriority(wb, waiter, ctx, now), keepSeq);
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
    }
    stats.observeQueueWait(waiter, ctx, now);
    if ("move".equals(kind) || "MoveTo".equals(wb.type()) || "Transporter".equals(wb.type())) {
        waiter.set("moveHeldResources", String.join(",", got));
        waiter.set("moveHeldUnits", units);
        startMove(wb, waiter, wIdx, ctx, now);
        return;
    }
    waiter.set("seizedResources", String.join(",", got));
    waiter.set("seizedResource", got.getFirst());
    waiter.set("seizedUnits", units);
    if ("service".equals(kind) || "Service".equals(wb.type()) || "ResourceTask".equals(wb.type())) {
        long delay = delayTicks(wb, waiter, ctx, now);
        int prio = resolveQueuePriority(wb, waiter, ctx, now);
        if ("ResourceTask".equals(wb.type()) && prio != 0) {
            ctx.calendar.schedule(now + delay, Math.max(1, EventCalendar.DEFAULT_PRIORITY - prio),
                    EventKinds.END_SERVICE, waiter.id(), wIdx, 0L);
        } else {
            ctx.calendar.schedule(now + delay, EventKinds.END_SERVICE, waiter.id(), wIdx, 0L);
        }
    } else {
        enter(resolveNext(wb, waiter, ctx, now), waiter, ctx, now);
    }
}

    void startMove(CompiledSimModel.BlockDef block, Entity entity, int idx, ReplicationContext ctx, long now) {
    // Transporter trailerCapacity: accumulate entities like Batch, then haul the lead.
    if ("Transporter".equals(block.type()) && block.transporterCapacity() > 0
            && !Boolean.TRUE.equals(entity.get("transporterBatched"))) {
        int cap = block.transporterCapacity();
        if (entity.get("trailers") instanceof Number n && n.intValue() > cap) {
            entity.set("trailers", cap);
        }
        Deque<Integer> q = ctx.combineQueues.computeIfAbsent(block.id(), k -> new ArrayDeque<>());
        q.addLast(entity.id());
        if (q.size() < cap) {
            return;
        }
        List<Entity> batch = new ArrayList<>();
        while (!q.isEmpty() && batch.size() < cap) {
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
                absorbFollower(e, lead, block, ctx, now, "transporter_batched");
            }
        }
        stats.updateInSystem(ctx, now);
        // Only set when cargo was present — Store treats missing tons as 1.0, not 0.
        if (anyTons) {
            lead.set("tons", tons);
        }
        lead.set("batchSize", batch.size());
        lead.set("trailers", batch.size());
        lead.set("transporterBatched", true);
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
        ctx.calendar.schedule(now + Math.max(1L, (long) model.ticksPerMinute()), EventKinds.MOVE_ARRIVE,
                entity.id(), idx, 0L);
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
        ctx.calendar.schedule(now + Math.max(1L, (long) (model.ticksPerMinute() / 6)), EventKinds.HOLD_CHECK,
                entity.id(), idx, 0L);
        return;
    }
    entity.set("currentSegment", segId);
    traces.recordPoseAtNode(ctx, now, entity, net, seg.from, "segment_enter");
    double ticksPerSecond = model.ticksPerMinute() / 60.0;
    long travel = net.travelTicks(segId, Math.max(1e-9, ticksPerSecond));
    ctx.calendar.schedule(now + Math.max(1L, travel), EventKinds.MOVE_ARRIVE, entity.id(), idx, 0L);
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
    if ("Retrieve".equals(block.type())) {
        retrieve(block, entity, ev.arg1, ctx, now);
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
    ShiftCalendar cal = resourceCalendar(poolId);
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

}
