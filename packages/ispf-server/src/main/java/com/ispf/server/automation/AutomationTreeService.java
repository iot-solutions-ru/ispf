package com.ispf.server.automation;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.EventLevel;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.alert.AlertRule;
import com.ispf.server.alert.AlertRuleRuntimeFlusher;
import com.ispf.server.alert.AlertRuleRuntimeState;
import com.ispf.server.alert.AlertRuleRuntimeStore;
import com.ispf.server.correlator.CorrelatorActionType;
import com.ispf.server.correlator.CorrelatorPatternType;
import com.ispf.server.correlator.EventCorrelator;
import com.ispf.server.persistence.AlertRuleRepository;
import com.ispf.server.correlator.CorrelatorWindowStore;
import com.ispf.server.persistence.EventCorrelatorRepository;
import com.ispf.server.persistence.entity.AlertRuleEntity;
import com.ispf.server.persistence.entity.EventCorrelatorEntity;
import com.ispf.server.security.AuthorPrincipalResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class AutomationTreeService {

    public static final String ALERT_RULES_ROOT = "root.platform.alert-rules";
    public static final String CORRELATORS_ROOT = "root.platform.correlators";

    /** Payload schema for events published from ALERT rule nodes. */
    public static final DataSchema ALERT_FIRE_PAYLOAD_SCHEMA = DataSchema.builder("alertFirePayload")
            .field("targetObjectPath", FieldType.STRING)
            .field("watchVariable", FieldType.STRING)
            .field("alertRulePath", FieldType.STRING)
            .field("value", FieldType.STRING)
            .field("message", FieldType.STRING)
            .field("alertPriority", FieldType.STRING)
            .build();

    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final DataSchema BOOLEAN_VALUE = DataSchema.builder("booleanValue")
            .field("value", FieldType.BOOLEAN)
            .build();
    private static final DataSchema INTEGER_VALUE = DataSchema.builder("integerValue")
            .field("value", FieldType.INTEGER)
            .build();

    final ObjectManager objectManager;
    private final SystemObjectStructureService structureService;
    private final AlertRuleRepository legacyAlertRuleRepository;
    private final EventCorrelatorRepository legacyCorrelatorRepository;
    final CorrelatorWindowStore correlatorWindowStore;
    final AutomationRuleIndex ruleIndex;
    final AutomationIndexRefresh indexRefresh;
    private final AlertRuleRuntimeStore alertRuleRuntimeStore;
    private final AlertRuleRuntimeFlusher alertRuleRuntimeFlusher;
    private final AutomationCorrelatorCatalog correlators;
    ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver;

    public AutomationTreeService(
            ObjectManager objectManager,
            SystemObjectStructureService structureService,
            AlertRuleRepository legacyAlertRuleRepository,
            EventCorrelatorRepository legacyCorrelatorRepository,
            CorrelatorWindowStore correlatorWindowStore,
            AutomationRuleIndex ruleIndex,
            AutomationIndexRefresh indexRefresh,
            AlertRuleRuntimeStore alertRuleRuntimeStore,
            AlertRuleRuntimeFlusher alertRuleRuntimeFlusher
    ) {
        this.objectManager = objectManager;
        this.structureService = structureService;
        this.legacyAlertRuleRepository = legacyAlertRuleRepository;
        this.legacyCorrelatorRepository = legacyCorrelatorRepository;
        this.correlatorWindowStore = correlatorWindowStore;
        this.ruleIndex = ruleIndex;
        this.indexRefresh = indexRefresh;
        this.alertRuleRuntimeStore = alertRuleRuntimeStore;
        this.alertRuleRuntimeFlusher = alertRuleRuntimeFlusher;
        this.correlators = new AutomationCorrelatorCatalog(this);
    }

    @Autowired(required = false)
    void setAuthorPrincipalResolver(ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver) {
        this.authorPrincipalResolver = authorPrincipalResolver;
    }

    @Transactional
    public void ensurePlatformFolders() {
        ensurePlatformFoldersInternal();
    }

    private void ensurePlatformFoldersInternal() {
        ensureNode(ALERT_RULES_ROOT, ObjectType.ALERT_RULES, "Alert Rules", "CEL rules that publish events on variable changes");
        ensureNode(CORRELATORS_ROOT, ObjectType.CORRELATORS, "Correlators", "Event patterns that trigger workflows");
    }

    @Transactional
    public void ensureAlertRuleStructure(String path) {
        ensureAlertRuleStructureInternal(path);
    }

    private void ensureAlertRuleStructureInternal(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.ALERT) {
            throw new IllegalArgumentException("Not an alert rule object: " + path);
        }
        structureService.ensureAlertRuleStructure(path);
    }

    @Transactional
    public void ensureCorrelatorStructure(String path) {
        ensureCorrelatorStructureInternal(path);
    }

    void ensureCorrelatorStructureInternal(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.CORRELATOR) {
            throw new IllegalArgumentException("Not a correlator object: " + path);
        }
        structureService.ensureCorrelatorStructure(path);
    }

    @Transactional
    public void migrateLegacyTables() {
        ensurePlatformFoldersInternal();
        Map<String, String> correlatorIdMap = new HashMap<>();
        for (AlertRuleEntity entity : legacyAlertRuleRepository.findAll()) {
            String path = rulePathForName(entity.getName());
            if (objectManager.tree().findByPath(path).isEmpty()) {
                createAlertRuleNode(path, entity.getName(), entity.getObjectPath(), entity.getWatchVariable(),
                        entity.getConditionExpr(), entity.getEventName(), entity.getPayloadVariable(),
                        entity.isEnabled(), entity.isEdgeTrigger(), 0, false, "HIGH", false,
                        entity.getLastConditionMet(), null, null, null,
                        null, null, null, null, null);
            }
        }
        legacyAlertRuleRepository.deleteAll();

        for (EventCorrelatorEntity entity : legacyCorrelatorRepository.findAll()) {
            String path = correlatorPathForName(entity.getName());
            correlatorIdMap.put(entity.getId(), path);
            if (objectManager.tree().findByPath(path).isEmpty()) {
                correlators.createCorrelatorNode(path, entity.getName(), entity.getObjectPath(),
                        CorrelatorPatternType.valueOf(entity.getPatternType()),
                        entity.getEventName(), entity.getSecondEventName(),
                        entity.getWindowSeconds(), entity.getMinOccurrences(), entity.getCooldownSeconds(),
                        0,
                        CorrelatorActionType.valueOf(entity.getActionType()), entity.getActionTarget(),
                        "",
                        entity.isEnabled(), entity.getLastTriggeredAt());
            }
        }
        for (Map.Entry<String, String> entry : correlatorIdMap.entrySet()) {
            correlatorWindowStore.remapCorrelatorId(entry.getKey(), entry.getValue());
        }
        legacyCorrelatorRepository.deleteAll();
        indexRefresh.scheduleFullRebuild();
    }

    public List<AlertRule> listAlertRules() {
        List<AlertRule> rules = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        collectAlertRules(objectManager.tree().childrenOf(ALERT_RULES_ROOT), rules, seen);
        List<PlatformObject> typed = new ArrayList<>(objectManager.tree().findByTypes(Set.of(ObjectType.ALERT)));
        typed.sort(Comparator.comparing(PlatformObject::path));
        for (PlatformObject node : typed) {
            if (seen.add(node.path())) {
                rules.add(toAlertRule(node));
            }
        }
        return rules;
    }

    private void collectAlertRules(List<PlatformObject> nodes, List<AlertRule> rules, Set<String> seen) {
        for (PlatformObject node : nodes) {
            if (node.type() == ObjectType.ALERT) {
                if (seen.add(node.path())) {
                    rules.add(toAlertRule(node));
                }
            } else {
                collectAlertRules(objectManager.tree().childrenOf(node.path()), rules, seen);
            }
        }
    }

    public List<AlertRule> findEnabledAlertRules(String targetObjectPath, String watchVariable) {
        return ruleIndex.findAlertRules(targetObjectPath, watchVariable);
    }

    @Transactional(readOnly = true)
    public AlertRule getAlertRule(String path) {
        return toAlertRule(requireAlertRule(path));
    }

    @Transactional
    public AlertRule createAlertRule(
            String name,
            String targetObjectPath,
            String watchVariable,
            String conditionExpr,
            String eventName,
            String payloadVariable,
            boolean enabled,
            boolean edgeTrigger,
            int delaySeconds,
            boolean sustainWhileTrue,
            String priority,
            boolean ackRequired,
            String notificationWebhookUrl,
            String notificationEmailTarget,
            String anomalyModelId
    ) {
        return createAlertRule(
                name,
                targetObjectPath,
                watchVariable,
                conditionExpr,
                eventName,
                payloadVariable,
                enabled,
                edgeTrigger,
                delaySeconds,
                sustainWhileTrue,
                priority,
                ackRequired,
                notificationWebhookUrl,
                notificationEmailTarget,
                anomalyModelId,
                null,
                null,
                null,
                null,
                null
        );
    }

    @Transactional
    public AlertRule createAlertRule(
            String name,
            String targetObjectPath,
            String watchVariable,
            String conditionExpr,
            String eventName,
            String payloadVariable,
            boolean enabled,
            boolean edgeTrigger,
            int delaySeconds,
            boolean sustainWhileTrue,
            String priority,
            boolean ackRequired,
            String notificationWebhookUrl,
            String notificationEmailTarget,
            String anomalyModelId,
            String deactivateExpr,
            Integer deactivateDelaySeconds,
            Integer pollIntervalMs,
            String triggerMessage,
            String clearEventName
    ) {
        String path = uniqueRulePath(name);
        String canonicalPath = createAlertRuleNode(path, name, targetObjectPath, watchVariable, conditionExpr,
                eventName, payloadVariable, enabled, edgeTrigger, delaySeconds, sustainWhileTrue, priority,
                ackRequired, null, notificationWebhookUrl, notificationEmailTarget, anomalyModelId,
                deactivateExpr, deactivateDelaySeconds, pollIntervalMs, triggerMessage, clearEventName);
        AlertRule rule = getAlertRule(canonicalPath);
        indexRefresh.afterAlertRuleCreated(rule);
        return rule;
    }

    @Transactional
    public AlertRule updateAlertRule(String path, String name, String targetObjectPath, String watchVariable,
            String conditionExpr, String eventName, String payloadVariable, Boolean enabled, Boolean edgeTrigger,
            Integer delaySeconds, Boolean sustainWhileTrue, String priority, Boolean ackRequired,
            Integer rateLimitSeconds,
            String notificationWebhookUrl, String notificationEmailTarget, String anomalyModelId) {
        return updateAlertRule(
                path,
                name,
                targetObjectPath,
                watchVariable,
                conditionExpr,
                eventName,
                payloadVariable,
                enabled,
                edgeTrigger,
                delaySeconds,
                sustainWhileTrue,
                priority,
                ackRequired,
                rateLimitSeconds,
                notificationWebhookUrl,
                notificationEmailTarget,
                anomalyModelId,
                null,
                null,
                null,
                null,
                null
        );
    }

    @Transactional
    public AlertRule updateAlertRule(String path, String name, String targetObjectPath, String watchVariable,
            String conditionExpr, String eventName, String payloadVariable, Boolean enabled, Boolean edgeTrigger,
            Integer delaySeconds, Boolean sustainWhileTrue, String priority, Boolean ackRequired,
            Integer rateLimitSeconds,
            String notificationWebhookUrl, String notificationEmailTarget, String anomalyModelId,
            String deactivateExpr, Integer deactivateDelaySeconds, Integer pollIntervalMs,
            String triggerMessage, String clearEventName) {
        PlatformObject node = requireAlertRule(path);
        String canonicalPath = node.path() != null ? node.path() : path;
        AlertRule previous = toAlertRule(node);
        if (name != null && !name.isBlank()) {
            objectManager.updateInfo(canonicalPath, name, node.description());
        }
        if (targetObjectPath != null) {
            setString(canonicalPath, "targetObjectPath", targetObjectPath);
        }
        if (watchVariable != null) {
            setString(canonicalPath, "watchVariable", watchVariable);
        }
        if (conditionExpr != null) {
            setString(canonicalPath, "conditionExpr", conditionExpr);
        }
        if (eventName != null) {
            setString(canonicalPath, "eventName", eventName);
        }
        if (payloadVariable != null) {
            setString(canonicalPath, "payloadVariable", payloadVariable);
        }
        if (enabled != null) {
            setBoolean(canonicalPath, "enabled", enabled);
        }
        if (edgeTrigger != null) {
            setBoolean(canonicalPath, "edgeTrigger", edgeTrigger);
        }
        if (delaySeconds != null) {
            setInteger(canonicalPath, "delaySeconds", delaySeconds);
        }
        if (sustainWhileTrue != null) {
            setBoolean(canonicalPath, "sustainWhileTrue", sustainWhileTrue);
        }
        if (priority != null) {
            setString(canonicalPath, "priority", priority);
        }
        if (ackRequired != null) {
            setBoolean(canonicalPath, "ackRequired", ackRequired);
        }
        if (rateLimitSeconds != null) {
            setInteger(canonicalPath, "rateLimitSeconds", rateLimitSeconds);
        }
        if (notificationWebhookUrl != null) {
            setRuntimeString(canonicalPath, "notificationWebhookUrl", notificationWebhookUrl);
        }
        if (notificationEmailTarget != null) {
            setRuntimeString(canonicalPath, "notificationEmailTarget", notificationEmailTarget);
        }
        if (anomalyModelId != null) {
            setString(canonicalPath, "anomalyModelId", anomalyModelId);
        }
        if (deactivateExpr != null) {
            setString(canonicalPath, "deactivateExpr", deactivateExpr);
        }
        if (deactivateDelaySeconds != null) {
            setInteger(canonicalPath, "deactivateDelaySeconds", deactivateDelaySeconds);
        }
        if (pollIntervalMs != null) {
            setInteger(canonicalPath, "pollIntervalMs", pollIntervalMs);
        }
        if (triggerMessage != null) {
            setString(canonicalPath, "triggerMessage", triggerMessage);
        }
        if (clearEventName != null) {
            setString(canonicalPath, "clearEventName", clearEventName);
        }
        objectManager.persistNodeTree(canonicalPath);
        AlertRule rule = getAlertRule(canonicalPath);
        ensureAlertRuleEvents(canonicalPath, rule.eventName(), rule.clearEventName());
        indexRefresh.afterAlertRuleUpdated(previous, rule);
        return getAlertRule(canonicalPath);
    }

    public void setAlertRuleConditionTrueSince(String path, Instant conditionTrueSince) {
        alertRuleRuntimeStore.setConditionTrueSince(path, conditionTrueSince);
    }

    public void clearAlertRuleConditionTrueSince(String path) {
        alertRuleRuntimeStore.clearConditionTrueSince(path);
    }

    public void setAlertRuleLastFiredAt(String path, Instant lastFiredAt) {
        alertRuleRuntimeStore.setLastFiredAt(path, lastFiredAt);
    }

    /** Delivery failure of this firing. Empty string clears a previous error after a successful send. */
    @Transactional
    public void setAlertRuleLastNotificationError(String path, String error) {
        setRuntimeString(path, "lastNotificationError", error != null ? error : "");
        objectManager.persistNodeTree(path);
    }

    public void setAlertRuleLastConditionMet(String path, boolean lastConditionMet) {
        alertRuleRuntimeStore.setLastConditionMet(path, lastConditionMet);
    }

    /** Soft-disable orphan / broken alert rules without a full update payload. */
    @Transactional
    public void setAlertRuleEnabled(String path, boolean enabled) {
        setBoolean(path, "enabled", enabled);
    }

    public void resetAlertRuleRuntimeState(String path) {
        alertRuleRuntimeStore.reset(path);
        alertRuleRuntimeFlusher.flushNow(path);
    }

    public Double getAlertRuleLastWatchValue(String path) {
        PlatformObject node = objectManager.require(path);
        return alertRuleRuntimeStore.getLastWatchValue(path, node);
    }

    public void setAlertRuleLastWatchValue(String path, Double value) {
        alertRuleRuntimeStore.setLastWatchValue(path, value);
    }

    public void setAlertRuleLatchedActive(String path, boolean latchedActive) {
        alertRuleRuntimeStore.setLatchedActive(path, latchedActive);
    }

    public void setAlertRuleDeactivateTrueSince(String path, Instant deactivateTrueSince) {
        alertRuleRuntimeStore.setDeactivateTrueSince(path, deactivateTrueSince);
    }

    public void clearAlertRuleDeactivateTrueSince(String path) {
        alertRuleRuntimeStore.clearDeactivateTrueSince(path);
    }

    public List<AlertRule> listEnabledPeriodicAlertRules() {
        return listAlertRules().stream()
                .filter(AlertRule::enabled)
                .filter(rule -> rule.pollIntervalMs() > 0)
                .toList();
    }

    public List<EventCorrelator> listCorrelators() {
        return correlators.listCorrelators();
    }

    @Transactional(readOnly = true)
    public EventCorrelator getCorrelator(String path) {
        return correlators.getCorrelator(path);
    }

    public List<EventCorrelator> findEnabledCorrelatorsForEvent(String eventName) {
        return correlators.findEnabledCorrelatorsForEvent(eventName);
    }

    @Transactional
    public EventCorrelator createCorrelator(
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
        return correlators.createCorrelator(
                name,
                targetObjectPath,
                patternType,
                eventName,
                secondEventName,
                windowSeconds,
                minOccurrences,
                cooldownSeconds,
                sequenceGapSeconds,
                actionType,
                actionTarget,
                payloadFilterExpr,
                enabled
        );
    }

    @Transactional
    public EventCorrelator updateCorrelator(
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
        return correlators.updateCorrelator(
                path,
                name,
                targetObjectPath,
                patternType,
                eventName,
                secondEventName,
                windowSeconds,
                minOccurrences,
                cooldownSeconds,
                sequenceGapSeconds,
                actionType,
                actionTarget,
                payloadFilterExpr,
                enabled
        );
    }

    @Transactional
    public void setCorrelatorLastTriggeredAt(String path, Instant triggeredAt) {
        correlators.setCorrelatorLastTriggeredAt(path, triggeredAt);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void setCorrelatorLastActionError(String path, String message) {
        correlators.setCorrelatorLastActionError(path, message);
    }

    @Transactional
    public void deleteAlertRule(String path) {
        AlertRule rule = getAlertRule(path);
        alertRuleRuntimeStore.remove(rule.id());
        objectManager.delete(rule.id());
        indexRefresh.afterAlertRuleDeleted(rule);
    }

    @Transactional
    public void deleteCorrelator(String path) {
        correlators.deleteCorrelator(path);
    }

    @Transactional
    public void ensureDemoAlertRule() {
        String path = rulePathForName("Temperature threshold exceeded");
        if (objectManager.tree().findByPath(path).isPresent()) {
            return;
        }
        createAlertRule(
                "Temperature threshold exceeded",
                "root.platform.devices.demo-sensor-01",
                "alarmActive",
                "self.alarmActive[\"value\"] == true",
                "thresholdExceeded",
                "temperature",
                true,
                true,
                0,
                false,
                "HIGH",
                false,
                null,
                null,
                null
        );
    }

    @Transactional
    public void ensureDemoCorrelators() {
        correlators.ensureDemoCorrelators();
    }

    @Transactional
    public void ensureEscalationCorrelator() {
        correlators.ensureEscalationCorrelator();
    }

    private String createAlertRuleNode(
            String path,
            String displayName,
            String targetObjectPath,
            String watchVariable,
            String conditionExpr,
            String eventName,
        String payloadVariable,
        boolean enabled,
        boolean edgeTrigger,
        int delaySeconds,
        boolean sustainWhileTrue,
        String priority,
        boolean ackRequired,
        Boolean lastConditionMet,
        String notificationWebhookUrl,
        String notificationEmailTarget,
        String anomalyModelId,
        String deactivateExpr,
        Integer deactivateDelaySeconds,
        Integer pollIntervalMs,
        String triggerMessage,
        String clearEventName
    ) {
        ensureParent(path);
        String name = leafName(path);
        PlatformObject created = objectManager.create(parentPath(path), name, ObjectType.ALERT, displayName,
                "CEL alert rule", "alert-rule-v1");
        String canonicalPath = created.path() != null ? created.path() : path;
        ensureAlertRuleStructureInternal(canonicalPath);
        setString(canonicalPath, "targetObjectPath", targetObjectPath);
        setString(canonicalPath, "watchVariable", watchVariable);
        setString(canonicalPath, "conditionExpr", conditionExpr);
        setString(canonicalPath, "eventName", eventName);
        setString(canonicalPath, "payloadVariable", payloadVariable != null ? payloadVariable : "");
        setBoolean(canonicalPath, "enabled", enabled);
        setBoolean(canonicalPath, "edgeTrigger", edgeTrigger);
        setInteger(canonicalPath, "delaySeconds", delaySeconds);
        setBoolean(canonicalPath, "sustainWhileTrue", sustainWhileTrue);
        setString(canonicalPath, "priority", priority != null && !priority.isBlank() ? priority : "HIGH");
        setBoolean(canonicalPath, "ackRequired", ackRequired);
        if (notificationWebhookUrl != null) {
            setRuntimeString(canonicalPath, "notificationWebhookUrl", notificationWebhookUrl);
        }
        if (notificationEmailTarget != null) {
            setRuntimeString(canonicalPath, "notificationEmailTarget", notificationEmailTarget);
        }
        setString(canonicalPath, "anomalyModelId", anomalyModelId != null ? anomalyModelId : "");
        setString(canonicalPath, "deactivateExpr", deactivateExpr != null ? deactivateExpr : "");
        setInteger(canonicalPath, "deactivateDelaySeconds", deactivateDelaySeconds != null ? deactivateDelaySeconds : 0);
        setInteger(canonicalPath, "pollIntervalMs", pollIntervalMs != null ? pollIntervalMs : 0);
        setString(canonicalPath, "triggerMessage", triggerMessage != null ? triggerMessage : "");
        setString(canonicalPath, "clearEventName", clearEventName != null ? clearEventName : "");
        objectManager.persistNodeTree(canonicalPath);
        if (lastConditionMet != null) {
            alertRuleRuntimeStore.setLastConditionMet(canonicalPath, lastConditionMet);
            alertRuleRuntimeFlusher.flushNow(canonicalPath);
        }
        ensureAlertRuleEvents(canonicalPath, eventName, clearEventName);
        return canonicalPath;
    }

    /**
     * Ensure raise/clear event descriptors exist on the ALERT rule node (not on the target device).
     */
    @Transactional
    public void ensureAlertRuleEvents(String alertPath, String eventName, String clearEventName) {
        PlatformObject alert = requireAlertRule(alertPath);
        String canonicalPath = alert.path() != null ? alert.path() : alertPath;
        if (eventName != null && !eventName.isBlank() && !alert.events().containsKey(eventName)) {
            objectManager.upsertEvent(
                    canonicalPath,
                    new EventDescriptor(
                            eventName,
                            "Alert raise event",
                            ALERT_FIRE_PAYLOAD_SCHEMA,
                            EventLevel.ERROR
                    )
            );
            alert = objectManager.require(canonicalPath);
        }
        if (clearEventName != null && !clearEventName.isBlank() && !alert.events().containsKey(clearEventName)) {
            objectManager.upsertEvent(
                    canonicalPath,
                    new EventDescriptor(
                            clearEventName,
                            "Alert clear event",
                            ALERT_FIRE_PAYLOAD_SCHEMA,
                            EventLevel.WARNING
                    )
            );
        }
    }

    private AlertRule toAlertRule(PlatformObject node) {
        Instant createdAt = node.createdAt() != null ? node.createdAt() : Instant.now();
        AlertRuleRuntimeState runtime = alertRuleRuntimeStore.snapshot(node.path(), node);
        return new AlertRule(
                node.path(),
                node.displayName(),
                readString(node, "targetObjectPath").orElse(""),
                readString(node, "watchVariable").orElse(""),
                readString(node, "conditionExpr").orElse(""),
                readString(node, "eventName").orElse(""),
                blankToNull(readString(node, "payloadVariable").orElse(null)),
                readBoolean(node, "enabled").orElse(true),
                readBoolean(node, "edgeTrigger").orElse(true),
                readInteger(node, "delaySeconds").orElse(0),
                readBoolean(node, "sustainWhileTrue").orElse(false),
                readInteger(node, "rateLimitSeconds").orElse(0),
                readString(node, "priority").orElse("HIGH"),
                readBoolean(node, "ackRequired").orElse(false),
                readString(node, "deactivateExpr").orElse(""),
                readInteger(node, "deactivateDelaySeconds").orElse(0),
                readInteger(node, "pollIntervalMs").orElse(0),
                blankToNull(readString(node, "triggerMessage").orElse(null)),
                blankToNull(readString(node, "clearEventName").orElse(null)),
                runtime.lastConditionMet(),
                runtime.latchedActive(),
                runtime.conditionTrueSince(),
                runtime.deactivateTrueSince(),
                runtime.lastFiredAt(),
                createdAt,
                createdAt,
                blankToNull(readString(node, "notificationWebhookUrl").orElse(null)),
                blankToNull(readString(node, "notificationEmailTarget").orElse(null)),
                blankToNull(readString(node, "anomalyModelId").orElse(null)),
                blankToNull(readString(node, "lastNotificationError").orElse(null))
        );
    }

    private PlatformObject requireAlertRule(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.ALERT) {
            throw new IllegalArgumentException("Not an alert rule object: " + path);
        }
        return node;
    }

    private String uniqueRulePath(String name) {
        String base = rulePathForName(name);
        if (objectManager.tree().findByPath(base).isEmpty()) {
            return base;
        }
        int suffix = 2;
        while (objectManager.tree().findByPath(base + "-" + suffix).isPresent()) {
            suffix++;
        }
        return base + "-" + suffix;
    }

    public static String rulePathForName(String name) {
        return ALERT_RULES_ROOT + "." + slugify(name);
    }

    public static String correlatorPathForName(String name) {
        return CORRELATORS_ROOT + "." + slugify(name);
    }

    public static String slugify(String name) {
        if (name == null || name.isBlank()) {
            return "node";
        }
        String slug = name.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_-]+", "-")
                .replaceAll("-+", "-")
                .replaceAll("^-|-$", "");
        if (slug.isBlank()) {
            return "node";
        }
        if (Character.isDigit(slug.charAt(0))) {
            slug = "n-" + slug;
        }
        return slug;
    }

    private void ensureNode(String path, ObjectType type, String displayName, String description) {
        if (objectManager.tree().findByPath(path).isPresent()) {
            objectManager.reconcileType(path, type);
            return;
        }
        objectManager.create(parentPath(path), leafName(path), type, displayName, description, null);
    }

    void ensureParent(String path) {
        String parent = parentPath(path);
        if (parent.equals(ALERT_RULES_ROOT)) {
            ensurePlatformFoldersInternal();
        } else if (parent.equals(CORRELATORS_ROOT)) {
            ensurePlatformFoldersInternal();
        }
    }

    static String parentPath(String path) {
        int lastDot = path.lastIndexOf('.');
        return path.substring(0, lastDot);
    }

    static String leafName(String path) {
        return path.substring(path.lastIndexOf('.') + 1);
    }

    void setString(String path, String variable, String value) {
        objectManager.setVariableValue(path, variable, DataRecord.single(STRING_VALUE, Map.of("value", value != null ? value : "")));
    }

    void setBoolean(String path, String variable, boolean value) {
        objectManager.setVariableValue(path, variable, DataRecord.single(BOOLEAN_VALUE, Map.of("value", value)));
    }

    void setInteger(String path, String variable, int value) {
        objectManager.setVariableValue(path, variable, DataRecord.single(INTEGER_VALUE, Map.of("value", value)));
    }

    private void setRuntimeBoolean(String path, String variable, boolean value) {
        objectManager.setSystemVariableValue(path, variable, DataRecord.single(BOOLEAN_VALUE, Map.of("value", value)));
    }

    void setRuntimeString(String path, String variable, String value) {
        objectManager.upsertSystemVariable(
                path,
                variable,
                STRING_VALUE,
                DataRecord.single(STRING_VALUE, Map.of("value", value != null ? value : ""))
        );
    }

    static Optional<String> readString(PlatformObject node, String variable) {
        return node.getVariable(variable)
                .flatMap(v -> v.value())
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString);
    }

    static Optional<Boolean> readBoolean(PlatformObject node, String variable) {
        return node.getVariable(variable)
                .flatMap(v -> v.value())
                .map(record -> record.firstRow().get("value"))
                .map(value -> value instanceof Boolean bool ? bool : Boolean.parseBoolean(String.valueOf(value)));
    }

    static Optional<Integer> readInteger(PlatformObject node, String variable) {
        return node.getVariable(variable)
                .flatMap(v -> v.value())
                .map(record -> record.firstRow().get("value"))
                .map(value -> ((Number) value).intValue());
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
