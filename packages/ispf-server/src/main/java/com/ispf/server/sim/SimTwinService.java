package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.twin.LiveStateMapper;
import com.ispf.plugin.sim.twin.LiveStateSnapshot;
import com.ispf.plugin.sim.twin.RollingHorizonPlan;
import com.ispf.plugin.sim.twin.RollingHorizonRunner;
import com.ispf.plugin.sim.twin.SimPopulationExpander;
import com.ispf.plugin.sim.twin.WarmStartCollisionMode;
import com.ispf.plugin.sim.twin.mes.PlanFactCompareResult;
import com.ispf.plugin.sim.twin.mes.PlanFactCompareSpec;
import com.ispf.plugin.sim.twin.mes.PlanFactKpiComparator;
import com.ispf.plugin.sim.twin.mes.PlanFactKpiRow;
import com.ispf.server.spi.SimObjectAccess;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Twin façades that resolve live inputs from the object tree ({@link SimTwinBindingService}).
 * Caller JSON snapshots are accepted only as a thin import into tree variables, never as a
 * parallel engine channel.
 */
@Service
public class SimTwinService {

    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final DataSchema DOUBLE_VALUE = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();

    private final SimModelService modelService;
    private final SimTwinBindingService bindingService;
    private final SimObjectAccess simObjectAccess;
    private final PlanFactKpiComparator planFactComparator = new PlanFactKpiComparator.DefaultStub();

    public SimTwinService(
            SimModelService modelService,
            SimTwinBindingService bindingService,
            SimObjectAccess simObjectAccess
    ) {
        this.modelService = modelService;
        this.bindingService = bindingService;
        this.simObjectAccess = simObjectAccess;
    }

    /**
     * Resolve live params/init from the tree via model {@code bindings}.
     * Optional {@code snapshot} (object-tree format only) is a thin import: values are written
     * into tree variables through {@link SimObjectAccess}, then resolution runs from the tree.
     * Table-format snapshots and mapping-only (no modelPath) are rejected.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> mapLiveState(Map<String, Object> body) {
        String modelPath = requireModelPath(body);
        if (body.get("mapping") instanceof Map<?, ?> && body.get("snapshot") == null) {
            throw new IllegalArgumentException(
                    "mapping without snapshot is not a live-state channel; use model bindings "
                            + "or provide snapshot as a thin tree import (object-tree format)");
        }
        if (body.get("snapshot") instanceof Map<?, ?>) {
            importSnapshotIntoTree((Map<String, Object>) body.get("snapshot"));
        }
        Map<String, Object> document = body.get("document") instanceof Map<?, ?> doc
                ? (Map<String, Object>) doc
                : modelService.getModelDocument(modelPath);
        Map<String, Object> preview = bindingService.preview(document, modelPath);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("params", preview.get("params"));
        out.put("initState", preview.get("initState"));
        out.put("initMap", toInitMapRows(preview));
        out.put("completeness", Map.of(
                "source", TreeLiveStateAdapter.ID,
                "warnings", preview.getOrDefault("warnings", List.of()),
                "matchedUnitCount", preview.getOrDefault("matchedUnitCount", 0)
        ));
        out.put("snapshot", preview.get("snapshot"));
        out.put("adapterId", TreeLiveStateAdapter.ID);
        return out;
    }

    /**
     * Sync rolling-horizon run. Live inputs come from tree bindings on {@code modelPath}
     * (not from a caller JSON snapshot).
     */
    public Map<String, Object> runRollingHorizon(Map<String, Object> body) {
        return runRollingHorizon(body, new AtomicBoolean(false));
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> runRollingHorizon(Map<String, Object> body, AtomicBoolean cancel) {
        if (body.get("snapshot") instanceof Map<?, ?> || body.get("mapping") instanceof Map<?, ?>) {
            throw new IllegalArgumentException(
                    "rolling-horizon live state must come from the object tree (model bindings); "
                            + "mapping/snapshot is not a parallel channel — import via /twin/map first "
                            + "or set bindings on the SIM_MODEL");
        }
        String modelPath = requireModelPath(body);
        Map<String, Object> document = body.get("document") instanceof Map<?, ?> doc
                ? (Map<String, Object>) doc
                : modelService.getModelDocument(modelPath);
        SimTwinBindingService.ResolvedBindings resolved = bindingService.resolveBindings(document, modelPath);
        List<SimPopulationExpander.MatchedUnit> units = bindingService.resolvePopulationUnits(document, modelPath);
        Map<String, Object> expanded = SimPopulationExpander.expand(document, units);
        CompiledSimModel model = modelService.compileDocument(expanded);
        Map<String, Object> planDoc = requireMap(body, "plan");
        RollingHorizonPlan plan = RollingHorizonPlan.fromDocument(planDoc);
        boolean warmStart = body.get("warmStart") instanceof Boolean b ? b : true;
        WarmStartCollisionMode collisionMode = resolveCollisionMode(body);
        LiveStateMapper.LiveStateRunInputs fixed = new LiveStateMapper.LiveStateRunInputs(
                resolved.params(),
                resolved.initState()
        );
        RollingHorizonRunner runner = new RollingHorizonRunner(model, warmStart, collisionMode);
        AtomicBoolean effectiveCancel = cancel != null ? cancel : new AtomicBoolean(false);
        List<RollingHorizonRunner.WindowRunResult> runs = runner.run(
                plan,
                idx -> fixed,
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
        out.put("adapterId", TreeLiveStateAdapter.ID);
        out.put("bindingWarnings", resolved.warnings());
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

    /**
     * Thin import: object-tree snapshot variables → tree via {@link SimObjectAccess}.
     * Table snapshots are rejected (would be a parallel live-state channel).
     */
    void importSnapshotIntoTree(Map<String, Object> snapshotDoc) {
        LiveStateSnapshot snapshot = LiveStateSnapshot.fromDocument(snapshotDoc);
        if (LiveStateSnapshot.FORMAT_TABLE.equals(snapshot.format())) {
            throw new IllegalArgumentException(
                    "table-format snapshot is not a live-state channel; use object-tree format "
                            + "to import into tree variables, then resolve via bindings");
        }
        for (LiveStateSnapshot.ObjectTreeVariable v : snapshot.objectTreeVariables()) {
            if (v.objectPath() == null || v.objectPath().isBlank()
                    || v.variableName() == null || v.variableName().isBlank()) {
                continue;
            }
            Object value = v.value();
            DataRecord record;
            if (value instanceof Number n) {
                record = DataRecord.single(DOUBLE_VALUE, Map.of("value", n.doubleValue()));
            } else {
                record = DataRecord.single(STRING_VALUE, Map.of("value", value != null ? String.valueOf(value) : ""));
            }
            simObjectAccess.setAuthorizedVariableValue(v.objectPath(), v.variableName(), record);
        }
    }

    private static String requireModelPath(Map<String, Object> body) {
        Object path = body != null ? body.get("modelPath") : null;
        if (!(path instanceof String modelPath) || modelPath.isBlank()) {
            throw new IllegalArgumentException(
                    "modelPath is required — live state is resolved from the object tree");
        }
        return modelPath;
    }

    private static List<Map<String, Object>> toInitMapRows(Map<String, Object> preview) {
        Object init = preview.get("initState");
        if (!(init instanceof Map<?, ?> m) || m.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map.Entry<?, ?> e : m.entrySet()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("to", String.valueOf(e.getKey()));
            row.put("value", e.getValue());
            rows.add(row);
        }
        return rows;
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
