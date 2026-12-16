package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.Entity;
import com.ispf.plugin.sim.EntityManager;
import com.ispf.plugin.sim.EventCalendar;
import com.ispf.plugin.sim.EventKinds;
import com.ispf.plugin.sim.distribution.Distribution;
import com.ispf.plugin.sim.network.SimNetwork;
import com.ispf.plugin.sim.resource.ResourcePool;
import com.ispf.plugin.sim.resource.ShiftCalendar;
import com.ispf.plugin.sim.rng.SimRandom;
import com.ispf.plugin.sim.stats.SimStatistics;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;

/** Single-threaded DES replication (one replication = one thread). */
public final class Replication {

    private final CompiledSimModel model;

    public Replication(CompiledSimModel model) {
        this.model = model;
    }

    public SimResults run(long seed, Map<String, Double> params, Map<String, Object> initState, AtomicBoolean cancel) {
        AtomicBoolean cancelled = cancel != null ? cancel : new AtomicBoolean(false);
        Map<String, Double> effective = new LinkedHashMap<>(model.defaultParams());
        if (params != null) {
            effective.putAll(params);
        }

        SimRandom rng = new SimRandom(seed);
        EventCalendar calendar = new EventCalendar();
        EntityManager entities = new EntityManager();
        SimStatistics stats = new SimStatistics();
        List<Map<String, Object>> zoneTrace = new ArrayList<>();

        Map<String, ResourcePool> pools = new HashMap<>();
        for (var e : model.resourceCapacities().entrySet()) {
            int cap = e.getValue();
            String paramName = model.resourceCapacityParams().get(e.getKey());
            if (paramName != null && effective.containsKey(paramName)) {
                cap = effective.get(paramName).intValue();
            } else if (effective.containsKey(e.getKey() + "Count")) {
                cap = effective.get(e.getKey() + "Count").intValue();
            }
            pools.put(e.getKey(), new ResourcePool(e.getKey(), Math.max(0, cap)));
        }

        Map<String, Double> storeTons = new HashMap<>();
        Map<String, Double> storeCap = new HashMap<>();
        Map<String, Deque<Integer>> blockQueues = new HashMap<>();
        for (CompiledSimModel.BlockDef b : model.blocks()) {
            if ("Store".equals(b.type()) || "Inventory".equals(b.type())) {
                String sid = b.storeId() != null ? b.storeId() : b.id();
                storeCap.put(sid, b.storeCapacityTons());
                storeTons.put(sid, 0.0);
            }
            blockQueues.put(b.id(), new ArrayDeque<>());
        }
        // Compiled init.map first, then caller override (run-time initState wins).
        for (var e : model.initStoreTons().entrySet()) {
            if (storeTons.containsKey(e.getKey())) {
                storeTons.put(e.getKey(), e.getValue());
            }
        }
        if (initState != null) {
            for (var e : initState.entrySet()) {
                if (e.getValue() instanceof Number n && storeTons.containsKey(e.getKey())) {
                    storeTons.put(e.getKey(), n.doubleValue());
                }
            }
        }

        Map<String, SimNetwork> networks = new HashMap<>();
        for (var e : model.networks().entrySet()) {
            networks.put(e.getKey(), e.getValue().copyFresh());
        }
        long now = 0L;
        boolean warmupCleared = model.warmupTicks() <= 0;
        EventCalendar.Event ev = new EventCalendar.Event();

        for (CompiledSimModel.BlockDef b : model.blocks()) {
            if ("Source".equals(b.type())) {
                scheduleNextArrival(calendar, rng, b, now, effective);
            }
        }

        while (!calendar.isEmpty() && !cancelled.get()) {
            if (!calendar.poll(ev)) {
                break;
            }
            if (ev.tick > model.horizonTicks()) {
                break;
            }
            now = ev.tick;
            if (!warmupCleared && now >= model.warmupTicks()) {
                stats.clearSamples();
                warmupCleared = true;
            }
            stats.event();
            for (ResourcePool p : pools.values()) {
                p.advanceTime(now);
            }

            switch (ev.kind) {
                case EventKinds.ARRIVAL -> onArrival(ev, calendar, entities, rng, stats, pools, storeTons, storeCap,
                        blockQueues, networks, zoneTrace, effective, now);
                case EventKinds.END_DELAY, EventKinds.END_SERVICE -> onEndServiceOrDelay(ev, calendar, entities, rng,
                        stats, pools, storeTons, storeCap, blockQueues, networks, zoneTrace, effective, now);
                case EventKinds.MOVE_ARRIVE -> onMoveArrive(ev, calendar, entities, rng, stats, pools, storeTons,
                        storeCap, blockQueues, networks, zoneTrace, effective, now);
                case EventKinds.HOLD_CHECK -> onHoldCheck(ev, calendar, entities, rng, stats, pools, storeTons, storeCap,
                        blockQueues, networks, zoneTrace, effective, now);
                default -> {
                }
            }
        }

        Map<String, Object> entityStats = new LinkedHashMap<>();
        entityStats.put("createdByType", entities.createdByType());
        entityStats.put("disposedByType", entities.disposedByType());
        entityStats.put("liveByType", entities.liveByType());
        for (var e : pools.entrySet()) {
            entityStats.put("resource." + e.getKey() + ".util", e.getValue().utilization(now));
            entityStats.put("resource." + e.getKey() + ".queue", (double) e.getValue().queueLength());
        }
        for (var e : storeTons.entrySet()) {
            entityStats.put("store." + e.getKey() + ".tons", e.getValue());
        }

        Map<String, Double> kpi = stats.kpiMap(now);
        kpi.put("horizonTicks", (double) now);
        for (var e : pools.entrySet()) {
            kpi.put("util." + e.getKey(), e.getValue().utilization(now));
        }

        return new SimResults(seed, now, stats.eventsProcessed(), kpi, stats.snapshot(now), entityStats, zoneTrace,
                model.modelSha256());
    }

    private void scheduleNextArrival(
            EventCalendar calendar, SimRandom rng, CompiledSimModel.BlockDef source, long now, Map<String, Double> params
    ) {
        RandomGenerator r = rng.stream(source.id());
        Distribution dist = source.delayDist() != null ? model.distributions().get(source.delayDist()) : null;
        double meanMin = source.delayConstantMinutes() > 0
                ? source.delayConstantMinutes()
                : params.getOrDefault("arrivalMeanMin", 1.0);
        double minutes = dist != null
                ? dist.sample(r)
                : Math.max(1e-9, -Math.log(Math.max(1e-16, r.nextDouble())) * meanMin);
        long dt = Math.max(1L, Math.round(minutes * model.ticksPerMinute()));
        long tick = now + dt;
        if (tick <= model.horizonTicks()) {
            calendar.schedule(tick, EventKinds.ARRIVAL, model.indexOf(source.id()));
        }
    }

    private void onArrival(
            EventCalendar.Event ev, EventCalendar calendar, EntityManager entities, SimRandom rng, SimStatistics stats,
            Map<String, ResourcePool> pools, Map<String, Double> storeTons, Map<String, Double> storeCap,
            Map<String, Deque<Integer>> blockQueues, Map<String, SimNetwork> networks,
            List<Map<String, Object>> zoneTrace, Map<String, Double> params, long now
    ) {
        CompiledSimModel.BlockDef source = model.blocks().get(ev.arg0);
        String agent = source.agentType() != null ? source.agentType() : "Entity";
        Entity entity = entities.create(agent, now);
        if (entity.get("tons") == null) {
            entity.set("tons", params.getOrDefault("defaultTons", 70.0));
        }
        stats.increment("arrivals." + agent);
        stats.increment("arrivals");
        recordZone(zoneTrace, now, entity, zoneOf(source), "create");
        scheduleNextArrival(calendar, rng, source, now, params);
        String next = source.next() != null ? source.next() : nextLinear(source.id());
        enter(next, entity, calendar, entities, rng, stats, pools, storeTons, storeCap, blockQueues, networks,
                zoneTrace, params, now);
    }

    private void enter(
            String blockId, Entity entity, EventCalendar calendar, EntityManager entities, SimRandom rng,
            SimStatistics stats, Map<String, ResourcePool> pools, Map<String, Double> storeTons,
            Map<String, Double> storeCap, Map<String, Deque<Integer>> blockQueues, Map<String, SimNetwork> networks,
            List<Map<String, Object>> zoneTrace, Map<String, Double> params, long now
    ) {
        if (entity == null || entity.isDisposed()) {
            return;
        }
        if (blockId == null) {
            entities.dispose(entity);
            return;
        }
        Integer idx = model.indexOf(blockId);
        if (idx == null) {
            entities.dispose(entity);
            return;
        }
        CompiledSimModel.BlockDef block = model.blocks().get(idx);
        entity.setCurrentBlockId(blockId);
        recordZone(zoneTrace, now, entity, zoneOf(block), "enter");

        switch (block.type()) {
            case "Sink", "Exit" -> {
                stats.increment("departures." + entity.typeId());
                stats.increment("departures");
                double sojourn = (now - entity.createdTick()) / model.ticksPerMinute();
                stats.observation("sojourn").observe(sojourn);
                if (entity.measureStartTick() >= 0) {
                    stats.observation(entity.measureName() != null ? entity.measureName() : "measured")
                            .observe((now - entity.measureStartTick()) / model.ticksPerMinute());
                }
                recordZone(zoneTrace, now, entity, zoneOf(block), "sink");
                entities.dispose(entity);
            }
            case "Queue" -> {
                // Pass-through queue accounting then forward
                stats.timeWeighted("queue." + block.id()).setLevel(now, 1);
                stats.timeWeighted("queue." + block.id()).setLevel(now, 0);
                enter(resolveNext(block, entity, rng), entity, calendar, entities, rng, stats, pools, storeTons,
                        storeCap, blockQueues, networks, zoneTrace, params, now);
            }
            case "Delay" -> calendar.schedule(now + delayTicks(block, rng, params), EventKinds.END_DELAY, entity.id(),
                    idx, 0L);
            case "Hold", "Gate" -> {
                ShiftCalendar cal = block.untilCalendar() != null ? model.calendars().get(block.untilCalendar()) : null;
                if (cal != null && !cal.isOpen(now)) {
                    calendar.schedule(now + Math.max(1L, (long) model.ticksPerMinute()), EventKinds.HOLD_CHECK,
                            entity.id(), idx, 0L);
                    return;
                }
                // Open gate with no configured delay: pass through (do not invent exponential delay).
                boolean hasDelay = block.delayDist() != null || block.delayConstantMinutes() > 0;
                if (!hasDelay) {
                    enter(resolveNext(block, entity, rng), entity, calendar, entities, rng, stats, pools, storeTons,
                            storeCap, blockQueues, networks, zoneTrace, params, now);
                } else {
                    calendar.schedule(now + Math.max(1L, delayTicks(block, rng, params)), EventKinds.END_DELAY,
                            entity.id(), idx, 0L);
                }
            }
            case "Service" -> beginService(block, entity, idx, pools, calendar, rng, params, now);
            case "Seize" -> {
                String res = block.seizeResource();
                int units = Math.max(1, block.seizeUnits());
                ResourcePool pool = res != null ? pools.get(res) : null;
                if (pool == null || pool.trySeizeOrEnqueue(units, entity.id())) {
                    entity.set("seizedResource", res);
                    entity.set("seizedUnits", units);
                    enter(resolveNext(block, entity, rng), entity, calendar, entities, rng, stats, pools, storeTons,
                            storeCap, blockQueues, networks, zoneTrace, params, now);
                } else {
                    entity.set("waitingBlock", block.id());
                    entity.set("waitingKind", "seize");
                }
            }
            case "Release" -> {
                releaseEntityResource(entity, pools, now, calendar, entities, rng, stats, storeTons, storeCap,
                        blockQueues, networks, zoneTrace, params);
                enter(resolveNext(block, entity, rng), entity, calendar, entities, rng, stats, pools, storeTons,
                        storeCap, blockQueues, networks, zoneTrace, params, now);
            }
            case "SelectOutput" -> enter(resolveNext(block, entity, rng), entity, calendar, entities, rng, stats, pools,
                    storeTons, storeCap, blockQueues, networks, zoneTrace, params, now);
            case "Store", "Inventory" -> {
                String sid = block.storeId() != null ? block.storeId() : block.id();
                double tons = entity.get("tons") instanceof Number n ? n.doubleValue() : 1.0;
                double cap = storeCap.getOrDefault(sid, block.storeCapacityTons());
                double cur = storeTons.getOrDefault(sid, 0.0);
                if (cap > 0 && cur + tons > cap) {
                    calendar.schedule(now + Math.max(1L, (long) model.ticksPerMinute()), EventKinds.HOLD_CHECK,
                            entity.id(), idx, 0L);
                    return;
                }
                storeTons.put(sid, cur + tons);
                stats.timeWeighted("store." + sid).setLevel(now, storeTons.get(sid));
                enter(resolveNext(block, entity, rng), entity, calendar, entities, rng, stats, pools, storeTons,
                        storeCap, blockQueues, networks, zoneTrace, params, now);
            }
            case "Retrieve" -> {
                String sid = block.storeId() != null ? block.storeId() : block.id();
                double tons = entity.get("tons") instanceof Number n ? n.doubleValue() : 1.0;
                storeTons.put(sid, Math.max(0, storeTons.getOrDefault(sid, 0.0) - tons));
                stats.timeWeighted("store." + sid).setLevel(now, storeTons.get(sid));
                enter(resolveNext(block, entity, rng), entity, calendar, entities, rng, stats, pools, storeTons,
                        storeCap, blockQueues, networks, zoneTrace, params, now);
            }
            case "MoveTo", "Transporter" -> startMove(block, entity, idx, calendar, networks, pools, now);
            case "TimeMeasureStart" -> {
                entity.setMeasureStartTick(now);
                entity.setMeasureName(block.id());
                enter(resolveNext(block, entity, rng), entity, calendar, entities, rng, stats, pools, storeTons,
                        storeCap, blockQueues, networks, zoneTrace, params, now);
            }
            case "Batch" -> {
                // Simplified: attach trailer count attribute (up to transporterCapacity)
                int cap = Math.max(1, block.transporterCapacity());
                int trailers = entity.get("trailers") instanceof Number n ? n.intValue() : 0;
                entity.set("trailers", Math.min(cap, trailers + 1));
                enter(resolveNext(block, entity, rng), entity, calendar, entities, rng, stats, pools, storeTons,
                        storeCap, blockQueues, networks, zoneTrace, params, now);
            }
            default -> enter(resolveNext(block, entity, rng), entity, calendar, entities, rng, stats, pools, storeTons,
                    storeCap, blockQueues, networks, zoneTrace, params, now);
        }
    }

    private void beginService(
            CompiledSimModel.BlockDef block, Entity entity, int idx, Map<String, ResourcePool> pools,
            EventCalendar calendar, SimRandom rng, Map<String, Double> params, long now
    ) {
        String res = block.seizeResource();
        int units = Math.max(1, block.seizeUnits());
        ResourcePool pool = res != null ? pools.get(res) : null;
        if (pool == null) {
            calendar.schedule(now + delayTicks(block, rng, params), EventKinds.END_SERVICE, entity.id(), idx, 0L);
            return;
        }
        if (pool.trySeizeOrEnqueue(units, entity.id())) {
            entity.set("seizedResource", res);
            entity.set("seizedUnits", units);
            calendar.schedule(now + delayTicks(block, rng, params), EventKinds.END_SERVICE, entity.id(), idx, 0L);
        } else {
            entity.set("waitingBlock", block.id());
            entity.set("waitingKind", "service");
            entity.set("waitingBlockIdx", idx);
        }
    }

    private void releaseEntityResource(
            Entity entity, Map<String, ResourcePool> pools, long now, EventCalendar calendar, EntityManager entities,
            SimRandom rng, SimStatistics stats, Map<String, Double> storeTons, Map<String, Double> storeCap,
            Map<String, Deque<Integer>> blockQueues, Map<String, SimNetwork> networks,
            List<Map<String, Object>> zoneTrace, Map<String, Double> params
    ) {
        Object res = entity.get("seizedResource");
        if (res == null) {
            return;
        }
        ResourcePool pool = pools.get(String.valueOf(res));
        if (pool == null) {
            return;
        }
        int units = entity.get("seizedUnits") instanceof Number n ? n.intValue() : 1;
        entity.set("seizedResource", null);
        entity.set("seizedUnits", 0);
        List<ResourcePool.Started> started = pool.release(units, now);
        for (ResourcePool.Started s : started) {
            Entity waiter = entities.get(s.entityId());
            if (waiter == null || waiter.isDisposed()) {
                continue;
            }
            String waitingBlock = waiter.get("waitingBlock") != null ? String.valueOf(waiter.get("waitingBlock")) : null;
            String kind = waiter.get("waitingKind") != null ? String.valueOf(waiter.get("waitingKind")) : "service";
            Integer wIdx = model.indexOf(waitingBlock);
            if (wIdx == null) {
                continue;
            }
            CompiledSimModel.BlockDef wb = model.blocks().get(wIdx);
            waiter.set("seizedResource", res);
            waiter.set("seizedUnits", s.units());
            waiter.set("waitingBlock", null);
            waiter.set("waitingKind", null);
            if ("service".equals(kind) || "Service".equals(wb.type())) {
                calendar.schedule(now + delayTicks(wb, rng, params), EventKinds.END_SERVICE, waiter.id(), wIdx, 0L);
            } else if ("move".equals(kind) || "MoveTo".equals(wb.type()) || "Transporter".equals(wb.type())) {
                startMove(wb, waiter, wIdx, calendar, networks, pools, now);
            } else {
                enter(resolveNext(wb, waiter, rng), waiter, calendar, entities, rng, stats, pools, storeTons, storeCap,
                        blockQueues, networks, zoneTrace, params, now);
            }
        }
    }

    private void startMove(
            CompiledSimModel.BlockDef block, Entity entity, int idx, EventCalendar calendar,
            Map<String, SimNetwork> networks, Map<String, ResourcePool> pools, long now
    ) {
        // Transporter / MoveTo may seize a resource (tractor, loco) for the whole move.
        if (block.seizeResource() != null && entity.get("seizedResource") == null) {
            ResourcePool pool = pools.get(block.seizeResource());
            int units = Math.max(1, block.seizeUnits());
            if (pool != null && !pool.trySeizeOrEnqueue(units, entity.id())) {
                entity.set("waitingBlock", block.id());
                entity.set("waitingKind", "move");
                entity.set("waitingBlockIdx", idx);
                return;
            }
            if (pool != null) {
                entity.set("seizedResource", block.seizeResource());
                entity.set("seizedUnits", units);
            }
        }
        SimNetwork net = networks.get(block.networkId());
        if (net == null) {
            calendar.schedule(now + Math.max(1L, (long) model.ticksPerMinute()), EventKinds.MOVE_ARRIVE, entity.id(),
                    idx, 0L);
            return;
        }
        List<String> path = net.shortestPath(block.fromNode(), block.toNode());
        entity.set("movePath", String.join(",", path));
        entity.set("movePathIdx", 0);
        advanceSegment(block, entity, idx, calendar, net, now);
    }

    private void advanceSegment(
            CompiledSimModel.BlockDef block, Entity entity, int idx, EventCalendar calendar, SimNetwork net, long now
    ) {
        Object pathObj = entity.get("movePath");
        int pathIdx = entity.get("movePathIdx") instanceof Number n ? n.intValue() : 0;
        String[] segs = pathObj instanceof String s && !s.isBlank() ? s.split(",") : new String[0];
        if (pathIdx >= segs.length) {
            calendar.schedule(now + 1, EventKinds.MOVE_ARRIVE, entity.id(), idx, 0L);
            return;
        }
        String segId = segs[pathIdx];
        SimNetwork.Segment seg = net.segment(segId);
        if (seg == null) {
            calendar.schedule(now + 1, EventKinds.MOVE_ARRIVE, entity.id(), idx, 0L);
            return;
        }
        if (!seg.tryEnter()) {
            calendar.schedule(now + Math.max(1L, (long) (model.ticksPerMinute() / 6)), EventKinds.HOLD_CHECK,
                    entity.id(), idx, 0L);
            return;
        }
        entity.set("currentSegment", segId);
        double ticksPerSecond = model.ticksPerMinute() / 60.0;
        long travel = net.travelTicks(segId, Math.max(1e-9, ticksPerSecond));
        calendar.schedule(now + Math.max(1L, travel), EventKinds.MOVE_ARRIVE, entity.id(), idx, 0L);
    }

    private void onMoveArrive(
            EventCalendar.Event ev, EventCalendar calendar, EntityManager entities, SimRandom rng, SimStatistics stats,
            Map<String, ResourcePool> pools, Map<String, Double> storeTons, Map<String, Double> storeCap,
            Map<String, Deque<Integer>> blockQueues, Map<String, SimNetwork> networks,
            List<Map<String, Object>> zoneTrace, Map<String, Double> params, long now
    ) {
        Entity entity = entities.get(ev.arg0);
        if (entity == null || entity.isDisposed()) {
            return;
        }
        CompiledSimModel.BlockDef block = model.blocks().get(ev.arg1);
        SimNetwork net = networks.get(block.networkId());
        Object segObj = entity.get("currentSegment");
        if (net != null && segObj != null) {
            SimNetwork.Segment seg = net.segment(String.valueOf(segObj));
            if (seg != null) {
                seg.leave();
            }
        }
        int pathIdx = entity.get("movePathIdx") instanceof Number n ? n.intValue() : 0;
        Object pathObj = entity.get("movePath");
        String[] segs = pathObj instanceof String s && !s.isBlank() ? s.split(",") : new String[0];
        pathIdx++;
        entity.set("movePathIdx", pathIdx);
        if (pathIdx < segs.length) {
            advanceSegment(block, entity, ev.arg1, calendar, net, now);
            return;
        }
        entity.set("movePath", null);
        entity.set("movePathIdx", 0);
        entity.set("currentSegment", null);
        // Release transporter resource seized for this move.
        if ("Transporter".equals(block.type()) || "MoveTo".equals(block.type())) {
            releaseEntityResource(entity, pools, now, calendar, entities, rng, stats, storeTons, storeCap, blockQueues,
                    networks, zoneTrace, params);
        }
        enter(resolveNext(block, entity, rng), entity, calendar, entities, rng, stats, pools, storeTons, storeCap,
                blockQueues, networks, zoneTrace, params, now);
    }

    private void onEndServiceOrDelay(
            EventCalendar.Event ev, EventCalendar calendar, EntityManager entities, SimRandom rng, SimStatistics stats,
            Map<String, ResourcePool> pools, Map<String, Double> storeTons, Map<String, Double> storeCap,
            Map<String, Deque<Integer>> blockQueues, Map<String, SimNetwork> networks,
            List<Map<String, Object>> zoneTrace, Map<String, Double> params, long now
    ) {
        Entity entity = entities.get(ev.arg0);
        if (entity == null || entity.isDisposed()) {
            return;
        }
        CompiledSimModel.BlockDef block = model.blocks().get(ev.arg1);
        if (ev.kind == EventKinds.END_SERVICE) {
            stats.increment("served." + block.id());
            releaseEntityResource(entity, pools, now, calendar, entities, rng, stats, storeTons, storeCap, blockQueues,
                    networks, zoneTrace, params);
        }
        enter(resolveNext(block, entity, rng), entity, calendar, entities, rng, stats, pools, storeTons, storeCap,
                blockQueues, networks, zoneTrace, params, now);
    }

    private void onHoldCheck(
            EventCalendar.Event ev, EventCalendar calendar, EntityManager entities, SimRandom rng, SimStatistics stats,
            Map<String, ResourcePool> pools, Map<String, Double> storeTons, Map<String, Double> storeCap,
            Map<String, Deque<Integer>> blockQueues, Map<String, SimNetwork> networks,
            List<Map<String, Object>> zoneTrace, Map<String, Double> params, long now
    ) {
        Entity entity = entities.get(ev.arg0);
        if (entity == null || entity.isDisposed()) {
            return;
        }
        CompiledSimModel.BlockDef block = model.blocks().get(ev.arg1);
        // Resume in-progress MoveTo/Transporter without recomputing the path (occupancy wait).
        if (entity.get("movePath") != null
                && ("MoveTo".equals(block.type()) || "Transporter".equals(block.type()))) {
            SimNetwork net = networks.get(block.networkId());
            if (net != null) {
                advanceSegment(block, entity, ev.arg1, calendar, net, now);
                return;
            }
        }
        enter(block.id(), entity, calendar, entities, rng, stats, pools, storeTons, storeCap, blockQueues, networks,
                zoneTrace, params, now);
    }

    private String resolveNext(CompiledSimModel.BlockDef block, Entity entity, SimRandom rng) {
        if (block.nextCandidates() != null && !block.nextCandidates().isEmpty()) {
            RandomGenerator r = rng.stream(block.id() + ":route");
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

    private String nextLinear(String id) {
        Integer idx = model.indexOf(id);
        if (idx == null || idx + 1 >= model.blocks().size()) {
            return null;
        }
        return model.blocks().get(idx + 1).id();
    }

    private long delayTicks(CompiledSimModel.BlockDef block, SimRandom rng, Map<String, Double> params) {
        RandomGenerator r = rng.stream(block.id() + ":delay");
        double minutes;
        if (block.delayDist() != null && model.distributions().get(block.delayDist()) != null) {
            minutes = model.distributions().get(block.delayDist()).sample(r);
        } else if (block.delayConstantMinutes() > 0) {
            minutes = block.delayConstantMinutes();
        } else {
            double mean = params.getOrDefault("serviceMeanMin", 1.0);
            minutes = Math.max(1e-9, -Math.log(Math.max(1e-16, r.nextDouble())) * mean);
        }
        return Math.max(1L, Math.round(minutes * model.ticksPerMinute()));
    }

    private static String zoneOf(CompiledSimModel.BlockDef block) {
        return block.zone() != null ? block.zone() : block.id();
    }

    private void recordZone(List<Map<String, Object>> trace, long now, Entity entity, String zone, String action) {
        if (trace.size() > 50_000) {
            return;
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("t", now);
        row.put("entityId", entity.id());
        row.put("type", entity.typeId());
        row.put("zone", zone);
        row.put("action", action);
        trace.add(row);
    }
}
