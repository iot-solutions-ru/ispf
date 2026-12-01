package com.ispf.server.workflow;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.spi.WorkflowObjectAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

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
    private final Object writeLock = new Object();
    private volatile Map<String, Set<String>> slugToPaths = Map.of();

    public WorkflowWebhookIndex(WorkflowObjectAccess objects) {
        this.objects = objects;
    }

    /** Builds a fresh index off to the side and swaps it in, so readers never see a half-built or empty index. */
    public void rebuild() {
        synchronized (writeLock) {
            slugToPaths = buildFromTree();
        }
    }

    private Map<String, Set<String>> buildFromTree() {
        Map<String, Set<String>> fresh = new HashMap<>();
        ObjectTreeTenantContext.runUnscoped(() -> {
            Set<String> seen = new HashSet<>();
            try {
                for (PlatformObject child : objects.childrenOf("root.platform.workflows")) {
                    if (seen.add(child.path())) {
                        indexNode(fresh, child);
                    }
                }
            } catch (Exception ignored) {
                // folder may not exist yet
            }
            try {
                for (PlatformObject node : objects.all()) {
                    if (node.type() == ObjectType.WORKFLOW && seen.add(node.path())) {
                        indexNode(fresh, node);
                    }
                }
            } catch (Exception ignored) {
                // ignore
            }
        });
        return fresh;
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
        synchronized (writeLock) {
            Map<String, Set<String>> next = new HashMap<>(slugToPaths);
            removePath(next, canonicalPath);
            removePath(next, path);
            indexNode(next, node);
            slugToPaths = next;
        }
    }

    /**
     * Rejects activation when another workflow (in any tenant) already owns {@code slug}. The message does not
     * name the other workflow.
     */
    public void requireSlugAvailable(String workflowPath, String slug) {
        claimSlug(workflowPath, slug, () -> { });
    }

    /**
     * Atomic check-and-claim: under one lock the index is rebuilt from the tree, the slug is checked against every
     * other workflow, and {@code activation} (which makes this workflow ACTIVE) runs, so two concurrent
     * activations of one slug cannot both pass. A blank slug runs {@code activation} without a check.
     */
    public void claimSlug(String workflowPath, String slug, Runnable activation) {
        synchronized (writeLock) {
            if (slug != null && !slug.isBlank()) {
                Map<String, Set<String>> current = buildFromTree();
                slugToPaths = current;
                Set<String> owners = current.get(slug.trim());
                if (owners != null && owners.stream().anyMatch(owner -> !owner.equals(workflowPath))) {
                    throw new IllegalArgumentException("webhookSlug is already in use: " + slug.trim());
                }
            }
            activation.run();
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

    private static void removePath(Map<String, Set<String>> index, String path) {
        for (String slug : List.copyOf(index.keySet())) {
            Set<String> paths = index.get(slug);
            if (paths.contains(path)) {
                Set<String> next = new HashSet<>(paths);
                next.remove(path);
                if (next.isEmpty()) {
                    index.remove(slug);
                } else {
                    index.put(slug, Set.copyOf(next));
                }
            }
        }
    }

    private static void indexNode(Map<String, Set<String>> index, PlatformObject node) {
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
        Set<String> next = new HashSet<>(index.getOrDefault(slug.trim(), Set.of()));
        next.add(node.path());
        index.put(slug.trim(), Set.copyOf(next));
    }

    private static Optional<String> readString(PlatformObject node, String variableName) {
        return node.getVariable(variableName)
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString)
                .filter(value -> !value.isBlank());
    }
}
