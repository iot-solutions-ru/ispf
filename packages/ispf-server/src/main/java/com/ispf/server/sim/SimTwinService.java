package com.ispf.server.sim;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.plugin.sim.twin.LiveStateConnector;
import com.ispf.plugin.sim.twin.LiveStateMapper;
import com.ispf.plugin.sim.twin.LiveStateSnapshot;
import com.ispf.plugin.sim.twin.RollingHorizonPlan;
import com.ispf.plugin.sim.twin.RollingHorizonRunner;
import com.ispf.plugin.sim.twin.TreeBindingExpander;
import com.ispf.plugin.sim.twin.TreeBindings;
import com.ispf.plugin.sim.twin.WarmStartCollisionMode;
import com.ispf.plugin.sim.twin.mes.PlanFactCompareResult;
import com.ispf.plugin.sim.twin.mes.PlanFactCompareSpec;
import com.ispf.plugin.sim.twin.mes.PlanFactKpiComparator;
import com.ispf.plugin.sim.twin.mes.PlanFactKpiRow;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableMemberAccessService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Server façade over E5 twin library hooks plus object-tree live pull / treeBindings / optional write-back.
 */
@Service
public class SimTwinService {

    private final SimModelService modelService;
    private final ObjectManager objectManager;
    private final ObjectAccessService objectAccess;
    private final VariableMemberAccessService variableAccess;
    private final ObjectTreeSimWriteBack writeBack;
    private final PlanFactKpiComparator planFactComparator = new PlanFactKpiComparator.DefaultStub();

    public SimTwinService(
            SimModelService modelService,
            ObjectManager objectManager,
            ObjectAccessService objectAccess,
            VariableMemberAccessService variableAccess
    ) {
        this.modelService = modelService;
        this.objectManager = objectManager;
        this.objectAccess = objectAccess;
        this.variableAccess = variableAccess;
        this.writeBack = new ObjectTreeSimWriteBack(objectManager, variableAccess);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> mapLiveState(Map<String, Object> body) {
        Map<String, Object> mapping = requireMap(body, "mapping");
        Map<String, Object> snapshotDoc = requireMap(body, "snapshot");
        LiveStateConnector connector = LiveStateConnector.fromMappingDocument(mapping);
        LiveStateSnapshot snapshot = LiveStateSnapshot.fromDocument(snapshotDoc);
        LiveStateMapper.LiveStateRunInputs inputs = connector.mapper().map(snapshot);
        LiveStateMapper.CompletenessReport completeness = connector.mapper().completeness(snapshot);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("params", inputs.params());
        out.put("initState", inputs.initState());
        out.put("initMap", connector.mapper().initMapRows(snapshot));
        out.put("completeness", completeness.toMap());
        return out;
    }

    /**
     * Pull a live object-tree snapshot via {@link ObjectTreeLiveStateAdapter}.
     * Body: {@code explicit}/{@code mappings}, {@code selectors}; optional {@code mapping} to also map inputs.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> pullObjectTree(Map<String, Object> body, Authentication authentication) {
        ObjectTreeLiveStateAdapter.Config config = ObjectTreeLiveStateAdapter.Config.fromDocument(
                body != null ? body : Map.of()
        );
        ObjectTreeLiveStateAdapter adapter = new ObjectTreeLiveStateAdapter(
                objectManager,
                objectAccess,
                variableAccess,
                () -> authentication != null ? authentication : SecurityContextHolder.getContext().getAuthentication(),
                config
        );
        LiveStateSnapshot snapshot = adapter.pull();
        List<ObjectTreeLiveStateAdapter.MatchedUnit> units = adapter.matchUnits();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("adapterId", adapter.id());
        out.put("snapshot", snapshotToDoc(snapshot));
        out.put("matchedUnits", units.stream().map(u -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("objectPath", u.objectPath());
            row.put("objectType", u.objectType());
            row.put("attrs", u.attrs());
            return row;
        }).toList());
        if (body != null && body.get("mapping") instanceof Map<?, ?>) {
            LiveStateConnector connector = LiveStateConnector.fromMappingDocument((Map<String, Object>) body.get("mapping"));
            LiveStateMapper.LiveStateRunInputs inputs = connector.mapper().map(snapshot);
            out.put("params", inputs.params());
            out.put("initState", inputs.initState());
            out.put("initMap", connector.mapper().initMapRows(snapshot));
            out.put("completeness", connector.mapper().completeness(snapshot).toMap());
        }
        return out;
    }

    /**
     * Expand a model document's {@code treeBindings} using a live object-tree pull (or supplied units),
     * optionally compile+run a short replication and write back KPIs when enabled.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> bindAndRun(Map<String, Object> body, Authentication authentication) {
        Map<String, Object> document = resolveDocument(body);
        List<TreeBindingExpander.MatchedTwinUnit> units;
        LiveStateSnapshot snapshot = null;
        if (body.get("matchedUnits") instanceof List<?> supplied) {
            units = parseMatchedUnits(supplied);
        } else {
            ObjectTreeLiveStateAdapter.Config config = adapterConfigFromBindings(document, body);
            ObjectTreeLiveStateAdapter adapter = new ObjectTreeLiveStateAdapter(
                    objectManager,
                    objectAccess,
                    variableAccess,
                    () -> authentication,
                    config
            );
            snapshot = adapter.pull();
            units = adapter.matchUnits().stream()
                    .map(u -> new TreeBindingExpander.MatchedTwinUnit(u.objectPath(), u.objectType(), u.attrs()))
                    .toList();
        }
        Map<String, Object> expanded = TreeBindingExpander.expand(document, units);
        CompiledSimModel compiled = modelService.compileDocument(expanded);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("modelId", compiled.id());
        out.put("modelSha256", compiled.modelSha256());
        out.put("matchedUnitCount", units.size());
        out.put("treeUnits", expanded.get("outputs") instanceof Map<?, ?> outputs
                ? ((Map<String, Object>) outputs).get("treeUnits")
                : Map.of());
        out.put("expandedResources", expanded.get("resources"));

        boolean run = body.get("run") instanceof Boolean b && b;
        if (run) {
            long seed = body.get("seed") instanceof Number n ? n.longValue() : 42L;
            Map<String, Double> params = body.get("params") instanceof Map<?, ?> p
                    ? castDoubleMap((Map<String, Object>) p)
                    : Map.of();
            Map<String, Object> initState = Map.of();
            if (body.get("mapping") instanceof Map<?, ?> && snapshot != null) {
                LiveStateConnector connector = LiveStateConnector.fromMappingDocument((Map<String, Object>) body.get("mapping"));
                LiveStateMapper.LiveStateRunInputs inputs = connector.mapper().map(snapshot);
                params = inputs.params();
                initState = inputs.initState();
            }
            SimResults results = compiled.run(seed, params, initState, new AtomicBoolean(false));
            out.put("seed", results.masterSeed());
            out.put("horizonTicks", results.horizonTicks());
            out.put("events", results.eventsProcessed());
            out.put("kpi", results.kpi());
            Object treeUnitsOut = results.entityStats().get("treeUnits");
            if (treeUnitsOut == null) {
                // compiler leaves treeUnits in outputs; mirror into entityStats for write-back convenience
                treeUnitsOut = out.get("treeUnits");
            }
            Map<String, Object> entityStats = new LinkedHashMap<>(results.entityStats());
            if (treeUnitsOut != null) {
                entityStats.put("treeUnits", treeUnitsOut);
            }
            out.put("entityStats", entityStats);

            boolean writeBackRequested = body.get("writeBack") instanceof Boolean wb && wb;
            TreeBindings bindings = TreeBindings.fromDocument(expanded);
            ObjectTreeSimWriteBack.Result wb = writeBack.write(
                    bindings.writeBack(),
                    results.kpi(),
                    entityStats,
                    authentication,
                    writeBackRequested
            );
            out.put("writeBack", wb.toMap());
        }
        if (snapshot != null) {
            out.put("snapshot", snapshotToDoc(snapshot));
        }
        return out;
    }

    public Map<String, Object> writeBack(Map<String, Object> body, Authentication authentication) {
        TreeBindings.WriteBackSpec spec;
        if (body.get("writeBack") instanceof Map<?, ?> wb) {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = (Map<String, Object>) wb;
            Map<String, Object> wrapper = new LinkedHashMap<>();
            wrapper.put("writeBack", raw);
            spec = TreeBindings.fromDocument(wrapper).writeBack();
        } else if (body.get("document") instanceof Map<?, ?> || body.get("modelPath") instanceof String) {
            spec = TreeBindings.fromDocument(resolveDocument(body)).writeBack();
        } else {
            throw new IllegalArgumentException("writeBack spec or document/modelPath required");
        }
        @SuppressWarnings("unchecked")
        Map<String, Double> kpis = body.get("kpi") instanceof Map<?, ?> k
                ? castDoubleMap((Map<String, Object>) k)
                : Map.of();
        @SuppressWarnings("unchecked")
        Map<String, Object> entityStats = body.get("entityStats") instanceof Map<?, ?> e
                ? (Map<String, Object>) e
                : Map.of();
        boolean force = !(body.get("writeBack") instanceof Map<?, ?>) || Boolean.TRUE.equals(
                ((Map<?, ?>) body.get("writeBack")).get("enabled")
        ) || (body.get("enabled") instanceof Boolean en && en);
        ObjectTreeSimWriteBack.Result result = writeBack.write(spec, kpis, entityStats, authentication, force);
        return result.toMap();
    }

    public Map<String, Object> runRollingHorizon(Map<String, Object> body) {
        return runRollingHorizon(body, new AtomicBoolean(false));
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> runRollingHorizon(Map<String, Object> body, AtomicBoolean cancel) {
        CompiledSimModel model = resolveModel(body);
        Map<String, Object> planDoc = requireMap(body, "plan");
        RollingHorizonPlan plan = RollingHorizonPlan.fromDocument(planDoc);
        boolean warmStart = body.get("warmStart") instanceof Boolean b ? b : true;
        WarmStartCollisionMode collisionMode = resolveCollisionMode(body);
        LiveStateMapper.LiveStateRunInputs sharedInputs = null;
        if (body.get("mapping") instanceof Map<?, ?> && body.get("snapshot") instanceof Map<?, ?>) {
            LiveStateConnector connector = LiveStateConnector.fromMappingDocument((Map<String, Object>) body.get("mapping"));
            sharedInputs = connector.connect((Map<String, Object>) body.get("snapshot"));
        }
        LiveStateMapper.LiveStateRunInputs fixed = sharedInputs;
        RollingHorizonRunner runner = new RollingHorizonRunner(model, warmStart, collisionMode);
        AtomicBoolean effectiveCancel = cancel != null ? cancel : new AtomicBoolean(false);
        List<RollingHorizonRunner.WindowRunResult> runs = runner.run(
                plan,
                fixed == null ? null : idx -> fixed,
                effectiveCancel
        );
        List<Map<String, Object>> windows = new ArrayList<>();
        for (RollingHorizonRunner.WindowRunResult run : runs) {
            windows.add(run.summaryStub());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("modelId", model.id());
        out.put("modelSha256", model.modelSha256());
        out.put("warmStart", warmStart);
        out.put("preferLive", collisionMode == WarmStartCollisionMode.LIVE_WINS);
        out.put("warmStartCollision", collisionMode.name());
        out.put("windowCount", windows.size());
        out.put("windows", windows);
        out.put("cancelled", effectiveCancel.get());
        return out;
    }

    public static WarmStartCollisionMode resolveCollisionMode(Map<String, Object> body) {
        if (body == null) {
            return WarmStartCollisionMode.CARRY_WINS;
        }
        if (body.containsKey("warmStartCollision") && body.get("warmStartCollision") != null) {
            return WarmStartCollisionMode.parse(body.get("warmStartCollision"));
        }
        if (body.get("preferLive") instanceof Boolean preferLive) {
            return WarmStartCollisionMode.fromPreferLive(preferLive);
        }
        if (body.get("preferLive") != null) {
            return WarmStartCollisionMode.parse(body.get("preferLive"));
        }
        return WarmStartCollisionMode.CARRY_WINS;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> comparePlanFact(Map<String, Object> body) {
        List<PlanFactKpiRow> forecast = parseKpiRows(body.get("forecast"), "forecast");
        List<PlanFactKpiRow> fact = parseKpiRows(body.get("fact"), "fact");
        PlanFactCompareSpec spec = PlanFactCompareSpec.defaults();
        if (body.get("spec") instanceof Map<?, ?> rawSpec) {
            Map<String, Object> s = (Map<String, Object>) rawSpec;
            double rel = s.get("relativeTolerance") instanceof Number n
                    ? n.doubleValue()
                    : PlanFactCompareSpec.defaults().relativeTolerance();
            double abs = s.get("absoluteTolerance") instanceof Number n
                    ? n.doubleValue()
                    : PlanFactCompareSpec.defaults().absoluteTolerance();
            spec = new PlanFactCompareSpec(rel, abs);
        }
        PlanFactCompareResult result = planFactComparator.compare(forecast, fact, spec);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", result.status());
        out.put("message", result.message());
        List<Map<String, Object>> deltas = new ArrayList<>();
        for (PlanFactCompareResult.PlanFactKpiDelta d : result.deltas()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("kpiId", d.kpiId());
            row.put("planned", d.planned());
            row.put("actual", d.actual());
            row.put("delta", d.delta());
            row.put("withinTolerance", d.withinTolerance());
            deltas.add(row);
        }
        out.put("deltas", deltas);
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> resolveDocument(Map<String, Object> body) {
        if (body.get("document") instanceof Map<?, ?> doc) {
            return (Map<String, Object>) doc;
        }
        Object path = body.get("modelPath");
        if (path instanceof String modelPath && !modelPath.isBlank()) {
            return modelService.getModelDocument(modelPath);
        }
        throw new IllegalArgumentException("modelPath or document is required");
    }

    @SuppressWarnings("unchecked")
    private CompiledSimModel resolveModel(Map<String, Object> body) {
        if (body.get("document") instanceof Map<?, ?> doc) {
            return modelService.compileDocument((Map<String, Object>) doc);
        }
        Object path = body.get("modelPath");
        if (path instanceof String modelPath && !modelPath.isBlank()) {
            return modelService.compilePath(modelPath);
        }
        throw new IllegalArgumentException("modelPath or document is required");
    }

    private ObjectTreeLiveStateAdapter.Config adapterConfigFromBindings(
            Map<String, Object> document,
            Map<String, Object> body
    ) {
        if (body.get("selectors") instanceof List<?> || body.get("explicit") instanceof List<?>
                || body.get("mappings") instanceof List<?>) {
            return ObjectTreeLiveStateAdapter.Config.fromDocument(body);
        }
        TreeBindings bindings = TreeBindings.fromDocument(document);
        List<ObjectTreeLiveStateAdapter.Selector> selectors = new ArrayList<>();
        for (TreeBindings.ResourceBinding resource : bindings.resources()) {
            selectors.add(new ObjectTreeLiveStateAdapter.Selector(
                    resource.selector().parentPath(),
                    resource.selector().objectType(),
                    resource.variableNames(),
                    resource.selector().includeDescendants()
            ));
        }
        for (TreeBindings.AgentBinding agent : bindings.agents()) {
            List<String> varNames = new ArrayList<>(agent.attrsFromVariables().values());
            if (varNames.isEmpty()) {
                varNames = List.of("source");
            }
            selectors.add(new ObjectTreeLiveStateAdapter.Selector(
                    agent.selector().parentPath(),
                    agent.selector().objectType(),
                    varNames,
                    agent.selector().includeDescendants()
            ));
        }
        if (selectors.isEmpty()) {
            throw new IllegalArgumentException("treeBindings or selectors required for object-tree bind");
        }
        return new ObjectTreeLiveStateAdapter.Config(List.of(), selectors);
    }

    @SuppressWarnings("unchecked")
    private static List<TreeBindingExpander.MatchedTwinUnit> parseMatchedUnits(List<?> supplied) {
        List<TreeBindingExpander.MatchedTwinUnit> units = new ArrayList<>();
        for (Object item : supplied) {
            if (!(item instanceof Map<?, ?> m)) {
                continue;
            }
            Map<String, Object> row = (Map<String, Object>) m;
            Object path = row.get("objectPath");
            if (path == null || String.valueOf(path).isBlank()) {
                continue;
            }
            String type = row.get("objectType") != null ? String.valueOf(row.get("objectType")) : "";
            Map<String, Object> attrs = row.get("attrs") instanceof Map<?, ?> a
                    ? (Map<String, Object>) a
                    : Map.of();
            units.add(new TreeBindingExpander.MatchedTwinUnit(String.valueOf(path), type, attrs));
        }
        return units;
    }

    private static Map<String, Object> snapshotToDoc(LiveStateSnapshot snapshot) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", snapshot.format());
        doc.put("capturedAt", snapshot.capturedAt());
        List<Map<String, Object>> variables = new ArrayList<>();
        for (LiveStateSnapshot.ObjectTreeVariable v : snapshot.objectTreeVariables()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("objectPath", v.objectPath());
            row.put("variableName", v.variableName());
            row.put("value", v.value());
            variables.add(row);
        }
        doc.put("variables", variables);
        return doc;
    }

    private static Map<String, Double> castDoubleMap(Map<String, Object> raw) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : raw.entrySet()) {
            if (e.getValue() instanceof Number n) {
                out.put(e.getKey(), n.doubleValue());
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<PlanFactKpiRow> parseKpiRows(Object raw, String field) {
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(field + " must be a list of {kpiId, value}");
        }
        List<PlanFactKpiRow> rows = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) {
                throw new IllegalArgumentException(field + " rows must be objects");
            }
            Map<String, Object> row = (Map<String, Object>) m;
            Object idRaw = row.containsKey("kpiId") ? row.get("kpiId") : row.get("id");
            if (idRaw == null || String.valueOf(idRaw).isBlank()) {
                throw new IllegalArgumentException(field + " row kpiId required");
            }
            Object valueRaw = row.get("value");
            if (!(valueRaw instanceof Number n)) {
                throw new IllegalArgumentException(field + " row value must be numeric");
            }
            String uom = row.get("uom") != null ? String.valueOf(row.get("uom")) : "";
            rows.add(new PlanFactKpiRow(String.valueOf(idRaw), uom, n.doubleValue()));
        }
        return rows;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> requireMap(Map<String, Object> body, String field) {
        Object raw = body != null ? body.get(field) : null;
        if (!(raw instanceof Map<?, ?>)) {
            throw new IllegalArgumentException(field + " object is required");
        }
        return (Map<String, Object>) raw;
    }
}
