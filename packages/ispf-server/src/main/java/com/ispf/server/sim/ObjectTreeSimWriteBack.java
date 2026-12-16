package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.Variable;
import com.ispf.plugin.sim.twin.TreeBindings;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.acl.VariableMemberAccessService;
import org.springframework.security.core.Authentication;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Optional opt-in write-back of sim KPI / per-unit results onto object-tree variables.
 * Off unless {@link TreeBindings.WriteBackSpec#enabled()} or the caller forces enable.
 * Failures are collected as warnings — never cross-tenant.
 */
public final class ObjectTreeSimWriteBack {

    private final ObjectManager objectManager;
    private final VariableMemberAccessService variableAccess;

    public ObjectTreeSimWriteBack(ObjectManager objectManager, VariableMemberAccessService variableAccess) {
        this.objectManager = Objects.requireNonNull(objectManager, "objectManager");
        this.variableAccess = Objects.requireNonNull(variableAccess, "variableAccess");
    }

    public Result write(
            TreeBindings.WriteBackSpec spec,
            Map<String, Double> kpis,
            Map<String, Object> entityStats,
            Authentication authentication,
            boolean forceEnable
    ) {
        Objects.requireNonNull(spec, "spec");
        if (!forceEnable && !spec.enabled()) {
            return Result.skipped("writeBack disabled");
        }
        List<String> written = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Map<String, Double> kpiMap = kpis == null ? Map.of() : kpis;

        for (TreeBindings.WriteBackBinding binding : spec.variables()) {
            Double value = kpiMap.get(binding.kpi());
            if (value == null) {
                warnings.add("missing kpi " + binding.kpi());
                continue;
            }
            tryWrite(binding.objectPath(), binding.variableName(), value, authentication, written, warnings);
        }

        if (entityStats != null) {
            Object treeUnits = entityStats.get("treeUnits");
            if (treeUnits instanceof Map<?, ?> unitsByResource) {
                for (TreeBindings.PerUnitWriteBack perUnit : spec.perUnit()) {
                    Object rows = unitsByResource.get(perUnit.resourceId());
                    if (!(rows instanceof List<?> list)) {
                        warnings.add("no treeUnits for resource " + perUnit.resourceId());
                        continue;
                    }
                    for (Object row : list) {
                        if (!(row instanceof Map<?, ?> m)) {
                            continue;
                        }
                        Object path = m.get("objectPath");
                        if (path == null || String.valueOf(path).isBlank()) {
                            continue;
                        }
                        String kpiKey = perUnit.kpiPrefix() + perUnit.resourceId();
                        Double value = kpiMap.get(kpiKey);
                        if (value == null) {
                            warnings.add("missing per-unit kpi " + kpiKey);
                            continue;
                        }
                        tryWrite(String.valueOf(path), perUnit.variableName(), value, authentication, written, warnings);
                    }
                }
            }
        }
        return new Result(true, written, warnings);
    }

    private void tryWrite(
            String objectPath,
            String variableName,
            double value,
            Authentication authentication,
            List<String> written,
            List<String> warnings
    ) {
        try {
            variableAccess.requireWrite(objectPath, variableName, authentication);
            Variable existing = objectManager.require(objectPath).getVariable(variableName).orElse(null);
            DataSchema schema = existing != null
                    ? existing.schema()
                    : DataSchema.builder("simWriteBack").field("value", FieldType.DOUBLE).build();
            objectManager.setVariableValue(
                    objectPath,
                    variableName,
                    DataRecord.single(schema, Map.of("value", value))
            );
            written.add(objectPath + "#" + variableName);
        } catch (RuntimeException ex) {
            warnings.add(objectPath + "#" + variableName + ": " + ex.getMessage());
        }
    }

    public record Result(boolean attempted, List<String> written, List<String> warnings) {
        public Result {
            written = written == null ? List.of() : List.copyOf(written);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        static Result skipped(String reason) {
            return new Result(false, List.of(), List.of(reason));
        }

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("attempted", attempted);
            out.put("written", written);
            out.put("warnings", warnings);
            return out;
        }
    }
}
