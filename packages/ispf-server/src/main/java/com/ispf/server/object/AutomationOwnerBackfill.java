package com.ispf.server.object;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.platform.ClusterPlatformBootstrapService;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.spi.AuthorInvocationScope;
import com.ispf.server.spi.ObjectTreeReadyOrder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;

/**
 * One-time owner backfill for automations created before V104, when schedules, workflows, correlators, process
 * programs and binding rules had no owner and ran as trusted system code.
 *
 * <p>Runs on the first start with RBAC enabled, before the object tree is marked ready (so before schedulers
 * tick). It does not depend on demo fixtures ({@code ispf.bootstrap.fixtures-enabled}); in a cluster one replica
 * at a time holds a renewed lease for the whole pass. Each owner-less artifact gets its node's last editor when that is an enabled account, otherwise
 * {@link AuthorInvocationScope#SYSTEM_OWNER}. Existing owners are never changed. The V104 marker row is deleted
 * only after every node succeeded, so artifacts that become owner-less later are not elevated by a restart. When
 * any node fails, the marker stays and the whole pass runs again on the next start; it only fills blank owners,
 * so nodes already done are left as they are.
 */
@Component
public class AutomationOwnerBackfill {

    static final String TASK_ID = "v104-automation-owner-backfill";

    private static final Logger log = LoggerFactory.getLogger(AutomationOwnerBackfill.class);
    private static final Set<ObjectType> OWNED_TYPES = Set.of(
            ObjectType.WORKFLOW,
            ObjectType.CORRELATOR,
            ObjectType.SCHEDULE,
            ObjectType.PROCESS_PROGRAM
    );

    private final JdbcTemplate jdbcTemplate;
    private final ObjectManager objectManager;
    private final SystemObjectStructureService structureService;
    private final BindingRulesService bindingRulesService;
    private final AuthorPrincipalResolver resolver;
    private final ObjectProvider<ClusterPlatformBootstrapService> clusterBootstrap;

    public AutomationOwnerBackfill(
            JdbcTemplate jdbcTemplate,
            ObjectManager objectManager,
            SystemObjectStructureService structureService,
            BindingRulesService bindingRulesService,
            AuthorPrincipalResolver resolver,
            ObjectProvider<ClusterPlatformBootstrapService> clusterBootstrap
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectManager = objectManager;
        this.structureService = structureService;
        this.bindingRulesService = bindingRulesService;
        this.resolver = resolver;
        this.clusterBootstrap = clusterBootstrap;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(ObjectTreeReadyOrder.OBJECT_TREE_READY_ORDER - 1)
    public void backfillOnce() {
        if (!resolver.isRbacEnforced() || !isPending()) {
            return;
        }
        ClusterPlatformBootstrapService cluster = clusterBootstrap.getIfAvailable();
        if (cluster == null) {
            runBackfill(() -> true);
        } else {
            cluster.runOwnerBackfill(this::runBackfill);
        }
    }

    private void runBackfill(BooleanSupplier leaseHeld) {
        Result result = ObjectTreeTenantContext.callUnscoped(() -> backfill(leaseHeld));
        if (result.deferred()) {
            log.warn("V104 owner backfill lost its cluster lease after {} objects and {} binding rules; pass deferred,"
                            + " the task stays pending and is retried on the next start.",
                    result.objects(), result.rules());
        } else if (result.failures() > 0) {
            log.error("V104 owner backfill failed on {} objects; the task stays pending and is retried on the next"
                            + " start. Owner-less automations on those objects run with no roles until then.",
                    result.failures());
        } else {
            jdbcTemplate.update("DELETE FROM platform_upgrade_tasks WHERE task_id = ?", TASK_ID);
        }
        if (result.total() > 0) {
            log.warn("V104 owner backfill assigned owners to {} automation objects and {} binding rules"
                            + " (owner -> count: {}). Review them: each now runs with its owner's live roles.",
                    result.objects(), result.rules(), result.byOwner());
        }
    }

    boolean isPending() {
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM platform_upgrade_tasks WHERE task_id = ?",
                    Integer.class,
                    TASK_ID
            );
            return count != null && count > 0;
        } catch (DataAccessException ex) {
            return false;
        }
    }

    Result backfill() {
        return backfill(() -> true);
    }

    Result backfill(BooleanSupplier leaseHeld) {
        int objects = 0;
        int rules = 0;
        int failures = 0;
        boolean deferred = false;
        TreeMap<String, Integer> byOwner = new TreeMap<>();
        List<PlatformObject> nodes = List.copyOf(objectManager.tree().all());
        for (PlatformObject node : nodes) {
            if (!leaseHeld.getAsBoolean()) {
                deferred = true;
                break;
            }
            String path = node.path();
            if (path == null) {
                continue;
            }
            String owner = legacyOwner(node);
            try {
                if (node.type() != null && OWNED_TYPES.contains(node.type())
                        && structureService.assignOwnerIfBlank(path, owner)) {
                    objects++;
                    byOwner.merge(owner, 1, Integer::sum);
                    log.debug("V104 owner backfill: {} -> {}", path, owner);
                }
                int assigned = bindingRulesService.assignMissingAuthors(path, owner);
                if (assigned > 0) {
                    rules += assigned;
                    byOwner.merge(owner, assigned, Integer::sum);
                    log.debug("V104 owner backfill: {} binding rules on {} -> {}", assigned, path, owner);
                }
            } catch (RuntimeException ex) {
                failures++;
                log.warn("V104 owner backfill failed on {}: {}", path, ex.getMessage());
            }
        }
        return new Result(objects, rules, failures, deferred, byOwner);
    }

    private String legacyOwner(PlatformObject node) {
        return resolver.enabledUsername(node.lastChangedBy()).orElse(AuthorInvocationScope.SYSTEM_OWNER);
    }

    record Result(int objects, int rules, int failures, boolean deferred, TreeMap<String, Integer> byOwner) {
        int total() {
            return objects + rules;
        }
    }
}
