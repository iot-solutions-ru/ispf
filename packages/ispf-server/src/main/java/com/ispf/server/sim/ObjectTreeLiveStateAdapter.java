package com.ispf.server.sim;

import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.plugin.sim.twin.LiveStateAdapter;
import com.ispf.plugin.sim.twin.LiveStateSnapshot;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableMemberAccessService;
import org.springframework.security.core.Authentication;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Server-side {@link LiveStateAdapter} that builds an object-tree snapshot from the live
 * ISPF object tree (explicit paths and/or type+parent selectors). Unreadable objects/variables
 * are skipped — never cross-tenant.
 */
public final class ObjectTreeLiveStateAdapter implements LiveStateAdapter {

    public static final String ID = "object-tree";

    public record ExplicitBinding(String objectPath, String variableName) {
        public ExplicitBinding {
            Objects.requireNonNull(objectPath, "objectPath");
            Objects.requireNonNull(variableName, "variableName");
            if (objectPath.isBlank() || variableName.isBlank()) {
                throw new IllegalArgumentException("objectPath and variableName must be non-blank");
            }
        }
    }

    /**
     * @param parentPath           folder/parent to search under
     * @param objectType           optional {@link ObjectType} name (null = any)
     * @param variableNames        variables to pull from each matched object
     * @param includeDescendants   when true, use path-prefix scan; else direct children only
     */
    public record Selector(
            String parentPath,
            String objectType,
            List<String> variableNames,
            boolean includeDescendants
    ) {
        public Selector {
            Objects.requireNonNull(parentPath, "parentPath");
            if (parentPath.isBlank()) {
                throw new IllegalArgumentException("parentPath must be non-blank");
            }
            if (variableNames == null || variableNames.isEmpty()) {
                throw new IllegalArgumentException("variableNames required");
            }
            variableNames = List.copyOf(variableNames);
        }
    }

    public record Config(List<ExplicitBinding> explicit, List<Selector> selectors) {
        public Config {
            explicit = explicit == null ? List.of() : List.copyOf(explicit);
            selectors = selectors == null ? List.of() : List.copyOf(selectors);
            if (explicit.isEmpty() && selectors.isEmpty()) {
                throw new IllegalArgumentException("at least one explicit binding or selector is required");
            }
        }

        @SuppressWarnings("unchecked")
        public static Config fromDocument(Map<String, Object> doc) {
            Objects.requireNonNull(doc, "doc");
            List<ExplicitBinding> explicit = new ArrayList<>();
            Object rawExplicit = doc.containsKey("explicit") ? doc.get("explicit") : doc.get("mappings");
            if (rawExplicit instanceof List<?> list) {
                for (Object item : list) {
                    if (!(item instanceof Map<?, ?> m)) {
                        continue;
                    }
                    Map<String, Object> row = (Map<String, Object>) m;
                    Object path = row.containsKey("objectPath") ? row.get("objectPath") : row.get("path");
                    Object name = row.containsKey("variableName") ? row.get("variableName") : row.get("name");
                    if (path == null || name == null) {
                        continue;
                    }
                    explicit.add(new ExplicitBinding(String.valueOf(path), String.valueOf(name)));
                }
            }
            List<Selector> selectors = new ArrayList<>();
            if (doc.get("selectors") instanceof List<?> list) {
                for (Object item : list) {
                    if (!(item instanceof Map<?, ?> m)) {
                        continue;
                    }
                    Map<String, Object> row = (Map<String, Object>) m;
                    Object parent = row.get("parentPath");
                    if (parent == null || String.valueOf(parent).isBlank()) {
                        throw new IllegalArgumentException("selector.parentPath required");
                    }
                    String type = row.get("objectType") != null ? String.valueOf(row.get("objectType")) : null;
                    List<String> names = new ArrayList<>();
                    Object vars = row.containsKey("variableNames") ? row.get("variableNames") : row.get("variables");
                    if (vars instanceof List<?> vlist) {
                        for (Object v : vlist) {
                            if (v != null && !String.valueOf(v).isBlank()) {
                                names.add(String.valueOf(v));
                            }
                        }
                    }
                    boolean descendants = !(row.get("includeDescendants") instanceof Boolean b) || b;
                    selectors.add(new Selector(String.valueOf(parent), type, names, descendants));
                }
            }
            return new Config(explicit, selectors);
        }
    }

    private final ObjectManager objectManager;
    private final ObjectAccessService objectAccess;
    private final VariableMemberAccessService variableAccess;
    private final Supplier<Authentication> authentication;
    private final Config config;

    public ObjectTreeLiveStateAdapter(
            ObjectManager objectManager,
            ObjectAccessService objectAccess,
            VariableMemberAccessService variableAccess,
            Supplier<Authentication> authentication,
            Config config
    ) {
        this.objectManager = Objects.requireNonNull(objectManager, "objectManager");
        this.objectAccess = Objects.requireNonNull(objectAccess, "objectAccess");
        this.variableAccess = Objects.requireNonNull(variableAccess, "variableAccess");
        this.authentication = Objects.requireNonNull(authentication, "authentication");
        this.config = Objects.requireNonNull(config, "config");
    }

    @Override
    public String id() {
        return ID;
    }

    public Config config() {
        return config;
    }

    @Override
    public LiveStateSnapshot pull() {
        Authentication auth = authentication.get();
        List<Map<String, Object>> variables = new ArrayList<>();
        LinkedHashMap<String, Map<String, Object>> nodesByPath = new LinkedHashMap<>();

        for (ExplicitBinding b : config.explicit()) {
            pullOne(b.objectPath(), b.variableName(), auth, variables, nodesByPath);
        }
        for (Selector selector : config.selectors()) {
            for (PlatformObject node : matchSelector(selector, auth)) {
                for (String varName : selector.variableNames()) {
                    pullOne(node.path(), varName, auth, variables, nodesByPath);
                }
            }
        }

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", LiveStateSnapshot.FORMAT_OBJECT_TREE);
        doc.put("capturedAt", Instant.now().toString());
        doc.put("adapterId", ID);
        doc.put("variables", variables);
        doc.put("nodes", new ArrayList<>(nodesByPath.values()));
        return LiveStateSnapshot.fromDocument(doc);
    }

    /**
     * Returns matched object paths for selectors (and explicit binding paths), after ACL.
     * Used by tree-binding expansion (capacity / agent population).
     */
    public List<MatchedUnit> matchUnits() {
        Authentication auth = authentication.get();
        List<MatchedUnit> out = new ArrayList<>();
        for (Selector selector : config.selectors()) {
            for (PlatformObject node : matchSelector(selector, auth)) {
                Map<String, Object> attrs = new LinkedHashMap<>();
                for (String varName : selector.variableNames()) {
                    if (!variableAccess.canRead(node.path(), varName, auth)) {
                        continue;
                    }
                    node.getVariable(varName).ifPresent(v -> attrs.put(varName, valueOf(v)));
                }
                out.add(new MatchedUnit(node.path(), node.type().name(), attrs));
            }
        }
        for (ExplicitBinding b : config.explicit()) {
            if (!canReadObject(b.objectPath(), auth)) {
                continue;
            }
            Map<String, Object> attrs = new LinkedHashMap<>();
            if (variableAccess.canRead(b.objectPath(), b.variableName(), auth)) {
                objectManager.tree().findByPath(b.objectPath()).flatMap(n -> n.getVariable(b.variableName()))
                        .ifPresent(v -> attrs.put(b.variableName(), valueOf(v)));
            }
            String type = objectManager.tree().findByPath(b.objectPath()).map(n -> n.type().name()).orElse("");
            out.add(new MatchedUnit(b.objectPath(), type, attrs));
        }
        return List.copyOf(out);
    }

    public record MatchedUnit(String objectPath, String objectType, Map<String, Object> attrs) {
    }

    private List<PlatformObject> matchSelector(Selector selector, Authentication auth) {
        if (!canReadObject(selector.parentPath(), auth)) {
            return List.of();
        }
        ObjectTree tree = objectManager.tree();
        List<PlatformObject> candidates;
        if (selector.includeDescendants()) {
            String prefix = selector.parentPath().endsWith(".")
                    ? selector.parentPath()
                    : selector.parentPath() + ".";
            candidates = tree.findByPathPrefix(prefix);
        } else {
            candidates = tree.childrenOf(selector.parentPath());
        }
        ObjectType expected = parseType(selector.objectType());
        List<PlatformObject> matched = new ArrayList<>();
        for (PlatformObject node : candidates) {
            if (expected != null && node.type() != expected) {
                continue;
            }
            if (!canReadObject(node.path(), auth)) {
                continue;
            }
            matched.add(node);
        }
        matched.sort((a, b) -> a.path().compareTo(b.path()));
        return matched;
    }

    private void pullOne(
            String objectPath,
            String variableName,
            Authentication auth,
            List<Map<String, Object>> variables,
            Map<String, Map<String, Object>> nodesByPath
    ) {
        if (!canReadObject(objectPath, auth) || !variableAccess.canRead(objectPath, variableName, auth)) {
            return;
        }
        PlatformObject node = objectManager.tree().findByPath(objectPath).orElse(null);
        if (node == null) {
            return;
        }
        Variable variable = node.getVariable(variableName).orElse(null);
        if (variable == null) {
            return;
        }
        Object value = valueOf(variable);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("objectPath", node.path());
        row.put("variableName", variableName);
        row.put("value", value);
        variables.add(row);

        Map<String, Object> nodeDoc = nodesByPath.computeIfAbsent(node.path(), path -> {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("path", path);
            n.put("objectType", node.type().name());
            n.put("variables", new ArrayList<Map<String, Object>>());
            return n;
        });
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> nodeVars = (List<Map<String, Object>>) nodeDoc.get("variables");
        Map<String, Object> vrow = new LinkedHashMap<>();
        vrow.put("name", variableName);
        vrow.put("value", value);
        nodeVars.add(vrow);
    }

    private boolean canReadObject(String path, Authentication auth) {
        try {
            objectAccess.requireRead(path, auth);
            return objectManager.tree().findByPath(path).isPresent();
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static Object valueOf(Variable variable) {
        if (variable == null) {
            return null;
        }
        return variable.value().map(record -> {
            if (record.rowCount() == 0) {
                return null;
            }
            Map<String, Object> row = record.firstRow();
            if (row.containsKey("value")) {
                return row.get("value");
            }
            if (row.size() == 1) {
                return row.values().iterator().next();
            }
            return new LinkedHashMap<>(row);
        }).orElse(null);
    }

    private static ObjectType parseType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ObjectType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("unknown objectType: " + raw);
        }
    }
}
