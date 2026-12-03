package com.ispf.server.automation;

import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.correlator.CorrelatorActionType;
import com.ispf.server.correlator.CorrelatorPatternType;
import com.ispf.server.correlator.EventCorrelator;
import com.ispf.server.security.AuthorPrincipalResolver;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Correlator nodes under {@code root.platform.correlators} (both global and tenant partitions).
 * Public entry points stay on {@link AutomationTreeService} so transaction boundaries do not move.
 */
final class AutomationCorrelatorCatalog {

    private final AutomationTreeService tree;

    AutomationCorrelatorCatalog(AutomationTreeService tree) {
        this.tree = tree;
    }

    List<EventCorrelator> listCorrelators() {
        List<EventCorrelator> correlators = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (PlatformObject node : tree.objectManager.tree().childrenOf(AutomationTreeService.CORRELATORS_ROOT)) {
            if (node.type() == ObjectType.CORRELATOR && seen.add(node.path())) {
                correlators.add(toCorrelator(node));
            }
        }
        List<PlatformObject> typed = new ArrayList<>(
                tree.objectManager.tree().findByTypes(Set.of(ObjectType.CORRELATOR)));
        typed.sort(Comparator.comparing(PlatformObject::path));
        for (PlatformObject node : typed) {
            if (seen.add(node.path())) {
                correlators.add(toCorrelator(node));
            }
        }
        return correlators;
    }

    EventCorrelator getCorrelator(String path) {
        return toCorrelator(requireCorrelator(path));
    }

    List<EventCorrelator> findEnabledCorrelatorsForEvent(String eventName) {
        return tree.ruleIndex.findCorrelatorsForEvent(eventName);
    }

    EventCorrelator createCorrelator(
            String name,
            String targetObjectPath,
            CorrelatorPatternType patternType,
            String eventName,
            String secondEventName,
            int windowSeconds,
            int minOccurrences,
            int cooldownSeconds,
            int sequenceGapSeconds,
            CorrelatorActionType actionType,
            String actionTarget,
            String payloadFilterExpr,
            boolean enabled
    ) {
        String path = uniqueCorrelatorPath(name);
        String canonicalPath = createCorrelatorNode(path, name, targetObjectPath, patternType, eventName,
                secondEventName, windowSeconds, minOccurrences, cooldownSeconds, sequenceGapSeconds,
                actionType, actionTarget, payloadFilterExpr, enabled, null);
        EventCorrelator correlator = getCorrelator(canonicalPath);
        tree.indexRefresh.afterCorrelatorCreated(correlator);
        return correlator;
    }

    EventCorrelator updateCorrelator(
            String path,
            String name,
            String targetObjectPath,
            CorrelatorPatternType patternType,
            String eventName,
            String secondEventName,
            Integer windowSeconds,
            Integer minOccurrences,
            Integer cooldownSeconds,
            Integer sequenceGapSeconds,
            CorrelatorActionType actionType,
            String actionTarget,
            String payloadFilterExpr,
            Boolean enabled
    ) {
        PlatformObject node = requireCorrelator(path);
        String canonicalPath = node.path() != null ? node.path() : path;
        EventCorrelator previous = toCorrelator(node);
        AuthorPrincipalResolver resolver = tree.authorPrincipalResolver != null
                ? tree.authorPrincipalResolver.getIfAvailable()
                : null;
        if (resolver != null) {
            resolver.requireCanModifyOwned(previous.owner(), "correlator", canonicalPath);
        }
        if (name != null && !name.isBlank()) {
            tree.objectManager.updateInfo(canonicalPath, name, node.description());
        }
        if (targetObjectPath != null) {
            tree.setString(canonicalPath, "targetObjectPath", targetObjectPath);
        }
        if (patternType != null) {
            tree.setString(canonicalPath, "patternType", patternType.name());
        }
        if (eventName != null) {
            tree.setString(canonicalPath, "eventName", eventName);
        }
        if (secondEventName != null) {
            tree.setString(canonicalPath, "secondEventName", secondEventName);
        }
        if (windowSeconds != null) {
            tree.setInteger(canonicalPath, "windowSeconds", windowSeconds);
        }
        if (minOccurrences != null) {
            tree.setInteger(canonicalPath, "minOccurrences", minOccurrences);
        }
        if (cooldownSeconds != null) {
            tree.setInteger(canonicalPath, "cooldownSeconds", cooldownSeconds);
        }
        if (sequenceGapSeconds != null) {
            tree.setInteger(canonicalPath, "sequenceGapSeconds", sequenceGapSeconds);
        }
        if (actionType != null) {
            tree.setString(canonicalPath, "actionType", actionType.name());
        }
        if (actionTarget != null) {
            tree.setString(canonicalPath, "actionTarget", actionTarget);
        }
        if (payloadFilterExpr != null) {
            tree.setString(canonicalPath, "payloadFilterExpr", payloadFilterExpr);
        }
        if (enabled != null) {
            tree.setBoolean(canonicalPath, "enabled", enabled);
        }
        if (resolver != null) {
            String caller = resolver.currentAuthorName();
            if (caller != null && !caller.isBlank()) {
                tree.ensureCorrelatorStructureInternal(canonicalPath);
                tree.setRuntimeString(canonicalPath, "owner", caller);
            }
        }
        tree.objectManager.persistNodeTree(canonicalPath);
        EventCorrelator correlator = getCorrelator(canonicalPath);
        tree.indexRefresh.afterCorrelatorUpdated(previous, correlator);
        return correlator;
    }

    void setCorrelatorLastTriggeredAt(String path, Instant triggeredAt) {
        tree.setRuntimeString(path, "lastTriggeredAt", triggeredAt != null ? triggeredAt.toString() : "");
        tree.objectManager.persistNodeTree(path);
    }

    void setCorrelatorLastActionError(String path, String message) {
        tree.setRuntimeString(path, "lastActionError", message == null ? "" : message);
        tree.objectManager.persistNodeTree(path);
    }

    void deleteCorrelator(String path) {
        EventCorrelator correlator = getCorrelator(path);
        AuthorPrincipalResolver resolver = tree.authorPrincipalResolver != null
                ? tree.authorPrincipalResolver.getIfAvailable()
                : null;
        if (resolver != null) {
            resolver.requireCanModifyOwned(correlator.owner(), "correlator", correlator.id());
        }
        tree.correlatorWindowStore.clearCorrelator(correlator.id());
        tree.objectManager.delete(correlator.id());
        tree.indexRefresh.afterCorrelatorDeleted(correlator);
    }

    void ensureDemoCorrelators() {
        ensureEscalationCorrelator();
        if (tree.objectManager.tree().findByPath(
                AutomationTreeService.correlatorPathForName("Alarm handler on threshold event")).isPresent()) {
            return;
        }
        createCorrelator(
                "Alarm handler on threshold event",
                "root.platform.devices.demo-sensor-01",
                CorrelatorPatternType.COUNT,
                "thresholdExceeded",
                null,
                0,
                1,
                120,
                0,
                CorrelatorActionType.RUN_WORKFLOW,
                "root.platform.workflows.demo-alarm-handler",
                "",
                true
        );
        createCorrelator(
                "Threshold then alarm active (sequence demo)",
                "root.platform.devices.demo-sensor-01",
                CorrelatorPatternType.SEQUENCE,
                "thresholdExceeded",
                "alarmActive",
                300,
                1,
                120,
                0,
                CorrelatorActionType.RUN_WORKFLOW,
                "root.platform.workflows.demo-alarm-handler",
                "",
                false
        );
    }

    void ensureEscalationCorrelator() {
        String path = AutomationTreeService.correlatorPathForName("Recurring threshold escalation");
        if (tree.objectManager.tree().findByPath(path).isPresent()) {
            return;
        }
        createCorrelator(
                "Recurring threshold escalation",
                "root.platform.devices.demo-sensor-01",
                CorrelatorPatternType.COUNT,
                "thresholdExceeded",
                null,
                300,
                3,
                120,
                0,
                CorrelatorActionType.RUN_WORKFLOW,
                "root.platform.workflows.demo-alarm-handler",
                "",
                true
        );
    }

    String createCorrelatorNode(
            String path,
            String displayName,
            String targetObjectPath,
            CorrelatorPatternType patternType,
            String eventName,
            String secondEventName,
            int windowSeconds,
            int minOccurrences,
            int cooldownSeconds,
            int sequenceGapSeconds,
            CorrelatorActionType actionType,
            String actionTarget,
            String payloadFilterExpr,
            boolean enabled,
            Instant lastTriggeredAt
    ) {
        tree.ensureParent(path);
        String name = AutomationTreeService.leafName(path);
        PlatformObject created = tree.objectManager.create(AutomationTreeService.parentPath(path), name,
                ObjectType.CORRELATOR, displayName, "Event correlator", "correlator-v1");
        String canonicalPath = created.path() != null ? created.path() : path;
        tree.ensureCorrelatorStructureInternal(canonicalPath);
        tree.setString(canonicalPath, "targetObjectPath", targetObjectPath != null ? targetObjectPath : "");
        tree.setString(canonicalPath, "patternType", patternType.name());
        tree.setString(canonicalPath, "eventName", eventName);
        tree.setString(canonicalPath, "secondEventName", secondEventName != null ? secondEventName : "");
        tree.setInteger(canonicalPath, "windowSeconds", windowSeconds);
        tree.setInteger(canonicalPath, "minOccurrences", minOccurrences);
        tree.setInteger(canonicalPath, "cooldownSeconds", cooldownSeconds);
        tree.setInteger(canonicalPath, "sequenceGapSeconds", sequenceGapSeconds);
        tree.setString(canonicalPath, "actionType", actionType.name());
        tree.setString(canonicalPath, "actionTarget", actionTarget);
        tree.setString(canonicalPath, "payloadFilterExpr", payloadFilterExpr != null ? payloadFilterExpr : "");
        tree.setBoolean(canonicalPath, "enabled", enabled);
        AuthorPrincipalResolver resolver = tree.authorPrincipalResolver != null
                ? tree.authorPrincipalResolver.getIfAvailable()
                : null;
        if (resolver != null) {
            String caller = resolver.currentAuthorName();
            if (caller != null && !caller.isBlank()) {
                tree.setRuntimeString(canonicalPath, "owner", caller);
            }
        }
        if (lastTriggeredAt != null) {
            tree.setRuntimeString(canonicalPath, "lastTriggeredAt", lastTriggeredAt.toString());
        }
        tree.objectManager.persistNodeTree(canonicalPath);
        return canonicalPath;
    }

    private EventCorrelator toCorrelator(PlatformObject node) {
        Instant createdAt = node.createdAt() != null ? node.createdAt() : Instant.now();
        String patternRaw = AutomationTreeService.readString(node, "patternType").orElse("COUNT");
        String actionRaw = AutomationTreeService.readString(node, "actionType").orElse("RUN_WORKFLOW");
        String lastTriggeredRaw = AutomationTreeService.readString(node, "lastTriggeredAt").orElse("");
        Instant lastTriggered = lastTriggeredRaw.isBlank() ? null : Instant.parse(lastTriggeredRaw);
        String lastActionError = AutomationTreeService.blankToNull(
                AutomationTreeService.readString(node, "lastActionError").orElse(null)
        );
        return new EventCorrelator(
                node.path(),
                node.displayName(),
                AutomationTreeService.blankToNull(AutomationTreeService.readString(node, "targetObjectPath").orElse(null)),
                CorrelatorPatternType.valueOf(patternRaw),
                AutomationTreeService.readString(node, "eventName").orElse(""),
                AutomationTreeService.blankToNull(AutomationTreeService.readString(node, "secondEventName").orElse(null)),
                AutomationTreeService.readInteger(node, "windowSeconds").orElse(0),
                AutomationTreeService.readInteger(node, "minOccurrences").orElse(1),
                AutomationTreeService.readInteger(node, "cooldownSeconds").orElse(120),
                AutomationTreeService.readInteger(node, "sequenceGapSeconds").orElse(0),
                CorrelatorActionType.valueOf(actionRaw),
                AutomationTreeService.readString(node, "actionTarget").orElse(""),
                AutomationTreeService.blankToNull(AutomationTreeService.readString(node, "payloadFilterExpr").orElse(null)),
                AutomationTreeService.readBoolean(node, "enabled").orElse(true),
                lastTriggered,
                lastActionError,
                createdAt,
                createdAt,
                AutomationTreeService.blankToNull(AutomationTreeService.readString(node, "owner").orElse(null))
        );
    }

    private PlatformObject requireCorrelator(String path) {
        PlatformObject node = tree.objectManager.require(path);
        if (node.type() != ObjectType.CORRELATOR) {
            throw new IllegalArgumentException("Not a correlator object: " + path);
        }
        return node;
    }

    private String uniqueCorrelatorPath(String name) {
        String base = AutomationTreeService.correlatorPathForName(name);
        if (tree.objectManager.tree().findByPath(base).isEmpty()) {
            return base;
        }
        int suffix = 2;
        while (tree.objectManager.tree().findByPath(base + "-" + suffix).isPresent()) {
            suffix++;
        }
        return base + "-" + suffix;
    }
}
