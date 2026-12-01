package com.ispf.server.workflow;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.spi.WorkflowObjectAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Maps webhookSlug → ACTIVE workflow paths.
 *
 * <p>A webhook URL carries only the slug, so a slug is global across tenants. The index keeps every path that
 * claims a slug (never "last one wins"); a slug that is ambiguous for the caller resolves to nothing, so a webhook
 * can never start another tenant's workflow. New claims on a slug that is already taken are rejected when the
 * workflow is activated ({@link #requireSlugAvailable}).
 */
@Service
public class WorkflowWebhookIndex {

    private static final Logger log = LoggerFactory.getLogger(WorkflowWebhookIndex.class);

    private final WorkflowObjectAccess objects;
    private final ConcurrentHashMap<String, Set<String>> slugToPaths = new ConcurrentHashMap<>();

    public WorkflowWebhookIndex(WorkflowObjectAccess objects) {
        this.objects = objects;
    }

    public void rebuild() {
        ObjectTreeTenantContext.runUnscoped(() -> {
            slugToPaths.clear();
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
        removePath(canonicalPath);
        removePath(path);
        indexNode(node);
    }

    /**
     * Rejects activation when another workflow (in any tenant) already owns {@code slug}. The message does not
     * name the other workflow.
     */
    public void requireSlugAvailable(String workflowPath, String slug) {
        if (slug == null || slug.isBlank()) {
            return;
        }
        rebuild();
        Set<String> owners = slugToPaths.get(slug.trim());
        if (owners != null && owners.stream().anyMatch(owner -> !owner.equals(workflowPath))) {
            throw new IllegalArgumentException("webhookSlug is already in use: " + slug.trim());
        }
    }

    public Optional<String> resolve(String slug) {
        if (slug == null || slug.isBlank()) {
            return Optional.empty();
        }
        String key = slug.trim();
        Optional<String> resolved = resolveUnique(key);
        if (resolved.isEmpty() && !slugToPaths.containsKey(key)) {
            rebuild();
            resolved = resolveUnique(key);
        }
        return resolved;
    }

    private Optional<String> resolveUnique(String key) {
        Set<String> paths = slugToPaths.get(key);
        if (paths == null) {
            return Optional.empty();
        }
        boolean scoped = !ObjectTreeTenantContext.current().isUnscoped();
        Set<String> candidates = new HashSet<>();
        for (String candidate : paths) {
            if (!scoped || ObjectTreeTenantContext.isCanonicalVisible(candidate)) {
                candidates.add(candidate);
            }
        }
        if (candidates.size() > 1) {
            log.warn("webhookSlug '{}' is claimed by {} workflows; webhook is disabled until the slug is unique",
                    key, candidates.size());
            return Optional.empty();
        }
        return candidates.stream().findFirst();
    }

    private void removePath(String path) {
        for (String slug : slugToPaths.keySet()) {
            slugToPaths.computeIfPresent(slug, (key, paths) -> {
                if (!paths.contains(path)) {
                    return paths;
                }
                Set<String> next = new HashSet<>(paths);
                next.remove(path);
                return next.isEmpty() ? null : Set.copyOf(next);
            });
        }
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
        slugToPaths.compute(slug.trim(), (key, paths) -> {
            Set<String> next = paths == null ? new HashSet<>() : new HashSet<>(paths);
            next.add(node.path());
            return Set.copyOf(next);
        });
    }

    private static Optional<String> readString(PlatformObject node, String variableName) {
        return node.getVariable(variableName)
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString)
                .filter(value -> !value.isBlank());
    }
}
