package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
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
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.spi.SimObjectAccess;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Twin façades that resolve live inputs from the object tree ({@link SimTwinBindingService}).
 * Caller JSON snapshots are accepted only as an explicit thin import into tree variables
 * ({@code import:true}), never as a parallel engine channel.
 */
@Service
public class SimTwinService {

    private final SimModelService modelService;
    private final SimTwinBindingService bindingService;
    private final SimObjectAccess simObjectAccess;
    private final SimRunAccessGuard accessGuard;
    private final ObjectAccessService objectAccessService;
    private final PlanFactKpiComparator planFactComparator = new PlanFactKpiComparator.DefaultStub();

    public SimTwinService(
            SimModelService modelService,
            SimTwinBindingService bindingService,
            SimObjectAccess simObjectAccess,
            SimRunAccessGuard accessGuard,
            ObjectAccessService objectAccessService
    ) {
        this.modelService = modelService;
        this.bindingService = bindingService;
        this.simObjectAccess = simObjectAccess;
        this.accessGuard = accessGuard;
        this.objectAccessService = objectAccessService;
    }

    /**
     * Resolve live params/init from the tree via model {@code bindings}.
     * Optional {@code snapshot} (object-tree format only) requires {@code import:true}: values
     * are written into tree variables through {@link SimObjectAccess}, then resolution runs
     * from the tree. Table-format snapshots and any {@code mapping} channel are rejected.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> mapLiveState(Map<String, Object> body) {
        String modelPath = requireModelPath(body);
        if (body.get("mapping") instanceof Map<?, ?>) {
            throw new IllegalArgumentException(
                    "mapping is not a live-state channel; use model bindings "
                            + "(optional snapshot requires import:true as a thin tree import)");
        }
        if (body.get("snapshot") instanceof Map<?, ?>) {
            if (!isImportRequested(body)) {
                throw new IllegalArgumentException(
                        "snapshot requires import:true (thin write into tree variables); "
                                + "omit snapshot for bind-only preview via /twin/bind-preview");
            }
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

    public Map<String, Object> runRollingHorizon(Map<String, Object> body) {
        return runRollingHorizon(body, new AtomicBoolean(false));
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> runRollingHorizon(Map<String, Object> body, AtomicBoolean cancel) {
        if (body.get("snapshot") instanceof Map<?, ?> || body.get("mapping") instanceof Map<?, ?>) {
            throw new IllegalArgumentException(
                    "rolling-horizon live state must come from the object tree (model bindings); "
                            + "mapping/snapshot is not a parallel channel — import via /twin/map "
                            + "with import:true first, or set bindings on the SIM_MODEL");
        }
        String modelPath = requireModelPath(body);
        Map<String, Object> document = body.get("document") instanceof Map<?, ?> doc
                ? (Map<String, Object>) doc
                : modelService.getModelDocument(modelPath);
        List<SimPopulationExpander.MatchedUnit> units = bindingService.resolvePopulationUnits(document, modelPath);
        Map<String, Object> expanded = SimPopulationExpander.expand(document, units);
        CompiledSimModel model = modelService.compileDocument(expanded);
        Map<String, Object> planDoc = requireMap(body, "plan");
        RollingHorizonPlan plan = RollingHorizonPlan.fromDocument(planDoc);
        boolean warmStart = body.get("warmStart") instanceof Boolean b ? b : true;
        WarmStartCollisionMode collisionMode = resolveCollisionMode(body);
        // Keep topology fixed while refreshing variable bindings for each window.
        List<String> warnings = new ArrayList<>();
        RollingHorizonRunner runner = new RollingHorizonRunner(model, warmStart, collisionMode);
        AtomicBoolean effectiveCancel = cancel != null ? cancel : new AtomicBoolean(false);
        List<RollingHorizonRunner.WindowRunResult> runs = runner.run(
                plan,
                idx -> {
                    var current = bindingService.resolveBindings(document, modelPath);
                    current.warnings().forEach(w -> warnings.add("window " + idx + ": " + w));
                    return new LiveStateMapper.LiveStateRunInputs(current.params(), current.initState());
                },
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
        out.put("bindingWarnings", warnings);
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

    /**
     * Thin import: object-tree snapshot variables → tree via {@link SimObjectAccess}.
     * Validates tenant scope + write ACL + non-DEVICE + schema fit for every target first,
     * then writes (avoids leaving a partial import when a later target fails validation).
     */
    void importSnapshotIntoTree(Map<String, Object> snapshotDoc) {
        LiveStateSnapshot snapshot = LiveStateSnapshot.fromDocument(snapshotDoc);
        if (LiveStateSnapshot.FORMAT_TABLE.equals(snapshot.format())) {
            throw new IllegalArgumentException(
                    "table-format snapshot is not a live-state channel; use object-tree format "
                            + "to import into tree variables, then resolve via bindings");
        }
        Authentication auth = currentAuthentication();
        record PendingWrite(String path, String variableName, DataRecord record) {
        }
        List<PendingWrite> pending = new ArrayList<>();
        for (LiveStateSnapshot.ObjectTreeVariable v : snapshot.objectTreeVariables()) {
            if (v.objectPath() == null || v.objectPath().isBlank()
                    || v.variableName() == null || v.variableName().isBlank()) {
                continue;
            }
            String canonical = accessGuard.canonicalPath(v.objectPath(), auth);
            accessGuard.requireScope(canonical, auth);
            if (auth != null) {
                objectAccessService.requireWrite(canonical, auth);
            }
            PlatformObject node = simObjectAccess.findByPath(canonical).orElse(null);
            if (node == null) {
                throw new IllegalArgumentException("snapshot target object not found: " + canonical);
            }
            if (node.type() == ObjectType.DEVICE) {
                throw new IllegalArgumentException(
                        "snapshot import refuses DEVICE targets (telemetry hosts): " + canonical);
            }
            Variable variable = node.getVariable(v.variableName()).orElse(null);
            if (variable == null) {
                throw new IllegalArgumentException(
                        "snapshot target variable not found: " + canonical + "." + v.variableName());
            }
            DataRecord record = coerceToVariableSchema(variable, v.value(), canonical, v.variableName());
            pending.add(new PendingWrite(canonical, v.variableName(), record));
        }
        for (PendingWrite write : pending) {
            simObjectAccess.setAuthorizedVariableValue(write.path(), write.variableName(), write.record());
        }
    }

    private static DataRecord coerceToVariableSchema(
            Variable variable,
            Object value,
            String path,
            String variableName
    ) {
        DataSchema schema = variable.schema();
        if (schema == null || schema.fields() == null || schema.fields().isEmpty()) {
            throw new IllegalArgumentException(
                    "snapshot target has no schema: " + path + "." + variableName);
        }
        if (schema.fields().size() != 1) {
            throw new IllegalArgumentException(
                    "snapshot import supports single-field variables only: "
                            + path + "." + variableName
                            + " has " + schema.fields().size() + " fields");
        }
        var field = schema.fields().getFirst();
        FieldType type = field.type();
        String fieldName = field.name();
        try {
            Object coerced = switch (type) {
                case DOUBLE -> value instanceof Number n
                        ? n.doubleValue()
                        : Double.parseDouble(String.valueOf(value));
                case LONG -> value instanceof Number n
                        ? n.longValue()
                        : Long.parseLong(String.valueOf(value));
                case INTEGER -> value instanceof Number n
                        ? n.intValue()
                        : Integer.parseInt(String.valueOf(value));
                case BOOLEAN -> coerceBoolean(value);
                case STRING -> value != null ? String.valueOf(value) : "";
                default -> throw new IllegalArgumentException("unsupported field type " + type);
            };
            return DataRecord.single(schema, Map.of(fieldName, coerced));
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException(
                    "snapshot value does not fit variable schema "
                            + path + "." + variableName + " (" + type + "): " + ex.getMessage(),
                    ex
            );
        }
    }

    private static boolean coerceBoolean(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            if (n.intValue() == 1 && n.doubleValue() == 1.0) {
                return true;
            }
            if (n.intValue() == 0 && n.doubleValue() == 0.0) {
                return false;
            }
            throw new IllegalArgumentException("not a boolean: " + value);
        }
        String s = String.valueOf(value).trim();
        if ("true".equalsIgnoreCase(s) || "1".equals(s)) {
            return true;
        }
        if ("false".equalsIgnoreCase(s) || "0".equals(s)) {
            return false;
        }
        throw new IllegalArgumentException("not a boolean: " + value);
    }

    private static Authentication currentAuthentication() {
        if (VariableAclRequestContext.isMemberEnforced()) {
            return VariableAclRequestContext.requireAuthentication();
        }
        return SecurityContextHolder.getContext().getAuthentication();
    }

    private static boolean isImportRequested(Map<String, Object> body) {
        Object flag = body.get("import");
        if (flag instanceof Boolean b) {
            return b;
        }
        return flag != null && "true".equalsIgnoreCase(String.valueOf(flag).trim());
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
