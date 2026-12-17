package com.ispf.plugin.sim.model;

import com.ispf.expression.ExpressionEngine;
import com.ispf.plugin.sim.abm.Statechart;
import com.ispf.plugin.sim.distribution.Distribution;
import com.ispf.plugin.sim.distribution.Distributions;
import com.ispf.plugin.sim.distribution.WeatherField;
import com.ispf.plugin.sim.distribution.WeatherMarkov;
import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.network.SimNetwork;
import com.ispf.plugin.sim.resource.ResourceUnit;
import com.ispf.plugin.sim.resource.ShiftCalendar;
import com.ispf.plugin.sim.resource.ShiftCalendars;
import com.ispf.plugin.sim.sd.CompiledSystemDynamics;
import com.ispf.plugin.sim.sd.SdModel;
import com.ispf.plugin.sim.spi.SimBlockExpansionPass;
import com.ispf.plugin.sim.spi.SimBlockProvider;
import com.ispf.plugin.sim.spi.SimBlockProviders;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * Compiles a sim-model-v1 document into {@link CompiledSimModel}.
 * CEL expressions are compiled once via {@link ExpressionEngine} when present.
 * <p>
 * Before validation, unknown {@code flow[].block} types are offered to
 * {@link SimBlockProvider}s discovered via {@link java.util.ServiceLoader}
 * (see {@link SimBlockExpansionPass}).
 * </p>
 */
public final class SimModelCompiler {

    private final ExpressionEngine expressionEngine;
    private final SimModelValidator validator = new SimModelValidator();
    private final SimBlockExpansionPass expansionPass;

    public SimModelCompiler() {
        this(new ExpressionEngine());
    }

    public SimModelCompiler(ExpressionEngine expressionEngine) {
        this(expressionEngine, new SimBlockExpansionPass(SimBlockProviders.load()));
    }

    public SimModelCompiler(ExpressionEngine expressionEngine, SimBlockExpansionPass expansionPass) {
        this.expressionEngine = expressionEngine;
        this.expansionPass = expansionPass;
    }

    public SimModelCompiler(ExpressionEngine expressionEngine, List<SimBlockProvider> providers) {
        this(expressionEngine, new SimBlockExpansionPass(providers));
    }

    /**
     * Expand provider macros then validate+compile. Does not mutate {@code doc}.
     */
    public CompiledSimModel compile(Map<String, Object> doc) {
        Map<String, Object> expanded = expansionPass.expand(doc);
        List<SimValidationError> errors = validator.validate(expanded);
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException("Invalid sim-model-v1: " + errors.getFirst().code()
                    + " at " + errors.getFirst().path() + " — " + errors.getFirst().hint());
        }
        return compileValidated(expanded);
    }

    /** Expand {@link SimBlockProvider} macros without compiling (for tests / tooling). */
    public Map<String, Object> expandProviders(Map<String, Object> doc) {
        return expansionPass.expand(doc);
    }

    private CompiledSimModel compileValidated(Map<String, Object> doc) {

        String id = String.valueOf(doc.get("id"));
        String version = String.valueOf(doc.getOrDefault("version", "0.0.0"));
        Map<String, Object> time = map(doc.get("time"));
        String unit = String.valueOf(time.getOrDefault("unit", "min"));
        double ticksPerMinute = switch (unit) {
            case "s", "sec", "second" -> 1.0 / 60.0;
            case "ms" -> 1.0 / 60_000.0;
            case "h", "hour" -> 60.0;
            default -> 1.0; // minutes: 1 tick = 1 minute by default for MVP models
        };
        // Prefer explicit tickResolutionMs
        if (time.get("tickResolutionMs") instanceof Number n) {
            ticksPerMinute = 60_000.0 / n.doubleValue();
        }
        long horizonTicks = parseHorizon(time.get("horizon"), ticksPerMinute);
        // Missing warmup must be 0 — parseHorizon(null) defaults to 15d (horizon default), which
        // would silently reset KPI counters mid-run and break λ̂ / Little checks.
        long warmupTicks = time.get("warmup") == null ? 0L : parseHorizon(time.get("warmup"), ticksPerMinute);

        Map<String, Double> defaultParams = new LinkedHashMap<>();
        Object paramsObj = doc.get("parameters");
        if (paramsObj instanceof List<?> list) {
            for (Object p : list) {
                Map<String, Object> pm = map(p);
                String name = String.valueOf(pm.get("name"));
                if (pm.get("default") instanceof Number n) {
                    defaultParams.put(name, n.doubleValue());
                }
            }
        } else if (paramsObj instanceof Map<?, ?> pm) {
            for (var e : pm.entrySet()) {
                if (e.getValue() instanceof Number n) {
                    defaultParams.put(String.valueOf(e.getKey()), n.doubleValue());
                } else if (e.getValue() instanceof Map<?, ?> nested && nested.get("default") instanceof Number n) {
                    defaultParams.put(String.valueOf(e.getKey()), n.doubleValue());
                }
            }
        }

        Map<String, Distribution> distributions = new LinkedHashMap<>();
        Object distributionsObj = doc.get("distributions");
        if (distributionsObj instanceof List<?> distList) {
            for (Object item : distList) {
                Map<String, Object> spec = map(item);
                Object idObj = spec.get("id");
                if (idObj == null || String.valueOf(idObj).isBlank()) {
                    continue;
                }
                distributions.put(String.valueOf(idObj), Distributions.fromSpec(spec));
            }
        } else {
            Map<String, Object> distMap = map(distributionsObj);
            for (var e : distMap.entrySet()) {
                distributions.put(e.getKey(), Distributions.fromSpec(map(e.getValue())));
            }
        }

        Map<String, Integer> resourceCapacities = new LinkedHashMap<>();
        Map<String, String> resourceCapacityParams = new LinkedHashMap<>();
        Map<String, String> storeCapacityParams = new LinkedHashMap<>();
        Map<String, String> resourceCalendars = new LinkedHashMap<>();
        Map<String, List<ResourceUnit>> resourceUnits = new LinkedHashMap<>();
        Object resourcesObj = doc.get("resources");
        if (resourcesObj instanceof List<?> list) {
            for (Object r : list) {
                Map<String, Object> rm = map(r);
                String rid = String.valueOf(rm.get("id"));
                int cap = 1;
                Object capacity = rm.get("capacity");
                boolean capacitySet = false;
                if (capacity instanceof Number n) {
                    cap = n.intValue();
                    capacitySet = true;
                } else if (capacity instanceof String s && s.startsWith("param.")) {
                    String pn = s.substring("param.".length());
                    resourceCapacityParams.put(rid, pn);
                    cap = defaultParams.getOrDefault(pn, 1.0).intValue();
                    capacitySet = true;
                }
                if (rm.get("units") instanceof List<?> ul) {
                    List<ResourceUnit> parsed = new ArrayList<>();
                    for (Object item : ul) {
                        Map<String, Object> um = map(item);
                        if (um.get("id") == null || String.valueOf(um.get("id")).isBlank()) {
                            continue;
                        }
                        parsed.add(ResourceUnit.fromMap(um));
                    }
                    if (!parsed.isEmpty()) {
                        resourceUnits.put(rid, List.copyOf(parsed));
                        if (!capacitySet) {
                            cap = parsed.size();
                        }
                    }
                }
                resourceCapacities.put(rid, cap);
                if (rm.get("calendar") instanceof String calId && !calId.isBlank()) {
                    resourceCalendars.put(rid, calId);
                }
            }
        }

        Map<String, Map<String, Object>> calendarSpecs = new LinkedHashMap<>();
        Object calObj = doc.get("calendars");
        if (calObj instanceof Map<?, ?> cm) {
            for (var e : cm.entrySet()) {
                calendarSpecs.put(String.valueOf(e.getKey()), map(e.getValue()));
            }
        }
        Map<String, ShiftCalendar> calendars = ShiftCalendars.buildAll(calendarSpecs, defaultParams, ticksPerMinute);

        Map<String, SimNetwork> networks = new LinkedHashMap<>();
        Object netObj = doc.get("networks");
        if (netObj instanceof Map<?, ?> nm) {
            for (var e : nm.entrySet()) {
                Map<String, Object> n = map(e.getValue());
                SimNetwork net = new SimNetwork(String.valueOf(e.getKey()));
                Object nodes = n.get("nodes");
                if (nodes instanceof List<?> nl) {
                    for (Object node : nl) {
                        Map<String, Object> nd = map(node);
                        net.addNode(
                                String.valueOf(nd.get("id")),
                                nd.get("x") instanceof Number x ? x.doubleValue() : 0,
                                nd.get("y") instanceof Number y ? y.doubleValue() : 0
                        );
                    }
                }
                Object segs = n.get("segments");
                if (segs instanceof List<?> sl) {
                    for (Object seg : sl) {
                        Map<String, Object> sg = map(seg);
                        net.addSegment(
                                String.valueOf(sg.get("id")),
                                String.valueOf(sg.get("from")),
                                String.valueOf(sg.get("to")),
                                sg.get("lengthM") instanceof Number len ? len.doubleValue() : 100,
                                sg.get("speedMps") instanceof Number sp ? sp.doubleValue() : 5,
                                sg.get("capacity") instanceof Number cap ? cap.intValue() : 1
                        );
                    }
                }
                networks.put(String.valueOf(e.getKey()), net);
            }
        }

        Map<String, Statechart> statecharts = new LinkedHashMap<>();
        Object statechartsObj = doc.get("statecharts");
        if (statechartsObj instanceof Map<?, ?> scm) {
            for (var e : scm.entrySet()) {
                String chartId = String.valueOf(e.getKey());
                if (chartId.isBlank() || "null".equals(chartId)) {
                    continue;
                }
                statecharts.put(chartId, Statechart.fromMap(map(e.getValue())));
            }
        }

        Map<String, Map<String, Object>> agentDefaults = new LinkedHashMap<>();
        Map<String, String> agentStatecharts = new LinkedHashMap<>();
        Object agentsObj = doc.get("agents");
        if (agentsObj instanceof List<?> agentList) {
            for (Object item : agentList) {
                Map<String, Object> am = map(item);
                Object idObj = am.get("id");
                if (idObj == null || String.valueOf(idObj).isBlank()) {
                    continue;
                }
                String agentId = String.valueOf(idObj);
                Map<String, Object> defaults = new LinkedHashMap<>();
                if (am.get("defaults") instanceof Map<?, ?> dm) {
                    for (var e : dm.entrySet()) {
                        defaults.put(String.valueOf(e.getKey()), e.getValue());
                    }
                }
                agentDefaults.put(agentId, defaults);
                if (am.get("statechart") instanceof String sc && !sc.isBlank()) {
                    agentStatecharts.put(agentId, sc);
                }
            }
        } else if (agentsObj instanceof Map<?, ?> am) {
            for (var e : am.entrySet()) {
                Map<String, Object> body = map(e.getValue());
                Map<String, Object> defaults = new LinkedHashMap<>();
                if (body.get("defaults") instanceof Map<?, ?> dm) {
                    for (var d : dm.entrySet()) {
                        defaults.put(String.valueOf(d.getKey()), d.getValue());
                    }
                }
                String agentId = String.valueOf(e.getKey());
                agentDefaults.put(agentId, defaults);
                if (body.get("statechart") instanceof String sc && !sc.isBlank()) {
                    agentStatecharts.put(agentId, sc);
                }
            }
        }
        for (var e : agentStatecharts.entrySet()) {
            if (!statecharts.containsKey(e.getValue())) {
                throw new IllegalArgumentException(
                        "Invalid sim-model-v1: agent '" + e.getKey() + "' references unknown statechart '"
                                + e.getValue() + "'");
            }
        }

        // Compile any CEL strings found on blocks (route/delay) once — keep AST warm in ExpressionEngine cache.
        List<?> flow = doc.get("flow") instanceof List<?> fl ? fl : List.of();
        List<CompiledSimModel.BlockDef> blocks = new ArrayList<>();
        for (Object item : flow) {
            Map<String, Object> b = map(item);
            String bid = String.valueOf(b.get("id"));
            String type = String.valueOf(b.get("block"));
            String agent = b.get("agent") != null ? String.valueOf(b.get("agent")) : null;
            String next = b.get("next") != null ? String.valueOf(b.get("next")) : null;
            List<String> candidates = null;
            List<Double> probs = null;
            if (b.get("nextCandidates") instanceof List<?> nc) {
                candidates = new ArrayList<>();
                for (Object c : nc) {
                    candidates.add(String.valueOf(c));
                }
            }
            if (b.get("probabilities") instanceof List<?> pr) {
                probs = new ArrayList<>();
                for (Object p : pr) {
                    probs.add(((Number) p).doubleValue());
                }
            }
            List<String> seizeResources = new ArrayList<>();
            int seizeUnits = 1;
            if (b.get("seize") instanceof List<?> sz) {
                for (Object s : sz) {
                    seizeResources.add(String.valueOf(s));
                }
            } else if (b.get("seize") instanceof String s) {
                seizeResources.add(s);
            }
            if (b.get("seizeUnits") instanceof Number n) {
                seizeUnits = n.intValue();
            }
            String delayDist = null;
            double delayConst = 0;
            Object delay = b.get("delay");
            if (delay instanceof String ds) {
                if (ds.startsWith("dist.")) {
                    delayDist = ds.substring("dist.".length());
                } else if (ds.chars().allMatch(ch -> Character.isDigit(ch) || ch == '.')) {
                    delayConst = Double.parseDouble(ds);
                } else {
                    // CEL expression — compile once for cache warmth; numeric eval at runtime still uses dist/const path in MVP
                    try {
                        expressionEngine.compile(ds);
                    } catch (Exception ignored) {
                        // keep structural compile successful; runtime uses fallbacks
                    }
                }
            } else if (delay instanceof Number n) {
                delayConst = n.doubleValue();
            } else if (delay instanceof Map<?, ?> dm) {
                String inlineId = bid + "__delay";
                distributions.put(inlineId, Distributions.fromSpec(map(dm)));
                delayDist = inlineId;
            }
            // Source interarrival
            if ("Source".equals(type)) {
                Object rate = b.get("ratePerMinute");
                if (rate instanceof Number n) {
                    delayConst = 1.0 / n.doubleValue();
                }
                Object inter = b.get("interarrival");
                if (inter instanceof String s && s.startsWith("dist.")) {
                    delayDist = s.substring("dist.".length());
                } else if (inter instanceof Number n) {
                    delayConst = n.doubleValue();
                } else if (inter instanceof Map<?, ?> im) {
                    String inlineId = bid + "__interarrival";
                    distributions.put(inlineId, Distributions.fromSpec(map(im)));
                    delayDist = inlineId;
                }
                Object schedule = b.get("schedule");
                if (schedule instanceof String s && s.startsWith("dist.")) {
                    delayDist = s.substring("dist.".length());
                }
            }
            String untilCal = null;
            Object until = b.get("until");
            if (until instanceof String u && u.startsWith("calendar.")) {
                String rest = u.substring("calendar.".length());
                int dot = rest.indexOf('.');
                untilCal = dot > 0 ? rest.substring(0, dot) : rest;
            }
            if (b.get("calendar") instanceof String c) {
                untilCal = c;
            }
            String storeId = b.get("storage") != null ? String.valueOf(b.get("storage"))
                    : (b.get("storeId") != null ? String.valueOf(b.get("storeId")) : bid);
            Object storeCapRaw = b.get("capacityTons") != null ? b.get("capacityTons") : b.get("capacity");
            double storeCap = 0;
            if (storeCapRaw instanceof Number n) {
                storeCap = n.doubleValue();
            } else if (storeCapRaw instanceof String s && s.startsWith("param.")) {
                String pn = s.substring("param.".length());
                storeCap = defaultParams.getOrDefault(pn, 0.0);
                if ("Store".equals(type) || "Inventory".equals(type)) {
                    storeCapacityParams.put(storeId, pn);
                }
            }
            String networkId = b.get("network") != null ? String.valueOf(b.get("network")) : null;
            String fromNode = b.get("from") != null ? String.valueOf(b.get("from")) : null;
            String toNode = b.get("to") != null ? String.valueOf(b.get("to")) : null;
            // 0 means "unset" so Batch prefers batchSize/size; runtime Batch falls back to 3.
            int transporterCap = b.get("trailerCapacity") instanceof Number n ? n.intValue() : 0;
            String zone = b.get("zone") != null ? String.valueOf(b.get("zone")) : bid;
            String conditionCel = b.get("condition") instanceof String cond ? cond : null;
            String weatherGate = b.get("weather") != null ? String.valueOf(b.get("weather"))
                    : (b.get("weatherGate") != null ? String.valueOf(b.get("weatherGate")) : null);
            // Wait/Signal: signal/name fields, else conventional "default" channel so bare pairs rendezvous.
            // Do not treat display `name` on unrelated blocks as a signal channel.
            String signalName = null;
            if ("Wait".equals(type) || "Signal".equals(type)) {
                signalName = b.get("signal") != null ? String.valueOf(b.get("signal"))
                        : (b.get("name") != null ? String.valueOf(b.get("name")) : "default");
            } else if (b.get("signal") != null) {
                signalName = String.valueOf(b.get("signal"));
            }
            int splitCount = b.get("copies") instanceof Number n ? n.intValue()
                    : (b.get("count") instanceof Number n2 ? n2.intValue() : 2);
            int batchSize = b.get("batchSize") instanceof Number n ? n.intValue()
                    : (b.get("size") instanceof Number n2 ? n2.intValue() : 0);
            double batchTimeout = b.get("batchTimeoutMinutes") instanceof Number n ? n.doubleValue()
                    : (b.get("batchTimeout") instanceof Number n2 ? n2.doubleValue() : 0);
            String weatherZone = b.get("weatherZone") instanceof String wz ? wz
                    : (b.get("weatherArea") instanceof String wa ? wa : null);
            boolean batchPerUnit = Boolean.TRUE.equals(b.get("batchPerUnit"));

            // Warm CEL for route/delay/priority/Custom onEnter (compiled once, cached in ExpressionEngine).
            if (conditionCel != null) {
                try {
                    expressionEngine.compile(conditionCel);
                } catch (Exception ignored) {
                }
            }
            if (b.get("delay") instanceof String ds && !ds.startsWith("dist.")
                    && !ds.chars().allMatch(ch -> Character.isDigit(ch) || ch == '.')) {
                try {
                    expressionEngine.compile(ds);
                } catch (Exception ignored) {
                }
            }
            if (b.get("priority") instanceof String ps) {
                try {
                    expressionEngine.compile(ps);
                } catch (Exception ignored) {
                }
            }
            if (b.get("onEnter") instanceof String oe) {
                try {
                    expressionEngine.compile(oe);
                } catch (Exception ignored) {
                }
            }

            blocks.add(new CompiledSimModel.BlockDef(
                    bid, type, agent, next, candidates, probs, List.copyOf(seizeResources), seizeUnits,
                    delayDist, delayConst, untilCal, storeId, storeCap, networkId, fromNode, toNode,
                    transporterCap, zone, conditionCel, weatherGate, signalName, splitCount, batchSize,
                    batchTimeout, weatherZone, batchPerUnit, Map.copyOf(b)
            ));
        }

        Map<String, Object> outputs = map(doc.get("outputs"));

        Map<String, Double> initStoreTons = new LinkedHashMap<>();
        Map<String, String> initStoreParams = new LinkedHashMap<>();
        Map<String, Object> init = map(doc.get("init"));
        Object initMap = init.get("map");
        if (initMap instanceof List<?> rows) {
            for (Object row : rows) {
                Map<String, Object> m = map(row);
                String target = m.get("target") != null ? String.valueOf(m.get("target")) : "";
                String storeId = target.endsWith(".tons")
                        ? target.substring(0, target.length() - ".tons".length())
                        : target;
                if (storeId.isBlank()) {
                    continue;
                }
                if (m.get("value") instanceof Number n) {
                    initStoreTons.put(storeId, n.doubleValue());
                } else if (m.get("value") instanceof String s && s.startsWith("param.")) {
                    String pn = s.substring("param.".length());
                    initStoreParams.put(storeId, pn);
                    initStoreTons.put(storeId, defaultParams.getOrDefault(pn, 0.0));
                }
            }
        }

        java.util.function.Supplier<WeatherField> weatherFactory = compileWeather(weatherOf(doc));

        CompiledSystemDynamics systemDynamics = null;
        if (doc.get("systemDynamics") instanceof Map<?, ?>) {
            systemDynamics = compileSystemDynamics(map(doc.get("systemDynamics")), defaultParams);
        }

        // Document hash over canonical JSON of the validated document (not just id/version/size).
        String sha = sha256(canonicalJson(doc));

        return new CompiledSimModel(
                id, version, sha, horizonTicks, warmupTicks, ticksPerMinute, blocks,
                distributions, resourceCapacities, resourceCapacityParams, storeCapacityParams, resourceCalendars,
                resourceUnits, calendars, calendarSpecs, networks, defaultParams, agentDefaults, agentStatecharts,
                statecharts, initStoreTons, initStoreParams, outputs, weatherFactory, expressionEngine, systemDynamics
        );
    }

    private CompiledSystemDynamics compileSystemDynamics(
            Map<String, Object> sd,
            Map<String, Double> defaultParams
    ) {
        double step = sd.get("stepMinutes") instanceof Number n ? n.doubleValue() : 0.05;
        CompiledSystemDynamics.IntegratorKind kind = CompiledSystemDynamics.parseIntegrator(sd.get("integrator"));

        List<CompiledSystemDynamics.StockSeed> stocks = new ArrayList<>();
        Object stocksObj = sd.get("stocks");
        if (stocksObj instanceof List<?> list) {
            for (Object item : list) {
                Map<String, Object> sm = map(item);
                String sid = String.valueOf(sm.get("id"));
                double initial = sm.get("initial") instanceof Number n ? n.doubleValue() : 0.0;
                stocks.add(new CompiledSystemDynamics.StockSeed(sid, initial));
            }
        }

        List<CompiledSystemDynamics.AuxSeed> aux = new ArrayList<>();
        Object auxObj = sd.get("aux");
        if (auxObj instanceof List<?> list) {
            for (Object item : list) {
                Map<String, Object> am = map(item);
                String aid = String.valueOf(am.get("id"));
                aux.add(new CompiledSystemDynamics.AuxSeed(aid, compileSdFormula(am.get("value"))));
            }
        }

        List<CompiledSystemDynamics.FlowSeed> flows = new ArrayList<>();
        Object flowsObj = sd.get("flows");
        if (flowsObj instanceof List<?> list) {
            for (Object item : list) {
                Map<String, Object> fm = map(item);
                String fid = String.valueOf(fm.get("id"));
                String source = nullableId(fm.get("source"));
                String target = nullableId(fm.get("target"));
                flows.add(new CompiledSystemDynamics.FlowSeed(
                        fid, source, target, compileSdFormula(fm.get("rate"))));
            }
        }

        Map<String, Double> onSink = Map.of();
        Map<String, Double> onStateTransition = Map.of();
        Object coupling = sd.get("desCoupling");
        if (coupling instanceof Map<?, ?>) {
            Map<String, Object> c = map(coupling);
            onSink = CompiledSystemDynamics.parseDeltas(c.get("onSink"), "desCoupling.onSink");
            onStateTransition = CompiledSystemDynamics.parseDeltas(
                    c.get("onStateTransition"), "desCoupling.onStateTransition");
        }

        double relTol = sd.get("adaptiveRelTol") instanceof Number n ? n.doubleValue() : 1e-6;
        double absTol = sd.get("adaptiveAbsTol") instanceof Number n ? n.doubleValue() : 1e-9;
        double minStep = sd.get("adaptiveMinStepMinutes") instanceof Number n
                ? n.doubleValue()
                : Double.NaN;

        return new CompiledSystemDynamics(
                stocks, flows, aux, step, kind, onSink, onStateTransition, defaultParams,
                relTol, absTol, minStep);
    }

    private static String nullableId(Object raw) {
        if (raw == null) {
            return null;
        }
        String s = String.valueOf(raw).trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) {
            return null;
        }
        return s;
    }

    /**
     * Rate / aux formula: number, {@code {const}}, {@code {proportional:{stock|aux,k}}},
     * {@code {linear:{terms:[{stock|aux,k}], const}}}, or a CEL string such as
     * {@code payload.drainRate} where stocks and <em>per-run</em> params are fields of
     * {@code payload}. Aux is not placed on {@code payload} (avoids recursion when an aux
     * formula is itself CEL) — use proportional/linear to reference other aux.
     */
    private ToDoubleFunction<SdModel> compileSdFormula(Object spec) {
        if (spec == null) {
            throw new IllegalArgumentException("systemDynamics formula is required");
        }
        if (spec instanceof Number n) {
            double v = n.doubleValue();
            return model -> v;
        }
        if (spec instanceof String s) {
            String trimmed = s.trim();
            try {
                double v = Double.parseDouble(trimmed);
                return model -> v;
            } catch (NumberFormatException ignored) {
                expressionEngine.validatePayloadCelCompile(trimmed);
                return model -> evalSdCel(trimmed, model);
            }
        }
        if (spec instanceof Map<?, ?>) {
            Map<String, Object> m = map(spec);
            if (m.containsKey("const")) {
                Object raw = m.get("const");
                if (!(raw instanceof Number n)) {
                    throw new IllegalArgumentException("systemDynamics const must be numeric");
                }
                double v = n.doubleValue();
                return model -> v;
            }
            if (m.containsKey("proportional")) {
                Map<String, Object> p = map(m.get("proportional"));
                double k = p.get("k") instanceof Number n ? n.doubleValue() : 1.0;
                if (p.get("stock") != null) {
                    String stockId = String.valueOf(p.get("stock"));
                    return model -> k * model.level(stockId);
                }
                if (p.get("aux") != null) {
                    String auxId = String.valueOf(p.get("aux"));
                    return model -> k * model.auxValue(auxId);
                }
                throw new IllegalArgumentException("proportional requires stock or aux");
            }
            if (m.containsKey("linear")) {
                Map<String, Object> lin = map(m.get("linear"));
                Object constRaw = lin.get("const");
                if (constRaw != null && !(constRaw instanceof Number)) {
                    throw new IllegalArgumentException("systemDynamics linear.const must be numeric");
                }
                double c = constRaw instanceof Number n ? n.doubleValue() : 0.0;
                List<ToDoubleFunction<SdModel>> terms = new ArrayList<>();
                if (lin.get("terms") instanceof List<?> termList) {
                    for (Object t : termList) {
                        Map<String, Object> tm = map(t);
                        double k = tm.get("k") instanceof Number n ? n.doubleValue() : 1.0;
                        if (tm.get("stock") != null) {
                            String stockId = String.valueOf(tm.get("stock"));
                            terms.add(model -> k * model.level(stockId));
                        } else if (tm.get("aux") != null) {
                            String auxId = String.valueOf(tm.get("aux"));
                            terms.add(model -> k * model.auxValue(auxId));
                        } else {
                            throw new IllegalArgumentException("linear term requires stock or aux");
                        }
                    }
                }
                return model -> {
                    double sum = c;
                    for (ToDoubleFunction<SdModel> term : terms) {
                        sum += term.applyAsDouble(model);
                    }
                    return sum;
                };
            }
            if (m.containsKey("cel") || m.containsKey("expr")) {
                Object exprObj = m.containsKey("cel") ? m.get("cel") : m.get("expr");
                String expr = String.valueOf(exprObj);
                expressionEngine.validatePayloadCelCompile(expr);
                return model -> evalSdCel(expr, model);
            }
        }
        throw new IllegalArgumentException("unsupported systemDynamics formula: " + spec);
    }

    private double evalSdCel(String expr, SdModel model) {
        // Stocks + per-run params only — avoids recursion when an aux formula itself is CEL.
        // Flow/aux formulas that need other aux should use proportional/linear terms.
        Map<String, Object> payload = new LinkedHashMap<>(model.stocksSnapshot());
        for (var e : model.params().entrySet()) {
            payload.putIfAbsent(e.getKey(), e.getValue());
        }
        Object out = expressionEngine.evaluateWithPayload(expr, payload);
        if (!(out instanceof Number n)) {
            throw new IllegalStateException("SD CEL '" + expr + "' did not return a number");
        }
        return n.doubleValue();
    }

    private static Map<String, Object> weatherOf(Map<String, Object> doc) {
        return map(doc.get("weather"));
    }

    private static java.util.function.Supplier<WeatherField> compileWeather(Map<String, Object> weather) {
        if (weather.isEmpty()) {
            return null;
        }
        if (weather.get("zones") instanceof Map<?, ?> zones) {
            Map<String, Map<String, Object>> specs = new LinkedHashMap<>();
            for (var e : zones.entrySet()) {
                Map<String, Object> spec = map(e.getValue());
                if (markov(spec) != null) {
                    specs.put(String.valueOf(e.getKey()), spec);
                }
            }
            if (specs.isEmpty()) {
                return null;
            }
            return () -> {
                Map<String, WeatherMarkov> built = new LinkedHashMap<>();
                for (var e : specs.entrySet()) {
                    built.put(e.getKey(), markov(e.getValue()));
                }
                return new WeatherField(built, false);
            };
        }
        if (markov(weather) == null) {
            return null;
        }
        Map<String, Object> spec = weather;
        return () -> new WeatherField(Map.of(WeatherField.DEFAULT_ZONE, markov(spec)), true);
    }

    private static WeatherMarkov markov(Map<String, Object> weather) {
        if (!(weather.get("states") instanceof List<?> statesRaw) || statesRaw.isEmpty()) {
            return null;
        }
        String[] states = statesRaw.stream().map(String::valueOf).toArray(String[]::new);
        double[][] transition = new double[states.length][states.length];
        if (weather.get("transition") instanceof List<?> rows) {
            for (int i = 0; i < rows.size() && i < states.length; i++) {
                if (rows.get(i) instanceof List<?> row) {
                    for (int j = 0; j < row.size() && j < states.length; j++) {
                        if (row.get(j) instanceof Number n) {
                            transition[i][j] = n.doubleValue();
                        }
                    }
                }
            }
        }
        String start = String.valueOf(weather.getOrDefault("start", states[0]));
        int startIdx = 0;
        for (int i = 0; i < states.length; i++) {
            if (states[i].equals(start)) {
                startIdx = i;
                break;
            }
        }
        return new WeatherMarkov(states, transition, startIdx);
    }

    private static long parseHorizon(Object raw, double ticksPerMinute) {
        if (raw == null) {
            return Math.round(15 * 24 * 60 * ticksPerMinute); // 15 days default
        }
        if (raw instanceof Number n) {
            return Math.round(n.doubleValue() * ticksPerMinute);
        }
        String s = String.valueOf(raw).trim();
        if (s.endsWith("d")) {
            return Math.round(Double.parseDouble(s.substring(0, s.length() - 1)) * 24 * 60 * ticksPerMinute);
        }
        if (s.endsWith("h")) {
            return Math.round(Double.parseDouble(s.substring(0, s.length() - 1)) * 60 * ticksPerMinute);
        }
        if (s.endsWith("min") || s.endsWith("m")) {
            String num = s.endsWith("min") ? s.substring(0, s.length() - 3) : s.substring(0, s.length() - 1);
            return Math.round(Double.parseDouble(num) * ticksPerMinute);
        }
        return Math.round(Double.parseDouble(s) * ticksPerMinute);
    }

    private static long toTicks(Object raw, double ticksPerMinute) {
        if (raw instanceof Number n) {
            return n.longValue();
        }
        return parseHorizon(raw, ticksPerMinute);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        if (o instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        return Map.of();
    }

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            return "unknown";
        }
    }

    /** Deterministic JSON for model fingerprinting (sorted object keys). */
    @SuppressWarnings("unchecked")
    static String canonicalJson(Object value) {
        StringBuilder sb = new StringBuilder();
        appendCanonical(sb, value);
        return sb.toString();
    }

    private static void appendCanonical(StringBuilder sb, Object value) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof Boolean || value instanceof Number) {
            sb.append(value);
        } else if (value instanceof String s) {
            sb.append('"').append(escapeJson(s)).append('"');
        } else if (value instanceof Map<?, ?> m) {
            sb.append('{');
            boolean first = true;
            List<String> keys = new ArrayList<>();
            for (Object k : m.keySet()) {
                keys.add(String.valueOf(k));
            }
            keys.sort(String::compareTo);
            for (String k : keys) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append('"').append(escapeJson(k)).append('"').append(':');
                appendCanonical(sb, m.get(k));
            }
            sb.append('}');
        } else if (value instanceof List<?> list) {
            sb.append('[');
            boolean first = true;
            for (Object item : list) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                appendCanonical(sb, item);
            }
            sb.append(']');
        } else {
            sb.append('"').append(escapeJson(String.valueOf(value))).append('"');
        }
    }

    private static String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
