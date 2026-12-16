package com.ispf.server.sim;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.twin.LiveStateConnector;
import com.ispf.plugin.sim.twin.LiveStateMapper;
import com.ispf.plugin.sim.twin.LiveStateSnapshot;
import com.ispf.plugin.sim.twin.RollingHorizonPlan;
import com.ispf.plugin.sim.twin.RollingHorizonRunner;
import com.ispf.plugin.sim.twin.WarmStartCollisionMode;
import com.ispf.plugin.sim.twin.mes.PlanFactCompareResult;
import com.ispf.plugin.sim.twin.mes.PlanFactCompareSpec;
import com.ispf.plugin.sim.twin.mes.PlanFactKpiComparator;
import com.ispf.plugin.sim.twin.mes.PlanFactKpiRow;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Thin server façade over E5 twin library hooks (no ERP adapters).
 */
@Service
public class SimTwinService {

    private final SimModelService modelService;
    private final PlanFactKpiComparator planFactComparator = new PlanFactKpiComparator.DefaultStub();

    public SimTwinService(SimModelService modelService) {
        this.modelService = modelService;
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
     * Sync rolling-horizon run. Plan caps ({@link RollingHorizonPlan#MAX_WINDOWS} etc.) reject oversized
     * schedules with {@link IllegalArgumentException} (REST → 400). Cancel is a no-op local flag here;
     * callers that need cooperative cancel (job executor / agent) must use
     * {@link #runRollingHorizon(Map, AtomicBoolean)}.
     */
    public Map<String, Object> runRollingHorizon(Map<String, Object> body) {
        return runRollingHorizon(body, new AtomicBoolean(false));
    }

    /**
     * Same as {@link #runRollingHorizon(Map)} with a shared cancel flag (settable by the caller).
     * Checked between windows and inside each DES replication.
     */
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

    /**
     * {@code warmStartCollision} (CARRY_WINS|LIVE_WINS) wins when set; else {@code preferLive}
     * boolean; default {@link WarmStartCollisionMode#CARRY_WINS}.
     */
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
