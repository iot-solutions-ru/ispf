package com.ispf.server.workflow;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.spi.LeaderLock;
import com.ispf.server.spi.WorkflowObjectAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Maps webhookSlug → ACTIVE workflow paths.
 *
 * <p>A webhook URL carries only the slug, so a slug is global across tenants. The index keeps every path that
 * claims a slug (never "last one wins"); a slug that is ambiguous for the caller resolves to nothing, so a webhook
 * can never start another tenant's workflow. New claims on a slug that is already taken are rejected when the
 * workflow is activated ({@link #guardedWrite}).
 *
 * <p>Uniqueness holds across cluster replicas: besides the local check, an activation takes a short database lease
 * on the slug ({@link LeaderLock}). Another replica cannot claim the same slug while that lease lives, and the lease
 * outlives the time the activation takes to reach the other replicas' trees, after which their local check sees it.
 * If both still end up ACTIVE (for example after a replication outage longer than the lease), the slug is
 * ambiguous and the webhook stays disabled.
 */
@Service
public class WorkflowWebhookIndex {

    private static final Logger log = LoggerFactory.getLogger(WorkflowWebhookIndex.class);

    static final Duration SLUG_CLAIM_TTL = Duration.ofMinutes(2);
    static final String SLUG_CLAIM_LOCK_PREFIX = "workflow-webhook-slug:";

    private final WorkflowObjectAccess objects;
    private final LeaderLock clusterLock;
    private static final ThreadLocal<Set<String>> GUARDED_WRITES = ThreadLocal.withInitial(HashSet::new);

    private final Object writeLock = new Object();
    private volatile Map<String, Set<String>> slugToPaths = Map.of();

    public WorkflowWebhookIndex(WorkflowObjectAccess objects, LeaderLock clusterLock) {
        this.objects = objects;
        this.clusterLock = Objects.requireNonNull(clusterLock, "clusterLock");
    }

    /**
     * Builds a fresh index off to the side and swaps it in, so readers never see a half-built or empty index. A
     * failed tree scan keeps the previous index.
     */
    public void rebuild() {
        synchronized (writeLock) {
            try {
                slugToPaths = buildFromTree();
            } catch (RuntimeException ex) {
                log.warn("Webhook slug index rebuild failed; keeping the previous index", ex);
            }
        }
    }

    /** Throws when the tree cannot be scanned: a partial map would hide slug owners from the uniqueness check. */
    private Map<String, Set<String>> buildFromTree() {
        Map<String, Set<String>> fresh = new HashMap<>();
        ObjectTreeTenantContext.runUnscoped(() -> {
            for (PlatformObject node : objects.findByType(ObjectType.WORKFLOW)) {
                indexNode(fresh, node);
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

    /** {@link #guardedWrite} with a slug known up front; a blank slug runs {@code activation} without a check. */
    public void claimSlug(String workflowPath, String slug, Runnable activation) {
        guardedWrite(workflowPath, () -> slug, activation);
    }

    /**
     * Atomic check-and-write for anything that can change a workflow's slug or ACTIVE status. Under one lock the
     * index is rebuilt from the tree, {@code slugToClaim} is evaluated (it must read the workflow's current state
     * itself and return the slug the workflow will hold while ACTIVE after {@code write}, or blank when it will
     * not be ACTIVE with a slug), that slug is checked against every other workflow (in any tenant), the cluster
     * lease on it is taken, and {@code write} runs. Two concurrent writes, on this replica or on two replicas,
     * cannot leave two ACTIVE workflows with one slug. The rejection message does not name the other workflow.
     * When the tree scan or the lease table fails, a write that claims a slug is refused with
     * {@link WorkflowWebhookIndexUnavailableException}; a write that leaves the workflow without an ACTIVE slug
     * (deactivation) cannot create a conflict and still runs.
     *
     * <p>A workflow that this replica's tree already shows ACTIVE with the slug owns it (uniqueness was settled
     * when it was activated), so a re-activation, a reapplied bundle or a retried request takes no lease and is
     * not blocked by a lease another replica took for this same workflow.
     *
     * <p>The lease belongs to the replica and lives {@link #SLUG_CLAIM_TTL}, long enough for the activation to
     * reach the other replicas' trees. It is released at once when the activation fails or when this replica
     * later takes the slug away from its last ACTIVE owner; a slug given up on another replica can be claimed
     * elsewhere only after the lease lapses.
     */
    public void guardedWrite(String workflowPath, Supplier<String> slugToClaim, Runnable write) {
        synchronized (writeLock) {
            Map<String, Set<String>> current;
            RuntimeException scanFailure = null;
            try {
                current = buildFromTree();
                slugToPaths = current;
            } catch (RuntimeException ex) {
                log.warn("Webhook slug index scan failed for a guarded write on {}", workflowPath, ex);
                scanFailure = ex;
                current = slugToPaths;
            }
            Set<String> previousSlugs = new HashSet<>();
            current.forEach((slug, owners) -> {
                if (owners.contains(workflowPath)) {
                    previousSlugs.add(slug);
                }
            });
            String claimed = slugToClaim.get();
            String key = claimed == null ? "" : claimed.trim();
            String lockName = null;
            if (!key.isEmpty()) {
                if (scanFailure != null) {
                    throw new WorkflowWebhookIndexUnavailableException(
                            "Workflow webhook index unavailable; retry later", scanFailure);
                }
                Set<String> owners = current.get(key);
                if (owners != null && owners.stream().anyMatch(owner -> !owner.equals(workflowPath))) {
                    throw slugInUse(key);
                }
                if (!previousSlugs.contains(key)) {
                    lockName = slugClaimLockName(key);
                    boolean acquired;
                    try {
                        acquired = clusterLock.tryAcquire(lockName, SLUG_CLAIM_TTL);
                    } catch (RuntimeException ex) {
                        log.warn("Webhook slug lease unavailable for {}", workflowPath, ex);
                        throw new WorkflowWebhookIndexUnavailableException(
                                "Workflow webhook slug lease unavailable; retry later", ex);
                    }
                    if (!acquired) {
                        throw slugInUse(key);
                    }
                }
            }
            boolean marked = GUARDED_WRITES.get().add(workflowPath);
            try {
                write.run();
            } catch (RuntimeException | Error ex) {
                if (lockName != null) {
                    releaseQuietly(lockName);
                }
                throw ex;
            } finally {
                if (marked) {
                    GUARDED_WRITES.get().remove(workflowPath);
                }
            }
            indexPath(workflowPath);
            for (String previous : previousSlugs) {
                if (!previous.equals(key) && !slugToPaths.containsKey(previous)) {
                    releaseQuietly(slugClaimLockName(previous));
                }
            }
        }
    }

    /**
     * Whether this thread is inside the {@code write} of a {@link #guardedWrite} for {@code workflowPath}: variable
     * writes it makes on that workflow are already checked and must not be guarded a second time.
     */
    public static boolean isGuardedWriteInProgress(String workflowPath) {
        return workflowPath != null && GUARDED_WRITES.get().contains(workflowPath);
    }

    static String slugClaimLockName(String slug) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(slug.getBytes(StandardCharsets.UTF_8));
            return SLUG_CLAIM_LOCK_PREFIX + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static IllegalArgumentException slugInUse(String slug) {
        return new IllegalArgumentException("webhookSlug is already in use: " + slug);
    }

    private void releaseQuietly(String lockName) {
        try {
            clusterLock.release(lockName);
        } catch (RuntimeException ex) {
            log.debug("Webhook slug lease {} not released: {}", lockName, ex.getMessage());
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
