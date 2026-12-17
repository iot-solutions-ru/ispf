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
import com.ispf.plugin.sim.distribution.WeatherField;
import com.ispf.plugin.sim.network.SimNetwork;
import com.ispf.plugin.sim.resource.ResourcePool;
import com.ispf.plugin.sim.resource.ResourceUnit;
import com.ispf.plugin.sim.resource.ShiftCalendar;
import com.ispf.plugin.sim.resource.UnitRoster;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;

/** Bundles replication-local mutable state to keep method signatures short. */
final class ReplicationContext {
    final EventCalendar calendar;
    final EntityManager entities;
    final SimRandom rng;
    final SimStatistics stats;
    final Map<String, ResourcePool> pools;
    final Map<String, Double> storeTons;
    final Map<String, Double> storeCap;
    final Map<String, Deque<Integer>> blockQueues;
    final Map<String, SimNetwork> networks;
    final List<Map<String, Object>> zoneTrace;
    final List<Map<String, Object>> poseTrace;
    final List<Map<String, Object>> entityPassports;
    final Map<String, Set<Integer>> waitersBySignal;
    final Map<String, Deque<Integer>> combineQueues;
    final WeatherField weather;
    /** Run-scoped calendars (parametric rebuild). Falls back to the compiled map when empty. */
    Map<String, ShiftCalendar> calendars = Map.of();
    UnitRoster units = UnitRoster.empty();
    final Set<Integer> weatherWaiters = new LinkedHashSet<>();
    final Map<String, Deque<Integer>> retrieveWaiters = new HashMap<>();
    final Map<String, Deque<Integer>> storeWaiters = new HashMap<>();
    final Map<String, Deque<Integer>> segmentWaiters = new HashMap<>();
    final Map<String, Long> batchEpoch = new HashMap<>();
    long timeOrigin;
    final Map<String, Double> params;
    final boolean traceZones;
    final boolean tracePoses;
    final Map<Integer, StatechartRuntime> statecharts;
    final RunControl runControl;
    /** Effective horizon for this replication (compiled or per-run override). */
    final long horizonTicks;
    long now;
    SdModel sdModel;
    SdIntegrator sdIntegrator;
    HybridSdBridge.RecordingStub sdBridge;
    CompiledSystemDynamics sdSpec;

    ReplicationContext(
            EventCalendar calendar,
            EntityManager entities,
            SimRandom rng,
            SimStatistics stats,
            Map<String, ResourcePool> pools,
            Map<String, Double> storeTons,
            Map<String, Double> storeCap,
            Map<String, Deque<Integer>> blockQueues,
            Map<String, SimNetwork> networks,
            List<Map<String, Object>> zoneTrace,
            List<Map<String, Object>> poseTrace,
            List<Map<String, Object>> entityPassports,
            Map<String, Set<Integer>> waitersBySignal,
            Map<String, Deque<Integer>> combineQueues,
            WeatherField weather,
            Map<String, Double> params,
            boolean traceZones,
            boolean tracePoses,
            Map<Integer, StatechartRuntime> statecharts,
            RunControl runControl,
            long horizonTicks
    ) {
        this.calendar = calendar;
        this.entities = entities;
        this.rng = rng;
        this.stats = stats;
        this.pools = pools;
        this.storeTons = storeTons;
        this.storeCap = storeCap;
        this.blockQueues = blockQueues;
        this.networks = networks;
        this.zoneTrace = zoneTrace;
        this.poseTrace = poseTrace;
        this.entityPassports = entityPassports;
        this.waitersBySignal = waitersBySignal;
        this.combineQueues = combineQueues;
        this.weather = weather;
        this.params = params;
        this.traceZones = traceZones;
        this.tracePoses = tracePoses;
        this.statecharts = statecharts;
        this.runControl = runControl;
        this.horizonTicks = horizonTicks;
    }
}
