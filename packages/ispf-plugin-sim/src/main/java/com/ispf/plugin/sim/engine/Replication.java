package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.EntityManager;
import com.ispf.plugin.sim.EventCalendar;
import com.ispf.plugin.sim.EventKinds;
import com.ispf.plugin.sim.abm.StatechartRuntime;
import com.ispf.plugin.sim.distribution.WeatherMarkov;
import com.ispf.plugin.sim.network.SimNetwork;
import com.ispf.plugin.sim.resource.ResourcePool;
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

/** Single-threaded DES replication (one replication = one thread). */
public final class Replication {

    private final CompiledSimModel model;

    public Replication(CompiledSimModel model) {
        this.model = model;
    }

    public SimResults run(long seed, Map<String, Double> params, Map<String, Object> initState, AtomicBoolean cancel) {
        return run(seed, params, initState, cancel, null, null);
    }

    public SimResults run(
            long seed,
            Map<String, Double> params,
            Map<String, Object> initState,
            AtomicBoolean cancel,
            RunControl runControl
    ) {
        return run(seed, params, initState, cancel, runControl, null);
    }

    /**
     * @param horizonMinutes when non-null, overrides the compiled model horizon for this run
     *                       ({@code round(horizonMinutes * ticksPerMinute)}); must be positive and finite
     */
    public SimResults run(
            long seed,
            Map<String, Double> params,
            Map<String, Object> initState,
            AtomicBoolean cancel,
            RunControl runControl,
            Double horizonMinutes
    ) {
        AtomicBoolean cancelled = cancel != null ? cancel : new AtomicBoolean(false);
        DesBlockEngine des = new DesBlockEngine(model);
        des.bindStatecharts(new StatechartStepper(model, des));

        Map<String, Double> effective = new LinkedHashMap<>(model.defaultParams());
        if (params != null) {
            effective.putAll(params);
        }

        SimRandom rng = new SimRandom(seed);
        EventCalendar calendar = new EventCalendar();
        EntityManager entities = new EntityManager();
        SimStatistics stats = new SimStatistics();
        List<Map<String, Object>> zoneTrace = new ArrayList<>();
        List<Map<String, Object>> poseTrace = new ArrayList<>();
        List<Map<String, Object>> entityPassports = new ArrayList<>();
        WeatherMarkov weather = model.newWeather();
        Map<String, Set<Integer>> waitersBySignal = new HashMap<>();
        Map<String, Deque<Integer>> combineQueues = new HashMap<>();
        Map<Integer, StatechartRuntime> statecharts = new HashMap<>();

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
                double cap = b.storeCapacityTons();
                String storeParam = model.storeCapacityParams().get(sid);
                if (storeParam != null && effective.containsKey(storeParam)) {
                    cap = effective.get(storeParam);
                }
                storeCap.put(sid, cap);
                storeTons.put(sid, 0.0);
            }
            blockQueues.put(b.id(), new ArrayDeque<>());
            combineQueues.put(b.id(), new ArrayDeque<>());
        }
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
        // Zone playback on by default (acceptance / Excel). Disable with outputs.zoneTrace=false for microbench.
        boolean traceZones = !Boolean.FALSE.equals(model.outputs().get("zoneTrace"))
                && !"false".equalsIgnoreCase(String.valueOf(model.outputs().getOrDefault("zoneTrace", "true")));
        // Pose / path animation: on when networks exist unless outputs.poseTrace=false; or force with poseTrace=true.
        boolean tracePoses = Boolean.TRUE.equals(model.outputs().get("poseTrace"))
                || "true".equalsIgnoreCase(String.valueOf(model.outputs().getOrDefault("poseTrace", "")))
                || (!networks.isEmpty()
                && !Boolean.FALSE.equals(model.outputs().get("poseTrace"))
                && !"false".equalsIgnoreCase(String.valueOf(model.outputs().getOrDefault("poseTrace", "true"))));
        ResourcePool[] poolArr = pools.values().toArray(ResourcePool[]::new);
        long now = 0L;
        long lastWeatherTick = 0L;
        boolean warmupCleared = model.warmupTicks() <= 0;
        EventCalendar.Event ev = new EventCalendar.Event();
        final long horizon = resolveHorizonTicks(model, horizonMinutes);
        ReplicationContext ctx = new ReplicationContext(calendar, entities, rng, stats, pools, storeTons, storeCap, blockQueues, networks,
                zoneTrace, poseTrace, entityPassports, waitersBySignal, combineQueues, weather, effective, traceZones,
                tracePoses, statecharts, runControl, horizon);

        for (CompiledSimModel.BlockDef b : model.blocks()) {
            if ("Source".equals(b.type()) || "Schedule".equals(b.type()) || "Enter".equals(b.type())) {
                DesBlockEngine.ParsedArrivals table = des.arrivalTable(b);
                if (table != null) {
                    // Always record skip counts, even when every row failed to parse.
                    des.scheduleHistoricalArrivals(ctx, b, table);
                } else {
                    des.scheduleNextArrival(ctx, b, now);
                }
            }
        }

        final boolean hasWeather = weather != null;
        final long weatherStep = hasWeather ? Math.max(1L, (long) (60 * model.ticksPerMinute())) : 0L;
        final long warmupTicks = model.warmupTicks();

        // E6 hybrid: integrate SD to each DES event time, then optional Sink deltas via bridge.
        CompiledSystemDynamics sdSpec = model.systemDynamics();
        SdModel sdModel = null;
        SdIntegrator sdIntegrator = null;
        HybridSdBridge.RecordingStub sdBridge = null;
        if (sdSpec != null) {
            sdModel = sdSpec.newModel(effective);
            sdIntegrator = sdSpec.newIntegrator();
            sdBridge = new HybridSdBridge.RecordingStub(sdModel);
        }
        ctx.sdModel = sdModel;
        ctx.sdIntegrator = sdIntegrator;
        ctx.sdBridge = sdBridge;
        ctx.sdSpec = sdSpec;

        while (!calendar.isEmpty() && !cancelled.get()) {
            if (runControl != null) {
                runControl.awaitBetweenEvents(cancelled);
                runControl.paceWallClock(1L);
                if (runControl.shouldPublishLive()) {
                    des.traces().publishLiveControl(ctx, now, runControl);
                }
            }
            if (cancelled.get()) {
                break;
            }
            if (!calendar.poll(ev)) {
                break;
            }
            if (ev.tick > horizon) {
                break;
            }
            now = ev.tick;
            ctx.now = now;
            if (sdIntegrator != null && sdModel != null) {
                double simTime = now / model.ticksPerMinute();
                sdIntegrator.integrateTo(sdModel, simTime);
            }
            if (hasWeather) {
                while (now - lastWeatherTick >= weatherStep) {
                    weather.step(rng.stream("weather"));
                    lastWeatherTick += weatherStep;
                    stats.increment("weather." + weather.state());
                }
            }
            if (!warmupCleared && now >= warmupTicks) {
                stats.resetForWarmup(now);
                for (ResourcePool p : pools.values()) {
                    p.resetBusyBaseline(now);
                }
                warmupCleared = true;
            }
            stats.event();
            for (ResourcePool p : poolArr) {
                p.advanceTime(now);
            }

            switch (ev.kind) {
                case EventKinds.ARRIVAL -> des.onArrival(ev, ctx, now);
                case EventKinds.END_DELAY, EventKinds.END_SERVICE -> des.onEndServiceOrDelay(ev, ctx, now);
                case EventKinds.MOVE_ARRIVE -> des.onMoveArrive(ev, ctx, now);
                case EventKinds.HOLD_CHECK -> des.onHoldCheck(ev, ctx, now);
                case EventKinds.RESOURCE_CALENDAR_WAKE -> des.onResourceCalendarWake(ev, ctx, now);
                default -> {
                }
            }
        }

        // Pure SD (no DES events) and hybrid: advance continuous state to the horizon.
        // Skip when cancelled so we do not burn CPU on a discarded run.
        if (sdIntegrator != null && sdModel != null && !cancelled.get()) {
            double sdHorizonMinutes = horizon / model.ticksPerMinute();
            if (sdHorizonMinutes >= sdModel.timeMinutes()) {
                sdIntegrator.integrateTo(sdModel, sdHorizonMinutes);
            }
        }

        // Snapshot summary stats at the end of the event loop BEFORE passport flush.
        // Flush must not release pools / grant waiters (that would observeQueueWait and
        // resume blocks after the horizon, distorting queue/live/KPI).
        Map<String, Integer> liveAtEnd = entities.liveByType();
        Map<String, Integer> disposedAtEnd = entities.disposedByType();
        Map<String, Double> resourceUtilAtEnd = new LinkedHashMap<>();
        Map<String, Double> resourceQueueAtEnd = new LinkedHashMap<>();
        for (var e : pools.entrySet()) {
            resourceUtilAtEnd.put(e.getKey(), e.getValue().utilization(now));
            resourceQueueAtEnd.put(e.getKey(), (double) e.getValue().queueLength());
        }
        Map<String, Double> kpi = stats.kpiMap(now);
        kpi.put("horizonTicks", (double) now);
        for (var e : resourceUtilAtEnd.entrySet()) {
            kpi.put("util." + e.getKey(), e.getValue());
        }
        Map<String, Object> statisticsAtEnd = stats.snapshot(now);

        boolean wasCancelled = cancelled.get();
        long flushTick = wasCancelled ? now : Math.max(now, horizon);
        String flushDisposition = wasCancelled ? "cancelled" : "horizon_flush";
        // Passport-only: no releaseEntityResource / releaseMoveHeld (no grantWaiters).
        des.flushIncompleteCombineQueues(ctx, flushTick, flushDisposition);
        des.flushLiveEntitiesAtHorizon(ctx, flushTick, flushDisposition);

        Map<String, Object> entityStats = new LinkedHashMap<>();
        entityStats.put("createdByType", entities.createdByType());
        entityStats.put("disposedByType", disposedAtEnd);
        entityStats.put("liveByType", liveAtEnd);
        entityStats.put("entities", List.copyOf(entityPassports));
        // Cap persisted zone playback for DB/Excel (full in-memory trace stays on SimResults).
        int zoneCap = Math.min(zoneTrace.size(), 5_000);
        entityStats.put("zoneTrace", List.copyOf(zoneTrace.subList(0, zoneCap)));
        entityStats.put("zoneTraceTruncated", zoneTrace.size() > zoneCap);
        int poseCap = Math.min(poseTrace.size(), 10_000);
        entityStats.put("poseTrace", List.copyOf(poseTrace.subList(0, poseCap)));
        entityStats.put("poseTraceTruncated", poseTrace.size() > poseCap);
        entityStats.put("animationFrames", des.traces().buildAnimationFrames(poseTrace, 500));
        if (weather != null) {
            entityStats.put("weather.final", weather.state());
        }
        for (var e : resourceUtilAtEnd.entrySet()) {
            entityStats.put("resource." + e.getKey() + ".util", e.getValue());
        }
        for (var e : resourceQueueAtEnd.entrySet()) {
            entityStats.put("resource." + e.getKey() + ".queue", e.getValue());
        }
        for (var e : pools.entrySet()) {
            entityStats.put("resource." + e.getKey() + ".capacity", e.getValue().capacity());
        }
        for (var e : storeTons.entrySet()) {
            entityStats.put("store." + e.getKey() + ".tons", e.getValue());
        }
        if (sdModel != null) {
            Map<String, Double> stocks = sdModel.stocksSnapshot();
            entityStats.put("sd.stocks", stocks);
            entityStats.put("sd.timeMinutes", sdModel.timeMinutes());
            if (!sdModel.auxIds().isEmpty()) {
                entityStats.put("sd.aux", sdModel.auxSnapshot());
            }
            for (var e : stocks.entrySet()) {
                kpi.put("sd." + e.getKey(), e.getValue());
            }
            kpi.put("sd.timeMinutes", sdModel.timeMinutes());
        }

        return new SimResults(seed, now, stats.eventsProcessed(), kpi, statisticsAtEnd, entityStats, zoneTrace,
                model.modelSha256());
    }

    /** Resolves an optional per-run horizon override in model minutes. */
    static long resolveHorizonTicks(CompiledSimModel model, Double horizonMinutes) {
        if (horizonMinutes == null) {
            return model.horizonTicks();
        }
        if (!Double.isFinite(horizonMinutes) || horizonMinutes <= 0.0) {
            throw new IllegalArgumentException("horizonMinutes must be a positive finite number");
        }
        return Math.max(1L, Math.round(horizonMinutes * model.ticksPerMinute()));
    }

    /** Visible for tests — see {@link CelIdentQualifier}. */
    static String qualifyBareIdents(String expression, String prefix) {
        return CelIdentQualifier.qualify(expression, prefix);
    }

}
