package com.ispf.plugin.sim.engine;

import com.ispf.expression.ExpressionEngine;
import com.ispf.plugin.sim.abm.Statechart;
import com.ispf.plugin.sim.distribution.Distribution;
import com.ispf.plugin.sim.distribution.WeatherMarkov;
import com.ispf.plugin.sim.network.SimNetwork;
import com.ispf.plugin.sim.resource.ShiftCalendar;
import com.ispf.plugin.sim.sd.CompiledSystemDynamics;
import com.ispf.plugin.sim.sd.SdModel;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Compiled, immutable simulation model ready for {@link Replication#run}.
 */
public final class CompiledSimModel {

    private final String id;
    private final String version;
    private final String modelSha256;
    private final long horizonTicks;
    private final long warmupTicks;
    private final double ticksPerMinute;
    private final List<BlockDef> blocks;
    private final Map<String, Integer> blockIndex;
    private final Map<String, Distribution> distributions;
    private final Map<String, Integer> resourceCapacities;
    /** resourceId -> parameter name that overrides capacity at run time (from capacity: "param.X"). */
    private final Map<String, String> resourceCapacityParams;
    /** storeId -> parameter name that overrides Store/Inventory capacityTons at run time (from capacityTons: "param.X"). */
    private final Map<String, String> storeCapacityParams;
    /** resourceId -> calendar id (shift gating for seize). */
    private final Map<String, String> resourceCalendars;
    private final Map<String, ShiftCalendar> calendars;
    private final Map<String, SimNetwork> networks;
    private final Map<String, Double> defaultParams;
    /** agentType -> default attribute values applied at Source create. */
    private final Map<String, Map<String, Object>> agentDefaults;
    /** agentType -> statechart id from agents[].statechart. */
    private final Map<String, String> agentStatecharts;
    /** Named statecharts compiled from document statecharts{}. */
    private final Map<String, Statechart> statecharts;
    /** Initial store levels compiled from init.map (storeId -> tons). */
    private final Map<String, Double> initStoreTons;
    private final Map<String, Object> outputs;
    /** Fresh weather chain per replication (null if model has no weather). */
    private final Supplier<WeatherMarkov> weatherFactory;
    private final ExpressionEngine expressionEngine;
    /** Optional system-dynamics blueprint ({@code systemDynamics} in sim-model-v1). */
    private final CompiledSystemDynamics systemDynamics;

    public CompiledSimModel(
            String id,
            String version,
            String modelSha256,
            long horizonTicks,
            long warmupTicks,
            double ticksPerMinute,
            List<BlockDef> blocks,
            Map<String, Distribution> distributions,
            Map<String, Integer> resourceCapacities,
            Map<String, String> resourceCapacityParams,
            Map<String, String> storeCapacityParams,
            Map<String, String> resourceCalendars,
            Map<String, ShiftCalendar> calendars,
            Map<String, SimNetwork> networks,
            Map<String, Double> defaultParams,
            Map<String, Map<String, Object>> agentDefaults,
            Map<String, String> agentStatecharts,
            Map<String, Statechart> statecharts,
            Map<String, Double> initStoreTons,
            Map<String, Object> outputs,
            Supplier<WeatherMarkov> weatherFactory,
            ExpressionEngine expressionEngine
    ) {
        this(
                id, version, modelSha256, horizonTicks, warmupTicks, ticksPerMinute, blocks,
                distributions, resourceCapacities, resourceCapacityParams, storeCapacityParams,
                resourceCalendars, calendars, networks, defaultParams, agentDefaults,
                agentStatecharts, statecharts, initStoreTons, outputs, weatherFactory,
                expressionEngine, null
        );
    }

    public CompiledSimModel(
            String id,
            String version,
            String modelSha256,
            long horizonTicks,
            long warmupTicks,
            double ticksPerMinute,
            List<BlockDef> blocks,
            Map<String, Distribution> distributions,
            Map<String, Integer> resourceCapacities,
            Map<String, String> resourceCapacityParams,
            Map<String, String> storeCapacityParams,
            Map<String, String> resourceCalendars,
            Map<String, ShiftCalendar> calendars,
            Map<String, SimNetwork> networks,
            Map<String, Double> defaultParams,
            Map<String, Map<String, Object>> agentDefaults,
            Map<String, String> agentStatecharts,
            Map<String, Statechart> statecharts,
            Map<String, Double> initStoreTons,
            Map<String, Object> outputs,
            Supplier<WeatherMarkov> weatherFactory,
            ExpressionEngine expressionEngine,
            CompiledSystemDynamics systemDynamics
    ) {
        this.id = id;
        this.version = version;
        this.modelSha256 = modelSha256;
        this.horizonTicks = horizonTicks;
        this.warmupTicks = warmupTicks;
        this.ticksPerMinute = ticksPerMinute;
        this.blocks = List.copyOf(blocks);
        Map<String, Integer> idx = new LinkedHashMap<>();
        for (int i = 0; i < blocks.size(); i++) {
            idx.put(blocks.get(i).id(), i);
        }
        this.blockIndex = Map.copyOf(idx);
        this.distributions = Map.copyOf(distributions);
        this.resourceCapacities = Map.copyOf(resourceCapacities);
        this.resourceCapacityParams = resourceCapacityParams == null ? Map.of() : Map.copyOf(resourceCapacityParams);
        this.storeCapacityParams = storeCapacityParams == null ? Map.of() : Map.copyOf(storeCapacityParams);
        this.resourceCalendars = resourceCalendars == null ? Map.of() : Map.copyOf(resourceCalendars);
        this.calendars = Map.copyOf(calendars);
        this.networks = Map.copyOf(networks);
        this.defaultParams = Map.copyOf(defaultParams);
        this.agentDefaults = agentDefaults == null ? Map.of() : copyAgentDefaults(agentDefaults);
        this.agentStatecharts = agentStatecharts == null ? Map.of() : Map.copyOf(agentStatecharts);
        this.statecharts = statecharts == null ? Map.of() : Map.copyOf(statecharts);
        this.initStoreTons = initStoreTons == null ? Map.of() : Map.copyOf(initStoreTons);
        this.outputs = outputs == null ? Map.of() : Map.copyOf(outputs);
        this.weatherFactory = weatherFactory;
        this.expressionEngine = expressionEngine != null ? expressionEngine : new ExpressionEngine();
        this.systemDynamics = systemDynamics;
    }

    private static Map<String, Map<String, Object>> copyAgentDefaults(Map<String, Map<String, Object>> src) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (var e : src.entrySet()) {
            out.put(e.getKey(), Map.copyOf(e.getValue()));
        }
        return Map.copyOf(out);
    }

    public String id() {
        return id;
    }

    public String version() {
        return version;
    }

    public String modelSha256() {
        return modelSha256;
    }

    public long horizonTicks() {
        return horizonTicks;
    }

    public long warmupTicks() {
        return warmupTicks;
    }

    public double ticksPerMinute() {
        return ticksPerMinute;
    }

    public List<BlockDef> blocks() {
        return blocks;
    }

    public Integer indexOf(String blockId) {
        return blockIndex.get(blockId);
    }

    public Map<String, Distribution> distributions() {
        return distributions;
    }

    public Map<String, Integer> resourceCapacities() {
        return resourceCapacities;
    }

    public Map<String, String> resourceCapacityParams() {
        return resourceCapacityParams;
    }

    public Map<String, String> storeCapacityParams() {
        return storeCapacityParams;
    }

    public Map<String, String> resourceCalendars() {
        return resourceCalendars;
    }

    public Map<String, ShiftCalendar> calendars() {
        return calendars;
    }

    public Map<String, SimNetwork> networks() {
        return networks;
    }

    public Map<String, Double> defaultParams() {
        return defaultParams;
    }

    public Map<String, Map<String, Object>> agentDefaults() {
        return agentDefaults;
    }

    public Map<String, String> agentStatecharts() {
        return agentStatecharts;
    }

    public Map<String, Statechart> statecharts() {
        return statecharts;
    }

    public Map<String, Double> initStoreTons() {
        return initStoreTons;
    }

    public Map<String, Object> outputs() {
        return outputs;
    }

    public WeatherMarkov newWeather() {
        return weatherFactory != null ? weatherFactory.get() : null;
    }

    public ExpressionEngine expressionEngine() {
        return expressionEngine;
    }

    /** Compiled {@code systemDynamics} block, or {@code null} when the model is DES-only. */
    public CompiledSystemDynamics systemDynamics() {
        return systemDynamics;
    }

    /**
     * Fresh mutable {@link SdModel} for one replication using compiled default params,
     * or {@code null} when no {@code systemDynamics} was compiled.
     */
    public SdModel newSdModel() {
        return newSdModel(Map.of());
    }

    /**
     * Fresh mutable {@link SdModel} with effective params ({@link #defaultParams()} overridden
     * by {@code params}), or {@code null} when no {@code systemDynamics} was compiled.
     */
    public SdModel newSdModel(Map<String, Double> params) {
        if (systemDynamics == null) {
            return null;
        }
        Map<String, Double> effective = new LinkedHashMap<>(defaultParams);
        if (params != null && !params.isEmpty()) {
            effective.putAll(params);
        }
        return systemDynamics.newModel(effective);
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
     * @param horizonMinutes optional per-run horizon override in model minutes (see {@link Replication#run})
     */
    public SimResults run(
            long seed,
            Map<String, Double> params,
            Map<String, Object> initState,
            AtomicBoolean cancel,
            RunControl runControl,
            Double horizonMinutes
    ) {
        return new Replication(this).run(seed, params, initState, cancel, runControl, horizonMinutes);
    }

    /** One flow block. */
    public record BlockDef(
            String id,
            String type,
            String agentType,
            String next,
            List<String> nextCandidates,
            List<Double> nextProbabilities,
            List<String> seizeResources,
            int seizeUnits,
            String delayDist,
            double delayConstantMinutes,
            String untilCalendar,
            String storeId,
            double storeCapacityTons,
            String networkId,
            String fromNode,
            String toNode,
            int transporterCapacity,
            String zone,
            String conditionCel,
            String weatherGate,
            String signalName,
            int splitCount,
            int batchSize,
            Map<String, Object> raw
    ) {
        public String seizeResource() {
            return seizeResources == null || seizeResources.isEmpty() ? null : seizeResources.getFirst();
        }
    }
}
