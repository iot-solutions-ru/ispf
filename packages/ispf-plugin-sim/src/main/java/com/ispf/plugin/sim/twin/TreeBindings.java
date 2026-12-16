package com.ispf.plugin.sim.twin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Parsed {@code treeBindings} section of {@code sim-model-v1}: generate resource units /
 * agent populations from ISPF object-tree digital twins, plus optional write-back.
 */
public final class TreeBindings {

    private final List<ResourceBinding> resources;
    private final List<AgentBinding> agents;
    private final WriteBackSpec writeBack;

    private TreeBindings(List<ResourceBinding> resources, List<AgentBinding> agents, WriteBackSpec writeBack) {
        this.resources = List.copyOf(resources);
        this.agents = List.copyOf(agents);
        this.writeBack = writeBack;
    }

    public List<ResourceBinding> resources() {
        return resources;
    }

    public List<AgentBinding> agents() {
        return agents;
    }

    public WriteBackSpec writeBack() {
        return writeBack;
    }

    public boolean isEmpty() {
        return resources.isEmpty() && agents.isEmpty() && (writeBack == null || !writeBack.enabled());
    }

    @SuppressWarnings("unchecked")
    public static TreeBindings fromDocument(Map<String, Object> modelOrBindings) {
        Objects.requireNonNull(modelOrBindings, "document");
        Map<String, Object> root = modelOrBindings;
        if (modelOrBindings.get("treeBindings") instanceof Map<?, ?> nested) {
            root = (Map<String, Object>) nested;
        }
        List<ResourceBinding> resources = new ArrayList<>();
        if (root.get("resources") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    resources.add(ResourceBinding.fromMap((Map<String, Object>) m));
                }
            }
        }
        List<AgentBinding> agents = new ArrayList<>();
        if (root.get("agents") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    agents.add(AgentBinding.fromMap((Map<String, Object>) m));
                }
            }
        }
        WriteBackSpec writeBack = WriteBackSpec.disabled();
        if (root.get("writeBack") instanceof Map<?, ?> wb) {
            writeBack = WriteBackSpec.fromMap((Map<String, Object>) wb);
        }
        return new TreeBindings(resources, agents, writeBack);
    }

    public record TreeSelector(String parentPath, String objectType, boolean includeDescendants) {
        public TreeSelector {
            Objects.requireNonNull(parentPath, "parentPath");
            if (parentPath.isBlank()) {
                throw new IllegalArgumentException("treeBindings selector.parentPath required");
            }
        }

        @SuppressWarnings("unchecked")
        static TreeSelector fromMap(Map<String, Object> m) {
            Object parent = m.get("parentPath");
            if (parent == null || String.valueOf(parent).isBlank()) {
                throw new IllegalArgumentException("treeBindings selector.parentPath required");
            }
            String type = m.get("objectType") != null ? String.valueOf(m.get("objectType")) : null;
            boolean descendants = !(m.get("includeDescendants") instanceof Boolean b) || b;
            return new TreeSelector(String.valueOf(parent), type, descendants);
        }
    }

    public record ResourceBinding(
            String resourceId,
            String mode,
            TreeSelector selector,
            String unitIdFrom,
            int capacityPerObject,
            String capacityParam,
            List<String> variableNames
    ) {
        public ResourceBinding {
            Objects.requireNonNull(resourceId, "resourceId");
            if (resourceId.isBlank()) {
                throw new IllegalArgumentException("treeBindings.resources.resourceId required");
            }
            mode = mode == null || mode.isBlank() ? "unitsFromTree" : mode;
            if (!"unitsFromTree".equals(mode)) {
                throw new IllegalArgumentException("unsupported treeBindings.resources.mode: " + mode);
            }
            Objects.requireNonNull(selector, "selector");
            unitIdFrom = unitIdFrom == null || unitIdFrom.isBlank() ? "objectPath" : unitIdFrom;
            if (capacityPerObject < 1) {
                throw new IllegalArgumentException("capacityPerObject must be >= 1");
            }
            variableNames = variableNames == null || variableNames.isEmpty()
                    ? List.of("source", "ratedTons", "simUtil")
                    : List.copyOf(variableNames);
        }

        static ResourceBinding fromMap(Map<String, Object> m) {
            Object id = m.containsKey("resourceId") ? m.get("resourceId") : m.get("id");
            if (id == null || String.valueOf(id).isBlank()) {
                throw new IllegalArgumentException("treeBindings.resources.resourceId required");
            }
            if (!(m.get("selector") instanceof Map<?, ?> sel)) {
                throw new IllegalArgumentException("treeBindings.resources.selector required");
            }
            @SuppressWarnings("unchecked")
            TreeSelector selector = TreeSelector.fromMap((Map<String, Object>) sel);
            int cap = m.get("capacityPerObject") instanceof Number n ? Math.max(1, n.intValue()) : 1;
            String capacityParam = m.get("capacityParam") != null ? String.valueOf(m.get("capacityParam")) : null;
            String unitIdFrom = m.get("unitIdFrom") != null ? String.valueOf(m.get("unitIdFrom")) : "objectPath";
            String mode = m.get("mode") != null ? String.valueOf(m.get("mode")) : "unitsFromTree";
            List<String> vars = new ArrayList<>();
            Object rawVars = m.containsKey("variableNames") ? m.get("variableNames") : m.get("variables");
            if (rawVars instanceof List<?> list) {
                for (Object v : list) {
                    if (v != null && !String.valueOf(v).isBlank()) {
                        vars.add(String.valueOf(v));
                    }
                }
            }
            return new ResourceBinding(String.valueOf(id), mode, selector, unitIdFrom, cap, capacityParam, vars);
        }
    }

    public record AgentBinding(
            String agentType,
            TreeSelector selector,
            String idFrom,
            Map<String, String> attrsFromVariables
    ) {
        public AgentBinding {
            Objects.requireNonNull(agentType, "agentType");
            if (agentType.isBlank()) {
                throw new IllegalArgumentException("treeBindings.agents.agentType required");
            }
            Objects.requireNonNull(selector, "selector");
            idFrom = idFrom == null || idFrom.isBlank() ? "objectPath" : idFrom;
            attrsFromVariables = attrsFromVariables == null ? Map.of() : Map.copyOf(attrsFromVariables);
        }

        static AgentBinding fromMap(Map<String, Object> m) {
            Object type = m.containsKey("agentType") ? m.get("agentType") : m.get("id");
            if (type == null || String.valueOf(type).isBlank()) {
                throw new IllegalArgumentException("treeBindings.agents.agentType required");
            }
            if (!(m.get("selector") instanceof Map<?, ?> sel)) {
                throw new IllegalArgumentException("treeBindings.agents.selector required");
            }
            @SuppressWarnings("unchecked")
            TreeSelector selector = TreeSelector.fromMap((Map<String, Object>) sel);
            String idFrom = m.get("idFrom") != null ? String.valueOf(m.get("idFrom")) : "objectPath";
            Map<String, String> attrs = new LinkedHashMap<>();
            if (m.get("attrsFromVariables") instanceof Map<?, ?> am) {
                am.forEach((k, v) -> {
                    if (k != null && v != null) {
                        attrs.put(String.valueOf(k), String.valueOf(v));
                    }
                });
            }
            return new AgentBinding(String.valueOf(type), selector, idFrom, attrs);
        }
    }

    public record WriteBackBinding(String kpi, String objectPath, String variableName) {
        public WriteBackBinding {
            Objects.requireNonNull(kpi, "kpi");
            Objects.requireNonNull(objectPath, "objectPath");
            Objects.requireNonNull(variableName, "variableName");
            if (kpi.isBlank() || objectPath.isBlank() || variableName.isBlank()) {
                throw new IllegalArgumentException("writeBack binding fields must be non-blank");
            }
        }
    }

    public record PerUnitWriteBack(String resourceId, String kpiPrefix, String variableName) {
        public PerUnitWriteBack {
            Objects.requireNonNull(resourceId, "resourceId");
            Objects.requireNonNull(variableName, "variableName");
            kpiPrefix = kpiPrefix == null ? "util." : kpiPrefix;
            if (resourceId.isBlank() || variableName.isBlank()) {
                throw new IllegalArgumentException("perUnit writeBack fields must be non-blank");
            }
        }
    }

    public record WriteBackSpec(boolean enabled, List<WriteBackBinding> variables, List<PerUnitWriteBack> perUnit) {
        public WriteBackSpec {
            variables = variables == null ? List.of() : List.copyOf(variables);
            perUnit = perUnit == null ? List.of() : List.copyOf(perUnit);
        }

        public static WriteBackSpec disabled() {
            return new WriteBackSpec(false, List.of(), List.of());
        }

        @SuppressWarnings("unchecked")
        static WriteBackSpec fromMap(Map<String, Object> m) {
            boolean enabled = m.get("enabled") instanceof Boolean b && b;
            List<WriteBackBinding> vars = new ArrayList<>();
            if (m.get("variables") instanceof List<?> list) {
                for (Object item : list) {
                    if (!(item instanceof Map<?, ?> row)) {
                        continue;
                    }
                    Map<String, Object> r = (Map<String, Object>) row;
                    Object kpi = r.get("kpi");
                    Object path = r.containsKey("objectPath") ? r.get("objectPath") : r.get("path");
                    Object name = r.containsKey("variableName") ? r.get("variableName") : r.get("name");
                    if (kpi == null || path == null || name == null) {
                        throw new IllegalArgumentException("writeBack.variables require kpi, objectPath, variableName");
                    }
                    vars.add(new WriteBackBinding(String.valueOf(kpi), String.valueOf(path), String.valueOf(name)));
                }
            }
            List<PerUnitWriteBack> perUnit = new ArrayList<>();
            if (m.get("perUnit") instanceof List<?> list) {
                for (Object item : list) {
                    if (!(item instanceof Map<?, ?> row)) {
                        continue;
                    }
                    Map<String, Object> r = (Map<String, Object>) row;
                    Object resourceId = r.containsKey("resourceId") ? r.get("resourceId") : r.get("fromResource");
                    Object varName = r.containsKey("variableName") ? r.get("variableName") : r.get("name");
                    if (resourceId == null || varName == null) {
                        throw new IllegalArgumentException("writeBack.perUnit require resourceId and variableName");
                    }
                    String prefix = r.get("kpiPrefix") != null ? String.valueOf(r.get("kpiPrefix")) : "util.";
                    perUnit.add(new PerUnitWriteBack(String.valueOf(resourceId), prefix, String.valueOf(varName)));
                }
            }
            return new WriteBackSpec(enabled, vars, perUnit);
        }
    }
}
