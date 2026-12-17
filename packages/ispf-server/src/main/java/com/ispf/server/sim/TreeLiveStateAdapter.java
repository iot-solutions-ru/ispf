package com.ispf.server.sim;

import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.sim.twin.LiveStateAdapter;
import com.ispf.plugin.sim.twin.LiveStateSnapshot;
import com.ispf.server.spi.SimObjectAccess;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * {@link LiveStateAdapter} that reads the live ISPF object tree through {@link SimObjectAccess}
 * (permissions + tenant isolation). Never reads DEVICE for twin population attrs.
 */
public final class TreeLiveStateAdapter implements LiveStateAdapter {

    public static final String ID = "tree";

    public record ExplicitBinding(String objectPath, String variableName) {
        public ExplicitBinding {
            Objects.requireNonNull(objectPath, "objectPath");
            Objects.requireNonNull(variableName, "variableName");
        }
    }

    public record Selector(
            String parentPath,
            String objectType,
            String templateId,
            List<String> variableNames,
            boolean includeDescendants
    ) {
        public Selector {
            Objects.requireNonNull(parentPath, "parentPath");
            if (variableNames == null || variableNames.isEmpty()) {
                throw new IllegalArgumentException("variableNames required");
            }
            variableNames = List.copyOf(variableNames);
        }
    }

    private final SimObjectAccess access;
    private final List<ExplicitBinding> explicit;
    private final List<Selector> selectors;

    public TreeLiveStateAdapter(
            SimObjectAccess access,
            List<ExplicitBinding> explicit,
            List<Selector> selectors
    ) {
        this.access = Objects.requireNonNull(access, "access");
        this.explicit = explicit == null ? List.of() : List.copyOf(explicit);
        this.selectors = selectors == null ? List.of() : List.copyOf(selectors);
        if (this.explicit.isEmpty() && this.selectors.isEmpty()) {
            throw new IllegalArgumentException("at least one explicit binding or selector required");
        }
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LiveStateSnapshot pull() {
        List<Map<String, Object>> variables = new ArrayList<>();
        for (ExplicitBinding b : explicit) {
            pullOne(b.objectPath(), b.variableName(), variables);
        }
        for (Selector selector : selectors) {
            for (PlatformObject node : matchSelector(selector)) {
                if (node.type() == ObjectType.DEVICE) {
                    continue;
                }
                for (String varName : selector.variableNames()) {
                    pullOne(node.path(), varName, variables);
                }
            }
        }
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", LiveStateSnapshot.FORMAT_OBJECT_TREE);
        doc.put("capturedAt", Instant.now().toString());
        doc.put("adapterId", ID);
        doc.put("variables", variables);
        return LiveStateSnapshot.fromDocument(doc);
    }

    private List<PlatformObject> matchSelector(Selector selector) {
        String prefix = selector.parentPath().endsWith(".")
                ? selector.parentPath()
                : selector.parentPath() + ".";
        Set<ObjectType> types = Set.of();
        if (selector.objectType() != null && !selector.objectType().isBlank()) {
            try {
                types = Set.of(ObjectType.valueOf(selector.objectType().trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ex) {
                return List.of();
            }
        }
        List<PlatformObject> candidates = selector.includeDescendants()
                ? access.findCandidates(prefix, types)
                : access.childrenOf(selector.parentPath());
        List<PlatformObject> matched = new ArrayList<>();
        for (PlatformObject node : candidates) {
            if (!types.isEmpty() && !types.contains(node.type())) {
                continue;
            }
            if (selector.templateId() != null && !selector.templateId().isBlank()
                    && !selector.templateId().equals(node.templateId().orElse(null))) {
                continue;
            }
            matched.add(node);
        }
        matched.sort((a, b) -> a.path().compareTo(b.path()));
        return matched;
    }

    private void pullOne(String objectPath, String variableName, List<Map<String, Object>> variables) {
        access.readVariableField(objectPath, variableName, "value").ifPresent(value -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("objectPath", objectPath);
            row.put("variableName", variableName);
            row.put("value", value);
            variables.add(row);
        });
    }
}
