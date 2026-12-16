package com.ispf.plugin.sim.spi.demo;

import com.ispf.plugin.sim.spi.SimBlockCompileContext;
import com.ispf.plugin.sim.spi.SimBlockExpansion;
import com.ispf.plugin.sim.spi.SimBlockProvider;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Demo {@link SimBlockProvider} that expands industry-library macros into built-in DES
 * blocks. Macro names mirror the teaching stencils under {@code examples/sim-libraries/}
 * so composed models (for example {@code nmtp-on-libraries}) can reference shared
 * fragments without pasting full templates.
 * <p>
 * Supported types: {@code LibRailShunt}, {@code LibRoadGate}, {@code LibPtoCrane},
 * {@code LibWarehouseStack}, {@code LibBerthShip}, {@code LibPedestrianChoke},
 * {@code LibNmtpExportSpine} (rail→pto→stack composition).
 * Each expansion prefixes resources / networks / calendars / distributions with the
 * macro block {@code id} to allow composition. When the macro has {@code next}, the
 * last expanded block chains there and no terminal {@code Sink} is emitted; otherwise
 * a {@code Sink} is appended. Set {@code seedSource} to {@code false} to omit the leading
 * {@code Source} (continue an upstream chain; the first expanded block id equals the
 * macro {@code id} so {@code next} from the previous fragment can target it).
 * Set {@code compact: true} to drop teaching-only branches (road express lane,
 * warehouse dispatch slack Delay) so composed models can hit a −40% element budget
 * versus full NMTP (42) without inventing fake counts.
 * </p>
 */
public final class DemoLibraryMacroProvider implements SimBlockProvider {

    public static final String PROVIDER_ID = "demo-library-macros";

    private static final Set<String> TYPES = Set.of(
            "LibRailShunt",
            "LibRoadGate",
            "LibPtoCrane",
            "LibWarehouseStack",
            "LibBerthShip",
            "LibPedestrianChoke",
            "LibNmtpExportSpine"
    );

    @Override
    public String id() {
        return PROVIDER_ID;
    }

    @Override
    public Set<String> supportedBlockTypes() {
        return TYPES;
    }

    @Override
    public SimBlockExpansion expand(Map<String, Object> block, SimBlockCompileContext context) {
        String type = String.valueOf(block.get("block"));
        String prefix = String.valueOf(block.getOrDefault("id", type));
        String exitNext = block.get("next") != null ? String.valueOf(block.get("next")) : null;
        String zone = block.get("zone") != null ? String.valueOf(block.get("zone")) : defaultZone(type);
        boolean seedSource = !Boolean.FALSE.equals(block.get("seedSource"));
        boolean compact = Boolean.TRUE.equals(block.get("compact"));
        return switch (type) {
            case "LibRailShunt" -> expandRail(prefix, exitNext, zone, seedSource, block, context);
            case "LibRoadGate" -> expandRoad(prefix, exitNext, zone, seedSource, compact, block, context);
            case "LibPtoCrane" -> expandPto(prefix, exitNext, zone, seedSource, block, context);
            case "LibWarehouseStack" -> expandWarehouse(prefix, exitNext, zone, seedSource, compact, block, context);
            case "LibBerthShip" -> expandBerth(prefix, exitNext, zone, seedSource, block, context);
            case "LibPedestrianChoke" -> expandPedestrian(prefix, exitNext, zone, seedSource, block, context);
            case "LibNmtpExportSpine" -> expandNmtpSpine(prefix, exitNext, seedSource, compact, block, context);
            default -> throw new IllegalArgumentException("Unsupported macro: " + type);
        };
    }

    private static String defaultZone(String type) {
        return switch (type) {
            case "LibRailShunt" -> "rail";
            case "LibRoadGate" -> "road";
            case "LibPtoCrane" -> "pto";
            case "LibWarehouseStack" -> "stack";
            case "LibBerthShip" -> "marine";
            case "LibPedestrianChoke" -> "walk";
            case "LibNmtpExportSpine" -> "rail";
            default -> "zone";
        };
    }

    /**
     * Metals-export spine: rail shunt → PTO crane → warehouse stack as one authored macro.
     * Child fragments use fixed zone labels {@code rail}/{@code pto}/{@code stack} (the authored
     * {@code zone} on the spine macro is not remapped across the three stages).
     * Honors {@code seedSource}: when false, the first expanded block id equals the macro
     * {@code id} so an upstream {@code next} can chain into the spine.
     * Child ids: {@code {id}__pto}, {@code {id}__stack}; rail uses {@code {id}__rail} when seeding.
     */
    private SimBlockExpansion expandNmtpSpine(
            String p,
            String exitNext,
            boolean seedSource,
            boolean compact,
            Map<String, Object> block,
            SimBlockCompileContext ctx
    ) {
        // When seedSource is false, rail prefix == macro id so entryId() exposes id for chaining.
        String railId = seedSource ? p + "__rail" : p;
        String ptoId = p + "__pto";
        String stackId = p + "__stack";
        Map<String, Object> rail = new LinkedHashMap<>();
        rail.put("id", railId);
        rail.put("agent", str(block, "agent", "Wagon"));
        rail.put("next", ptoId);
        Map<String, Object> pto = new LinkedHashMap<>();
        pto.put("id", ptoId);
        Map<String, Object> stack = new LinkedHashMap<>();
        stack.put("id", stackId);
        stack.put("compact", compact);
        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.addAll(expandRail(railId, ptoId, "rail", seedSource, rail, ctx).blocks());
        blocks.addAll(expandPto(ptoId, stackId, "pto", false, pto, ctx).blocks());
        blocks.addAll(expandWarehouse(stackId, exitNext, "stack", false, compact, stack, ctx).blocks());
        return SimBlockExpansion.of(blocks);
    }

    private SimBlockExpansion expandRail(
            String p, String exitNext, String zone, boolean seedSource, Map<String, Object> block, SimBlockCompileContext ctx
    ) {
        String agent = str(block, "agent", "Wagon");
        String shunters = p + "_shunters";
        String cal = p + "_shuntWindow";
        String net = p + "_yard";
        String ia = p + "_wagonIa";
        String couple = p + "_couple";
        ctx.ensureParameter(param("shunterCount", 2));
        ctx.ensureResource(resource(shunters, "param.shunterCount"));
        ctx.ensureCalendar(cal, Map.of(
                "periodMinutes", 1440,
                "windows", List.of(Map.of("start", "60m", "end", "480m"))
        ));
        ctx.ensureNetwork(net, Map.of(
                "nodes", List.of(
                        Map.of("id", "railIn", "x", 0, "y", 0),
                        Map.of("id", "unload", "x", 250, "y", 0)
                ),
                "segments", List.of(Map.of(
                        "id", "approach", "from", "railIn", "to", "unload",
                        "lengthM", 400, "speedMps", 2.5, "capacity", 2
                ))
        ));
        ctx.ensureDistribution(dist(ia, "exponential", Map.of("mean", 35)));
        ctx.ensureDistribution(dist(couple, "uniform", Map.of("min", 4, "max", 9)));

        String holdId = entryId(p, seedSource, "__hold");
        List<Map<String, Object>> blocks = new ArrayList<>();
        if (seedSource) {
            blocks.add(source(p + "__src", agent, ia, zone, holdId));
        }
        blocks.add(blockMap(
                "id", holdId, "block", "Hold", "calendar", cal, "zone", zone, "next", p + "__move",
                "comment", "LibRailShunt: shunt window (examples/sim-libraries/rail)"
        ));
        blocks.add(blockMap(
                "id", p + "__move", "block", "MoveTo", "network", net,
                "from", "railIn", "to", "unload", "zone", zone, "next", p + "__svc"
        ));
        blocks.add(service(p + "__svc", List.of(shunters), couple, zone, terminalNext(p, exitNext)));
        appendSinkIfNeeded(blocks, p, exitNext, zone);
        return SimBlockExpansion.of(blocks);
    }

    private SimBlockExpansion expandRoad(
            String p,
            String exitNext,
            String zone,
            boolean seedSource,
            boolean compact,
            Map<String, Object> block,
            SimBlockCompileContext ctx
    ) {
        String agent = str(block, "agent", "Truck");
        String gates = p + "_gates";
        String net = p + "_siteRoad";
        String ia = p + "_truckIa";
        String gateCheck = p + "_gateCheck";
        String weigh = p + "_weigh";
        ctx.ensureParameter(param("gateLanes", 2));
        ctx.ensureResource(resource(gates, "param.gateLanes"));
        List<Map<String, Object>> segments = new ArrayList<>();
        segments.add(Map.of("id", "g2w", "from", "gate", "to", "weigh", "lengthM", 150, "speedMps", 8, "capacity", 3));
        segments.add(Map.of("id", "w2p", "from", "weigh", "to", "plant", "lengthM", 200, "speedMps", 10, "capacity", 3));
        if (!compact) {
            segments.add(Map.of(
                    "id", "g2pExpress", "from", "gate", "to", "plant",
                    "lengthM", 320, "speedMps", 12, "capacity", 2
            ));
        }
        ctx.ensureNetwork(net, Map.of(
                "nodes", List.of(
                        Map.of("id", "gate", "x", 0, "y", 0),
                        Map.of("id", "weigh", "x", 120, "y", 0),
                        Map.of("id", "plant", "x", 280, "y", 0)
                ),
                "segments", segments
        ));
        ctx.ensureDistribution(dist(ia, "exponential", Map.of("mean", 12)));
        ctx.ensureDistribution(dist(gateCheck, "triangular", Map.of("min", 2, "mode", 4, "max", 8)));
        ctx.ensureDistribution(dist(weigh, "uniform", Map.of("min", 3, "max", 7)));

        String gateId = entryId(p, seedSource, "__gate");
        String exit = terminalNext(p, exitNext);
        List<Map<String, Object>> blocks = new ArrayList<>();
        if (seedSource) {
            blocks.add(source(p + "__src", agent, ia, zone, gateId));
        }
        if (compact) {
            // Compact: gate → weigh → plant only (no SelectOutput / express branch).
            blocks.add(service(gateId, List.of(gates), gateCheck, zone, p + "__toWeigh"));
            blocks.add(blockMap(
                    "id", p + "__toWeigh", "block", "MoveTo", "network", net,
                    "from", "gate", "to", "weigh", "zone", zone, "next", p + "__weigh",
                    "comment", "LibRoadGate compact: weigh path only"
            ));
            blocks.add(service(p + "__weigh", List.of(), weigh, zone, p + "__toPlant"));
            blocks.add(blockMap(
                    "id", p + "__toPlant", "block", "MoveTo", "network", net,
                    "from", "weigh", "to", "plant", "zone", zone, "next", exit
            ));
        } else {
            blocks.add(service(gateId, List.of(gates), gateCheck, zone, p + "__route"));
            blocks.add(blockMap(
                    "id", p + "__route", "block", "SelectOutput",
                    "nextCandidates", List.of(p + "__toWeigh", p + "__express"),
                    "probabilities", List.of(0.85, 0.15),
                    "zone", zone,
                    "comment", "LibRoadGate: weigh vs express (examples/sim-libraries/road)"
            ));
            blocks.add(blockMap(
                    "id", p + "__toWeigh", "block", "MoveTo", "network", net,
                    "from", "gate", "to", "weigh", "zone", zone, "next", p + "__weigh"
            ));
            blocks.add(service(p + "__weigh", List.of(), weigh, zone, p + "__toPlant"));
            blocks.add(blockMap(
                    "id", p + "__express", "block", "MoveTo", "network", net,
                    "from", "gate", "to", "plant", "zone", zone, "next", exit
            ));
            blocks.add(blockMap(
                    "id", p + "__toPlant", "block", "MoveTo", "network", net,
                    "from", "weigh", "to", "plant", "zone", zone, "next", exit
            ));
        }
        appendSinkIfNeeded(blocks, p, exitNext, zone);
        return SimBlockExpansion.of(blocks);
    }

    private SimBlockExpansion expandPto(
            String p, String exitNext, String zone, boolean seedSource, Map<String, Object> block, SimBlockCompileContext ctx
    ) {
        String agent = str(block, "agent", "Batch");
        String cranes = p + "_cranes";
        String net = p + "_yard";
        String storeId = p + "_openStack";
        String ia = p + "_batchIa";
        String lift = p + "_lift";
        ctx.ensureParameter(param("craneCount", 3));
        ctx.ensureResource(resource(cranes, "param.craneCount"));
        ctx.ensureNetwork(net, Map.of(
                "nodes", List.of(
                        Map.of("id", "unload", "x", 0, "y", 0),
                        Map.of("id", "stack", "x", 200, "y", 40)
                ),
                "segments", List.of(Map.of(
                        "id", "haul", "from", "unload", "to", "stack",
                        "lengthM", 250, "speedMps", 4, "capacity", 2
                ))
        ));
        ctx.ensureDistribution(dist(ia, "exponential", Map.of("mean", 18)));
        ctx.ensureDistribution(dist(lift, "triangular", Map.of("min", 6, "mode", 10, "max", 16)));

        String liftId = entryId(p, seedSource, "__lift");
        List<Map<String, Object>> blocks = new ArrayList<>();
        if (seedSource) {
            blocks.add(source(p + "__src", agent, ia, "unload", liftId));
        }
        blocks.add(service(liftId, List.of(cranes), lift, zone, p + "__haul"));
        Map<String, Object> haul = new LinkedHashMap<>();
        haul.put("id", p + "__haul");
        haul.put("block", "Transporter");
        haul.put("network", net);
        haul.put("from", "unload");
        haul.put("to", "stack");
        haul.put("trailerCapacity", 2);
        haul.put("zone", zone);
        haul.put("next", p + "__store");
        blocks.add(haul);
        Map<String, Object> store = new LinkedHashMap<>();
        store.put("id", p + "__store");
        store.put("block", "Store");
        store.put("storeId", storeId);
        store.put("capacityTons", 20000);
        store.put("zone", "stack");
        store.put("next", terminalNext(p, exitNext));
        store.put("comment", "LibPtoCrane: stack put (examples/sim-libraries/pto-crane)");
        blocks.add(store);
        appendSinkIfNeeded(blocks, p, exitNext, "stack");
        return SimBlockExpansion.of(blocks);
    }

    private SimBlockExpansion expandWarehouse(
            String p,
            String exitNext,
            String zone,
            boolean seedSource,
            boolean compact,
            Map<String, Object> block,
            SimBlockCompileContext ctx
    ) {
        String agent = str(block, "agent", "Lot");
        String loaders = p + "_loaders";
        String storeId = p + "_warehouse";
        String ia = p + "_inboundIa";
        String stackSvc = p + "_stackSvc";
        String dispatchSvc = p + "_dispatchSvc";
        ctx.ensureParameter(param("loaderCount", 4));
        ctx.ensureParameter(param("maxTons", 15000));
        ctx.ensureResource(resource(loaders, "param.loaderCount"));
        ctx.ensureDistribution(dist(ia, "exponential", Map.of("mean", 25)));
        ctx.ensureDistribution(dist(stackSvc, "uniform", Map.of("min", 5, "max", 12)));
        ctx.ensureDistribution(dist(dispatchSvc, "uniform", Map.of("min", 8, "max", 15)));

        String storeBlockId = entryId(p, seedSource, "__store");
        List<Map<String, Object>> blocks = new ArrayList<>();
        if (seedSource) {
            blocks.add(source(p + "__src", agent, ia, "inbound", storeBlockId));
        }
        Map<String, Object> store = new LinkedHashMap<>();
        store.put("id", storeBlockId);
        store.put("block", "Store");
        store.put("storeId", storeId);
        store.put("capacityTons", "param.maxTons");
        store.put("zone", zone);
        store.put("next", p + "__stack");
        blocks.add(store);
        if (compact) {
            // Compact: skip teaching Delay slack between stack and dispatch.
            blocks.add(service(p + "__stack", List.of(loaders), stackSvc, zone, p + "__dispatch"));
            blocks.add(service(
                    p + "__dispatch", List.of(loaders), dispatchSvc, "dispatch", terminalNext(p, exitNext)
            ));
        } else {
            blocks.add(service(p + "__stack", List.of(loaders), stackSvc, zone, p + "__slack"));
            Map<String, Object> slack = new LinkedHashMap<>();
            slack.put("id", p + "__slack");
            slack.put("block", "Delay");
            slack.put("delay", 2);
            slack.put("zone", "dispatch");
            slack.put("next", p + "__dispatch");
            slack.put("comment", "LibWarehouseStack: dispatch slack (examples/sim-libraries/warehouse-stack)");
            blocks.add(slack);
            blocks.add(service(
                    p + "__dispatch", List.of(loaders), dispatchSvc, "dispatch", terminalNext(p, exitNext)
            ));
        }
        appendSinkIfNeeded(blocks, p, exitNext, "dispatch");
        return SimBlockExpansion.of(blocks);
    }

    private SimBlockExpansion expandBerth(
            String p, String exitNext, String zone, boolean seedSource, Map<String, Object> block, SimBlockCompileContext ctx
    ) {
        String agent = str(block, "agent", "Ship");
        String berths = p + "_berths";
        String cal = p + "_laycan";
        String net = p + "_channel";
        String ia = p + "_vesselIa";
        String load = p + "_load";
        ctx.ensureParameter(param("berthCount", 2));
        ctx.ensureResource(resource(berths, "param.berthCount"));
        ctx.ensureCalendar(cal, Map.of(
                "periodMinutes", 10080,
                "windows", List.of(
                        Map.of("start", "0m", "end", "2880m"),
                        Map.of("start", "5760m", "end", "8640m")
                )
        ));
        ctx.ensureNetwork(net, Map.of(
                "nodes", List.of(
                        Map.of("id", "anchorage", "x", 0, "y", 0),
                        Map.of("id", "berth", "x", 400, "y", 0),
                        Map.of("id", "openSea", "x", 700, "y", 0)
                ),
                "segments", List.of(
                        Map.of("id", "pilot", "from", "anchorage", "to", "berth", "lengthM", 2000, "speedMps", 5, "capacity", 1),
                        Map.of("id", "sail", "from", "berth", "to", "openSea", "lengthM", 3000, "speedMps", 6, "capacity", 1)
                )
        ));
        // Teaching cadence: frequent arrivals, short berth service so CI horizons reach Sink.
        ctx.ensureDistribution(dist(ia, "exponential", Map.of("mean", 45)));
        ctx.ensureDistribution(dist(load, "triangular", Map.of("min", 30, "mode", 45, "max", 90)));

        String laycanId = entryId(p, seedSource, "__laycan");
        List<Map<String, Object>> blocks = new ArrayList<>();
        if (seedSource) {
            blocks.add(source(p + "__src", agent, ia, zone, laycanId));
        }
        blocks.add(blockMap(
                "id", laycanId, "block", "Hold", "calendar", cal, "zone", zone, "next", p + "__pilot",
                "comment", "LibBerthShip: laycan (examples/sim-libraries/berth-ship)"
        ));
        blocks.add(blockMap(
                "id", p + "__pilot", "block", "MoveTo", "network", net,
                "from", "anchorage", "to", "berth", "zone", zone, "next", p + "__load"
        ));
        blocks.add(service(p + "__load", List.of(berths), load, zone, p + "__sail"));
        Map<String, Object> sail = new LinkedHashMap<>();
        sail.put("id", p + "__sail");
        sail.put("block", "Transporter");
        sail.put("network", net);
        sail.put("from", "berth");
        sail.put("to", "openSea");
        sail.put("zone", zone);
        sail.put("next", terminalNext(p, exitNext));
        blocks.add(sail);
        appendSinkIfNeeded(blocks, p, exitNext, zone);
        return SimBlockExpansion.of(blocks);
    }

    private SimBlockExpansion expandPedestrian(
            String p, String exitNext, String zone, boolean seedSource, Map<String, Object> block, SimBlockCompileContext ctx
    ) {
        String agent = str(block, "agent", "Walker");
        String net = p + "_walkway";
        String ia = p + "_walkIa";
        String scan = p + "_scan";
        ctx.ensureNetwork(net, Map.of(
                "nodes", List.of(
                        Map.of("id", "entry", "x", 0, "y", 0),
                        Map.of("id", "merge", "x", 80, "y", 0),
                        Map.of("id", "exit", "x", 160, "y", 0)
                ),
                "segments", List.of(
                        Map.of("id", "approach", "from", "entry", "to", "merge", "lengthM", 60, "speedMps", 1.4, "capacity", 8),
                        Map.of("id", "egress", "from", "merge", "to", "exit", "lengthM", 60, "speedMps", 1.4, "capacity", 8)
                )
        ));
        ctx.ensureDistribution(dist(ia, "exponential", Map.of("mean", 0.5)));
        ctx.ensureDistribution(dist(scan, "uniform", Map.of("min", 0.1, "max", 0.3)));

        String walkInId = entryId(p, seedSource, "__walkIn");
        String exit = terminalNext(p, exitNext);
        List<Map<String, Object>> blocks = new ArrayList<>();
        if (seedSource) {
            blocks.add(source(p + "__srcA", agent, ia, zone, walkInId));
            blocks.add(source(p + "__srcB", agent, ia, zone, walkInId));
        }
        blocks.add(blockMap(
                "id", walkInId, "block", "MoveTo", "network", net,
                "from", "entry", "to", "merge", "zone", zone, "next", p + "__match"
        ));
        Map<String, Object> match = new LinkedHashMap<>();
        match.put("id", p + "__match");
        match.put("block", "Match");
        match.put("batchSize", 2);
        match.put("zone", zone);
        match.put("next", p + "__scan");
        match.put("comment", "LibPedestrianChoke: count-2 Match (examples/sim-libraries/pedestrian)");
        blocks.add(match);
        blocks.add(service(p + "__scan", List.of(), scan, zone, p + "__walkOut"));
        blocks.add(blockMap(
                "id", p + "__walkOut", "block", "MoveTo", "network", net,
                "from", "merge", "to", "exit", "zone", zone, "next", exit
        ));
        appendSinkIfNeeded(blocks, p, exitNext, zone);
        return SimBlockExpansion.of(blocks);
    }

    /**
     * When {@code seedSource} is false, the first real block reuses the macro {@code id}
     * so upstream {@code next} can target the fragment.
     */
    private static String entryId(String prefix, boolean seedSource, String suffix) {
        return seedSource ? prefix + suffix : prefix;
    }

    private static Map<String, Object> blockMap(Object... keyValues) {
        if (keyValues.length % 2 != 0) {
            throw new IllegalArgumentException("odd keyValues");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return m;
    }

    private static void appendSinkIfNeeded(List<Map<String, Object>> blocks, String prefix, String exitNext, String zone) {
        if (exitNext == null || exitNext.isBlank()) {
            blocks.add(Map.of("id", prefix + "__sink", "block", "Sink", "zone", zone));
        }
    }

    private static String terminalNext(String prefix, String exitNext) {
        if (exitNext == null || exitNext.isBlank()) {
            return prefix + "__sink";
        }
        return exitNext;
    }

    private static Map<String, Object> source(String id, String agent, String distId, String zone, String next) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("block", "Source");
        m.put("agent", agent);
        m.put("interarrival", "dist." + distId);
        m.put("zone", zone);
        m.put("next", next);
        return m;
    }

    private static Map<String, Object> service(
            String id, List<String> seize, String distId, String zone, String next
    ) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("block", "Service");
        if (seize != null && !seize.isEmpty()) {
            m.put("seize", seize);
        }
        m.put("delay", "dist." + distId);
        m.put("zone", zone);
        m.put("next", next);
        return m;
    }

    private static Map<String, Object> param(String name, Object defaultValue) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("default", defaultValue);
        return m;
    }

    private static Map<String, Object> resource(String id, String capacity) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("kind", "pool");
        m.put("capacity", capacity);
        return m;
    }

    private static Map<String, Object> dist(String id, String type, Map<String, Object> fields) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("type", type);
        m.putAll(fields);
        return m;
    }

    private static String str(Map<String, Object> block, String key, String fallback) {
        Object v = block.get(key);
        if (v == null || String.valueOf(v).isBlank()) {
            return fallback;
        }
        return String.valueOf(v);
    }
}
