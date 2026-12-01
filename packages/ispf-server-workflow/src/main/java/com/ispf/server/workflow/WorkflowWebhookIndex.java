package com.ispf.server.workflow;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.spi.WorkflowObjectAccess;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Maps webhookSlug → workflow path for ACTIVE workflows.
 */
@Service
public class WorkflowWebhookIndex {

    private final WorkflowObjectAccess objects;
    private final ConcurrentHashMap<String, String> slugToPath = new ConcurrentHashMap<>();

    public WorkflowWebhookIndex(WorkflowObjectAccess objects) {
        this.objects = objects;
    }

    public void rebuild() {
        ObjectTreeTenantContext.runUnscoped(() -> {
            slugToPath.clear();
            Set<String> seen = new HashSet<>();
            try {
                for (PlatformObject child : objects.childrenOf("root.platform.workflows")) {
                    if (seen.add(child.path())) {
                        indexNode(child);
                    }
                }
            } catch (Exception ignored) {
                // folder may not exist yet
            }
            try {
                for (PlatformObject node : objects.all()) {
                    if (node.type() == ObjectType.WORKFLOW && seen.add(node.path())) {
                        indexNode(node);
                    }
                }
            } catch (Exception ignored) {
                // ignore
            }
        });
    }

    public void indexPath(String path) {
        if (path == null || path.isBlank()) {
            return;
        }
        PlatformObject node;
        try {
            node = objects.require(path);
        } catch (Exception ignored) {
            return;
        }
        String canonicalPath = node.path() != null ? node.path() : path;
        slugToPath.entrySet().removeIf(entry -> canonicalPath.equals(entry.getValue()) || path.equals(entry.getValue()));
        indexNode(node);
    }

    public Optional<String> resolve(String slug) {
        if (slug == null || slug.isBlank()) {
            return Optional.empty();
        }
        String key = slug.trim();
        String path = slugToPath.get(key);
        if (path == null) {
            rebuild();
            path = slugToPath.get(key);
        }
        if (path == null) {
            return Optional.empty();
        }
        if (!ObjectTreeTenantContext.current().isUnscoped()
                && !ObjectTreeTenantContext.isCanonicalVisible(path)) {
            return Optional.empty();
        }
        return Optional.of(path);
    }

    private void indexNode(PlatformObject node) {
        if (node.type() != ObjectType.WORKFLOW) {
            return;
        }
        String slug = readString(node, "webhookSlug").orElse("");
        if (slug.isBlank()) {
            return;
        }
        String status = readString(node, "status").orElse("DRAFT");
        if (!"ACTIVE".equalsIgnoreCase(status)) {
            return;
        }
        slugToPath.put(slug, node.path());
    }

    private static Optional<String> readString(PlatformObject node, String variableName) {
        return node.getVariable(variableName)
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString)
                .filter(value -> !value.isBlank());
    }
}
