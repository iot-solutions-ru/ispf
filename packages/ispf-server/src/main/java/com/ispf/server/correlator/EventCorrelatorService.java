package com.ispf.server.correlator;

import com.ispf.core.object.UnknownObjectReferenceException;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.expression.ExpressionEngine;
import com.ispf.expression.ExpressionException;
import com.ispf.server.automation.AutomationTreeService;
import com.ispf.core.object.ObjectEvent;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.event.EventJournalRecord;
import com.ispf.server.event.EventJournalStore;
import com.ispf.server.event.EventService;
import com.ispf.server.event.RecentEventCache;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.persistence.entity.EventHistoryEntity;
import com.ispf.server.notification.NotificationDispatchService;
import com.ispf.server.platform.AutomationMetricsRecorder;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.security.OutboundUrlSafety;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.security.acl.VariableMemberAccessService;
import com.ispf.server.spi.WorkflowStartTrigger;
import com.ispf.server.workflow.WorkflowService;
import com.ispf.server.config.CorrelatorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class EventCorrelatorService {

    private static final Logger log = LoggerFactory.getLogger(EventCorrelatorService.class);

    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final DataSchema BOOLEAN_VALUE = DataSchema.builder("booleanValue")
            .field("value", FieldType.BOOLEAN)
            .build();
    private static final DataSchema INTEGER_VALUE = DataSchema.builder("integerValue")
            .field("value", FieldType.INTEGER)
            .build();
    private static final DataSchema DOUBLE_VALUE = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();
    private static final DataSchema REPORT_PATH_PAYLOAD = DataSchema.builder("openOperatorReportPayload")
            .field("reportPath", FieldType.STRING)
            .build();

    private final AutomationTreeService automationTreeService;
    private final CorrelatorWindowStore windowStore;
    private final EventJournalStore eventJournalStore;
    private final WorkflowService workflowService;
    private final EventService eventService;
    private final ObjectManager objectManager;
    private final ExpressionEngine expressionEngine;
    private final ObjectEntityMapper entityMapper;
    private final AutomationMetricsRecorder automationMetricsRecorder;
    private final RecentEventCache recentEventCache;
    private final NotificationDispatchService notificationDispatchService;
    private final CorrelatorProperties correlatorProperties;
    private final CorrelatorActionExecutor actionExecutor;
    private final TransactionTemplate requiresNewTx;
    private ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver;
    private ObjectProvider<VariableMemberAccessService> variableMemberAccessService;
    private ObjectProvider<ObjectAccessService> objectAccessService;

    public EventCorrelatorService(
            AutomationTreeService automationTreeService,
            CorrelatorWindowStore windowStore,
            EventJournalStore eventJournalStore,
            @Lazy WorkflowService workflowService,
            EventService eventService,
            ObjectManager objectManager,
            ExpressionEngine expressionEngine,
            ObjectEntityMapper entityMapper,
            AutomationMetricsRecorder automationMetricsRecorder,
            RecentEventCache recentEventCache,
            NotificationDispatchService notificationDispatchService,
            CorrelatorProperties correlatorProperties,
            CorrelatorActionExecutor actionExecutor,
            PlatformTransactionManager transactionManager
    ) {
        this.automationTreeService = automationTreeService;
        this.windowStore = windowStore;
        this.eventJournalStore = eventJournalStore;
        this.workflowService = workflowService;
        this.eventService = eventService;
        this.objectManager = objectManager;
        this.expressionEngine = expressionEngine;
        this.entityMapper = entityMapper;
        this.automationMetricsRecorder = automationMetricsRecorder;
        this.recentEventCache = recentEventCache;
        this.notificationDispatchService = notificationDispatchService;
        this.correlatorProperties = correlatorProperties;
        this.actionExecutor = actionExecutor;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = tx;
    }

    @Autowired(required = false)
    void setSecurityProviders(
            ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver,
            ObjectProvider<VariableMemberAccessService> variableMemberAccessService,
            ObjectProvider<ObjectAccessService> objectAccessService
    ) {
        this.authorPrincipalResolver = authorPrincipalResolver;
        this.variableMemberAccessService = variableMemberAccessService;
        this.objectAccessService = objectAccessService;
    }

    @Transactional(readOnly = true)
    public List<EventCorrelator> list() {
        return automationTreeService.listCorrelators();
    }

    @Transactional(readOnly = true)
    public EventCorrelator get(String id) {
        return automationTreeService.getCorrelator(id);
    }

    @Transactional
    public EventCorrelator create(CreateCorrelatorRequest request) {
        CorrelatorPatternType patternType = request.patternType() != null
                ? request.patternType()
                : CorrelatorPatternType.COUNT;
        String objectPath = trimToEmpty(request.objectPath());
        String eventName = trimToEmpty(request.eventName());
        String secondEventName = normalizeSecondEventName(request.secondEventName());
        validateRequest(
                patternType,
                eventName,
                secondEventName,
                request.actionType(),
                request.actionTarget(),
                request.minOccurrences(),
                request.windowSeconds(),
                request.cooldownSeconds(),
                request.sequenceGapSeconds()
        );
        validateSourceEvent(objectPath, eventName);
        validateSecondSourceEvents(objectPath, secondEventName);
        validateEmailAction(request.actionType(), request.actionTarget());
        validateSmsAction(request.actionType(), request.actionTarget());
        validateFireEventAction(objectPath, request.actionType(), request.actionTarget());
        String canonicalActionTarget = request.actionTarget();
        canonicalActionTarget = validateAndResolveOpenReportAction(request.actionType(), canonicalActionTarget);
        validateSetVariableAction(objectPath, request.actionType(), request.actionTarget());
        canonicalActionTarget = validateAndResolveWorkflowAction(request.actionType(), canonicalActionTarget);
        validatePayloadFilter(request.payloadFilterExpr());
        String canonicalObjectPath = resolveOptionalObjectPath(objectPath);
        return automationTreeService.createCorrelator(
                request.name(),
                canonicalObjectPath,
                patternType,
                eventName,
                secondEventName,
                request.windowSeconds(),
                request.minOccurrences(),
                request.cooldownSeconds(),
                request.sequenceGapSeconds(),
                request.actionType(),
                canonicalActionTarget,
                request.payloadFilterExpr(),
                request.enabled()
        );
    }

    @Transactional
    public EventCorrelator update(String id, UpdateCorrelatorRequest request) {
        EventCorrelator current = get(id);
        CorrelatorPatternType patternType = request.patternType() != null
                ? request.patternType()
                : current.patternType();
        String objectPath = request.objectPath() != null
                ? trimToEmpty(request.objectPath())
                : current.objectPath();
        if (request.objectPath() != null && !objectPath.isBlank()) {
            objectPath = objectManager.tree().findByPath(objectPath)
                    .map(PlatformObject::path)
                    .filter(java.util.Objects::nonNull)
                    .orElse(objectPath);
        }
        String eventName = request.eventName() != null
                ? trimToEmpty(request.eventName())
                : current.eventName();
        String secondEventName = request.secondEventName() != null
                ? normalizeSecondEventName(request.secondEventName())
                : current.secondEventName();
        CorrelatorActionType effectiveActionType = request.actionType() != null
                ? request.actionType()
                : current.actionType();
        String effectiveActionTarget = request.actionTarget() != null
                ? request.actionTarget()
                : current.actionTarget();
        validateRequest(
                patternType,
                eventName,
                secondEventName,
                effectiveActionType,
                effectiveActionTarget,
                request.minOccurrences() != null ? request.minOccurrences() : current.minOccurrences(),
                request.windowSeconds() != null ? request.windowSeconds() : current.windowSeconds(),
                request.cooldownSeconds() != null ? request.cooldownSeconds() : current.cooldownSeconds(),
                request.sequenceGapSeconds() != null ? request.sequenceGapSeconds() : current.sequenceGapSeconds()
        );
        // Console always resends eventName with enabled; only re-validate on a real value change.
        boolean pathOrEventsChanging =
                (request.objectPath() != null && !objectPath.equals(current.objectPath()))
                || (request.eventName() != null && !eventName.equals(current.eventName()))
                || (request.secondEventName() != null
                        && !java.util.Objects.equals(secondEventName, current.secondEventName()));
        if (pathOrEventsChanging) {
            validateSourceEvent(objectPath, eventName);
            validateSecondSourceEvents(objectPath, secondEventName);
            objectPath = resolveOptionalObjectPath(objectPath);
        }
        validateEmailAction(effectiveActionType, effectiveActionTarget);
        validateSmsAction(effectiveActionType, effectiveActionTarget);
        validateFireEventAction(objectPath, effectiveActionType, effectiveActionTarget);
        String resolvedReportTarget = validateAndResolveOpenReportAction(effectiveActionType, effectiveActionTarget);
        validateSetVariableAction(objectPath, effectiveActionType, effectiveActionTarget);
        String resolvedWorkflowTarget = validateAndResolveWorkflowAction(effectiveActionType, resolvedReportTarget);
        String updatedActionTarget = request.actionTarget() != null
                ? resolvedWorkflowTarget
                : (effectiveActionType != current.actionType()
                        && (effectiveActionType == CorrelatorActionType.OPEN_OPERATOR_REPORT
                                || effectiveActionType == CorrelatorActionType.RUN_WORKFLOW)
                        ? resolvedWorkflowTarget
                        : null);
        validatePayloadFilter(request.payloadFilterExpr() != null
                ? request.payloadFilterExpr()
                : current.payloadFilterExpr());
        return automationTreeService.updateCorrelator(
                current.id(),
                request.name(),
                request.objectPath() != null ? objectPath : null,
                request.patternType(),
                request.eventName() != null ? eventName : null,
                request.secondEventName() != null ? secondEventName : null,
                request.windowSeconds(),
                request.minOccurrences(),
                request.cooldownSeconds(),
                request.sequenceGapSeconds(),
                request.actionType(),
                updatedActionTarget,
                request.payloadFilterExpr(),
                request.enabled()
        );
    }

    @Transactional
    public void delete(String id) {
        automationTreeService.deleteCorrelator(id);
    }

    /**
     * Synchronous fan-out used by tests and by sync dispatch mode.
     * Each correlator runs in its own {@code REQUIRES_NEW} transaction.
     */
    public void processEventFired(String objectPath, String eventName) {
        processEventFired(objectPath, eventName, Instant.now());
    }

    public void processEventFired(String objectPath, String eventName, Instant occurredAt) {
        Instant eventTime = occurredAt != null ? occurredAt : Instant.now();
        LinkedHashMap<String, EventCorrelator> correlators = new LinkedHashMap<>();
        for (EventCorrelator correlator : automationTreeService.findEnabledCorrelatorsForEvent(eventName)) {
            correlators.put(correlator.id(), correlator);
        }
        for (EventCorrelator correlator : correlators.values()) {
            processOneCorrelator(correlator.id(), objectPath, eventName, eventTime);
        }
        purgeWindows(eventTime);
    }

    /**
     * Evaluate a single correlator. Safe to call from a keyed lane; siblings never share a transaction.
     */
    public void processOneCorrelator(String correlatorId, String objectPath, String eventName, Instant occurredAt) {
        Instant eventTime = occurredAt != null ? occurredAt : Instant.now();
        ObjectTreeTenantContext.runForOwnerPath(correlatorId, () -> {
            try {
                PendingAction pending = requiresNewTx.execute(status -> evaluateInNewTransaction(
                        correlatorId,
                        objectPath,
                        eventName,
                        eventTime
                ));
                if (pending != null) {
                    dispatchAction(pending);
                }
            } catch (RuntimeException e) {
                automationMetricsRecorder.recordCorrelatorError();
                log.error(
                        "Correlator {} failed for event {} on {}: {}",
                        correlatorId,
                        eventName,
                        objectPath,
                        e.getMessage(),
                        e
                );
            }
        });
    }

    public void purgeWindows(Instant eventTime) {
        Instant cutoff = (eventTime != null ? eventTime : Instant.now()).minus(1, ChronoUnit.HOURS);
        requiresNewTx.executeWithoutResult(status -> windowStore.purgeOlderThan(cutoff));
    }

    private PendingAction evaluateInNewTransaction(
            String correlatorId,
            String objectPath,
            String eventName,
            Instant eventTime
    ) {
        EventCorrelator correlator = automationTreeService.getCorrelator(correlatorId);
        if (!correlator.enabled()) {
            return null;
        }
        // Alert raises fire on the ALERT node; payload.targetObjectPath carries the watched device.
        Optional<String> actionPath = resolveCorrelatorActionPath(correlator, objectPath, eventName);
        if (actionPath.isEmpty()) {
            return null;
        }
        if (isInCooldown(correlator, eventTime)) {
            return null;
        }
        if (!passesPayloadFilter(correlator, objectPath, eventName)) {
            return null;
        }
        // Hits share the action path: an alert event lives on the ALERT node, while
        // targetObjectPath is the watched device the correlator is bound to.
        String hitPath = actionPath.get();
        boolean triggered = switch (correlator.patternType()) {
            case COUNT -> processCountPattern(correlator, hitPath, eventName, eventTime);
            case SEQUENCE -> processSequencePattern(correlator, hitPath, eventName, eventTime);
            case EVENT_CHAIN -> processEventChainPattern(correlator, hitPath, eventName, eventTime);
            case WINDOW -> processWindowPattern(correlator, hitPath, eventName, eventTime);
        };
        if (!triggered) {
            return null;
        }
        automationMetricsRecorder.recordCorrelatorTrigger();
        automationTreeService.setCorrelatorLastTriggeredAt(correlator.id(), eventTime);
        windowStore.clearCorrelator(correlator.id());
        return new PendingAction(correlator, actionPath.get());
    }

    private void dispatchAction(PendingAction pending) {
        if (isAsyncNotification(pending.correlator().actionType()) && correlatorProperties.isAsyncActions()) {
            actionExecutor.execute(() -> ObjectTreeTenantContext.runForOwnerPath(
                    pending.correlator().id(),
                    () -> executeActionAsAuthor(pending.correlator(), pending.actionPath())
            ));
            return;
        }
        executeActionAsAuthor(pending.correlator(), pending.actionPath());
    }

    private void executeActionAsAuthor(EventCorrelator correlator, String objectPath) {
        AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                ? authorPrincipalResolver.getIfAvailable()
                : null;
        if (resolver != null) {
            resolver.runAsAuthor(correlator.owner(), objectPath, () -> executeAction(correlator, objectPath));
        } else {
            executeAction(correlator, objectPath);
        }
    }

    private static boolean isAsyncNotification(CorrelatorActionType actionType) {
        return actionType == CorrelatorActionType.SEND_WEBHOOK
                || actionType == CorrelatorActionType.SEND_EMAIL
                || actionType == CorrelatorActionType.SEND_SMS;
    }

    private record PendingAction(EventCorrelator correlator, String actionPath) {
    }

    /**
     * Prefer an exact objectPath match; otherwise match alert payload {@code targetObjectPath}
     * so device-scoped correlators still react to ALERT-node raises (ADR-0039).
     */
    private Optional<String> resolveCorrelatorActionPath(
            EventCorrelator correlator,
            String eventPath,
            String eventName
    ) {
        if (!isPathVisibleInCorrelatorScope(eventPath)) {
            return Optional.empty();
        }
        if (matchesObject(correlator.objectPath(), eventPath)) {
            return Optional.of(eventPath);
        }
        return readTargetObjectPath(eventPath, eventName)
                .filter(EventCorrelatorService::isPathVisibleInCorrelatorScope)
                .filter(target -> matchesObject(correlator.objectPath(), target));
    }

    private static boolean isPathVisibleInCorrelatorScope(String path) {
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        if (scope.isUnscoped()) {
            return true;
        }
        return ObjectTreeTenantContext.isCanonicalVisible(path, scope);
    }

    private Optional<String> readTargetObjectPath(String eventPath, String eventName) {
        Optional<String> fromCache = recentEventCache.findLatest(eventPath, eventName)
                .flatMap(event -> targetObjectPathFromPayload(payloadMap(event)));
        if (fromCache.isPresent()) {
            return fromCache;
        }
        return eventJournalStore.findLatest(eventPath, eventName)
                .flatMap(record -> targetObjectPathFromPayload(payloadMap(record)));
    }

    private static Optional<String> targetObjectPathFromPayload(Map<String, Object> payload) {
        Object raw = payload.get("targetObjectPath");
        if (raw == null) {
            return Optional.empty();
        }
        String text = String.valueOf(raw).trim();
        return text.isEmpty() ? Optional.empty() : Optional.of(text);
    }

    @Transactional
    public void ensureDemoCorrelators() {
        automationTreeService.ensureDemoCorrelators();
    }

    private boolean processCountPattern(
            EventCorrelator correlator,
            String objectPath,
            String eventName,
            Instant now
    ) {
        if (!eventName.equals(correlator.eventName())) {
            return false;
        }
        recordHit(correlator.id(), objectPath, eventName, now);
        return thresholdMet(correlator, objectPath, now);
    }

    private boolean processSequencePattern(
            EventCorrelator correlator,
            String objectPath,
            String eventName,
            Instant now
    ) {
        String firstEvent = correlator.eventName();
        String secondEvent = correlator.secondEventName();
        if (secondEvent == null || secondEvent.isBlank()) {
            return false;
        }
        if (eventName.equals(firstEvent)) {
            recordHit(correlator.id(), objectPath, firstEvent, now);
            return false;
        }
        if (!eventName.equals(secondEvent)) {
            return false;
        }
        Instant since = correlator.windowSeconds() > 0
                ? now.minusSeconds(correlator.windowSeconds())
                : now.minusSeconds(1);
        var firstHit = windowStore.findFirstHitSince(
                correlator.id(),
                objectPath,
                firstEvent,
                since
        );
        if (firstHit.isEmpty()) {
            return false;
        }
        if (correlator.sequenceGapSeconds() > 0) {
            long gap = java.time.temporal.ChronoUnit.SECONDS.between(firstHit.get().occurredAt(), now);
            if (gap > correlator.sequenceGapSeconds()) {
                return false;
            }
        }
        return true;
    }

    private boolean processEventChainPattern(
            EventCorrelator correlator,
            String objectPath,
            String eventName,
            Instant now
    ) {
        List<String> chain = eventChain(correlator);
        if (chain.isEmpty() || !chain.contains(eventName)) {
            return false;
        }
        recordHit(correlator.id(), objectPath, eventName, now);
        if (!eventName.equals(chain.get(chain.size() - 1))) {
            return false;
        }
        Instant since = correlator.windowSeconds() > 0
                ? now.minusSeconds(correlator.windowSeconds())
                : now.minusSeconds(3600);
        List<CorrelatorHit> hits = windowStore.listHitsSince(
                correlator.id(),
                objectPath,
                since
        );
        return matchesEventChainWithGap(chain, hits, correlator.sequenceGapSeconds());
    }

    private boolean processWindowPattern(
            EventCorrelator correlator,
            String objectPath,
            String eventName,
            Instant now
    ) {
        List<String> requiredEvents = windowEventSet(correlator);
        if (!requiredEvents.contains(eventName)) {
            return false;
        }
        recordHit(correlator.id(), objectPath, eventName, now);
        Instant since = now.minusSeconds(correlator.windowSeconds());
        List<CorrelatorHit> hits = windowStore.listHitsSince(correlator.id(), objectPath, since);
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        for (CorrelatorHit hit : hits) {
            if (requiredEvents.contains(hit.eventName())) {
                seen.add(hit.eventName());
            }
        }
        return seen.size() >= requiredEvents.size();
    }

    private static List<String> windowEventSet(EventCorrelator correlator) {
        List<String> events = new ArrayList<>();
        if (correlator.eventName() != null && !correlator.eventName().isBlank()) {
            events.add(correlator.eventName());
        }
        if (correlator.secondEventName() != null && !correlator.secondEventName().isBlank()) {
            for (String part : correlator.secondEventName().split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isBlank() && !events.contains(trimmed)) {
                    events.add(trimmed);
                }
            }
        }
        return events;
    }

    private static List<String> eventChain(EventCorrelator correlator) {
        List<String> chain = new ArrayList<>();
        if (correlator.eventName() != null && !correlator.eventName().isBlank()) {
            chain.add(correlator.eventName());
        }
        if (correlator.secondEventName() != null && !correlator.secondEventName().isBlank()) {
            for (String part : correlator.secondEventName().split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isBlank()) {
                    chain.add(trimmed);
                }
            }
        }
        return chain;
    }

    private static boolean matchesEventChainWithGap(
            List<String> chain,
            List<CorrelatorHit> hits,
            int maxGapSeconds
    ) {
        int chainIndex = 0;
        Instant previousTime = null;
        for (CorrelatorHit hit : hits) {
            if (chainIndex >= chain.size()) {
                break;
            }
            if (!chain.get(chainIndex).equals(hit.eventName())) {
                continue;
            }
            if (previousTime != null && maxGapSeconds > 0) {
                long gap = java.time.temporal.ChronoUnit.SECONDS.between(previousTime, hit.occurredAt());
                if (gap > maxGapSeconds) {
                    chainIndex = 0;
                    previousTime = null;
                    if (chain.get(0).equals(hit.eventName())) {
                        chainIndex = 1;
                        previousTime = hit.occurredAt();
                    }
                    continue;
                }
            }
            previousTime = hit.occurredAt();
            chainIndex++;
        }
        return chainIndex >= chain.size();
    }

    private static boolean matchesEventChain(List<String> chain, List<String> observed) {
        int chainIndex = 0;
        for (String event : observed) {
            if (chainIndex < chain.size() && chain.get(chainIndex).equals(event)) {
                chainIndex++;
            }
        }
        return chainIndex >= chain.size();
    }

    private void executeAction(EventCorrelator correlator, String objectPath) {
        try {
            switch (correlator.actionType()) {
                case RUN_WORKFLOW -> {
                    requireMemberInvokeWorkflow(correlator.actionTarget());
                    workflowService.runWorkflow(
                            correlator.actionTarget(),
                            objectPath,
                            WorkflowStartTrigger.EVENT
                    );
                }
                case FIRE_EVENT -> {
                    requireMemberInvokeEvent(objectPath, correlator.actionTarget());
                    eventService.fire(objectPath, correlator.actionTarget(), (DataRecord) null);
                }
                case SET_VARIABLE -> executeSetVariable(objectPath, correlator.actionTarget());
                case OPEN_OPERATOR_REPORT -> {
                    requireMemberInvokeEvent(objectPath, "openOperatorReport");
                    eventService.fire(
                            objectPath,
                            "openOperatorReport",
                            DataRecord.single(REPORT_PATH_PAYLOAD, Map.of("reportPath", correlator.actionTarget()))
                    );
                }
                case SEND_WEBHOOK -> notificationDispatchService.sendWebhook(
                        correlator.actionTarget(),
                        notificationDispatchService.baseContext(
                                "correlator",
                                correlator.id(),
                                objectPath,
                                correlator.eventName()
                        )
                );
                case SEND_EMAIL -> notificationDispatchService.sendEmail(
                        correlator.actionTarget(),
                        notificationDispatchService.baseContext(
                                "correlator",
                                correlator.id(),
                                objectPath,
                                correlator.eventName()
                        )
                );
                case SEND_SMS -> notificationDispatchService.sendSms(
                        correlator.actionTarget(),
                        notificationDispatchService.baseContext(
                                "correlator",
                                correlator.id(),
                                objectPath,
                                correlator.eventName()
                        )
                );
            }
            automationTreeService.setCorrelatorLastActionError(correlator.id(), null);
        } catch (Exception e) {
            automationMetricsRecorder.recordCorrelatorError();
            String message = e.getMessage() == null || e.getMessage().isBlank()
                    ? e.getClass().getSimpleName()
                    : e.getMessage();
            try {
                automationTreeService.setCorrelatorLastActionError(correlator.id(), message);
            } catch (RuntimeException storeEx) {
                log.error("Could not store correlator {} action error: {}", correlator.id(), storeEx.getMessage());
            }
            log.error("Correlator {} action failed: {}", correlator.id(), message, e);
        }
    }

    private void executeSetVariable(String objectPath, String actionTarget) {
        int separator = actionTarget.indexOf('=');
        if (separator <= 0 || separator >= actionTarget.length() - 1) {
            throw new IllegalArgumentException("SET_VARIABLE actionTarget must be variableName=value");
        }
        String variableName = actionTarget.substring(0, separator).trim();
        String rawValue = actionTarget.substring(separator + 1).trim();
        if (VariableAclRequestContext.isMemberEnforced()) {
            PlatformObject targetNode = objectManager.require(objectPath);
            String canonical = targetNode.path() != null ? targetNode.path() : objectPath;
            Authentication auth = VariableAclRequestContext.requireAuthentication();
            assertNotProtectedOwnershipVariable(targetNode, canonical, variableName);
            VariableMemberAccessService memberAccess = variableMemberAccessService != null
                    ? variableMemberAccessService.getIfAvailable()
                    : null;
            ObjectAccessService access = objectAccessService != null
                    ? objectAccessService.getIfAvailable()
                    : null;
            Optional<Variable> existing = targetNode.getVariable(variableName);
            if (existing.isPresent() && memberAccess != null) {
                memberAccess.requireWrite(existing.get(), canonical, auth);
            } else if (access != null) {
                access.requireWrite(canonical, auth);
            }
        }
        objectManager.setVariableValue(objectPath, variableName, parseVariableAssignment(rawValue));
    }

    private void requireMemberInvokeWorkflow(String workflowPath) {
        if (!VariableAclRequestContext.isMemberEnforced() || objectAccessService == null) {
            return;
        }
        ObjectAccessService access = objectAccessService.getIfAvailable();
        if (access != null) {
            access.requireMemberInvoke(
                    workflowPath,
                    "workflow",
                    workflowPath,
                    List.of(),
                    VariableAclRequestContext.requireAuthentication()
            );
        }
    }

    private void requireMemberInvokeEvent(String objectPath, String eventName) {
        if (!VariableAclRequestContext.isMemberEnforced() || objectAccessService == null) {
            return;
        }
        ObjectAccessService access = objectAccessService.getIfAvailable();
        if (access == null) {
            return;
        }
        PlatformObject targetNode = objectManager.tree().findByPath(objectPath).orElse(null);
        String canonical = targetNode != null && targetNode.path() != null ? targetNode.path() : objectPath;
        List<String> invokeRoles = targetNode != null && targetNode.events().get(eventName) != null
                ? targetNode.events().get(eventName).invokeRoles()
                : List.of();
        access.requireMemberInvoke(
                canonical,
                "event",
                eventName,
                invokeRoles,
                VariableAclRequestContext.requireAuthentication()
        );
    }

    private void assertNotProtectedOwnershipVariable(PlatformObject node, String canonical, String variableName) {
        if ("@bindingRules".equals(variableName) || "@bindings".equals(variableName)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Correlator cannot modify binding rules on " + canonical
            );
        }
        if ("owner".equals(variableName)
                && node.type() != null
                && (node.type() == ObjectType.WORKFLOW
                || node.type() == ObjectType.CORRELATOR
                || node.type() == ObjectType.SCHEDULE
                || node.type() == ObjectType.PROCESS_PROGRAM)) {
            AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                    ? authorPrincipalResolver.getIfAvailable()
                    : null;
            if (resolver == null || !resolver.isGlobalAdminCaller()) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Non-admin cannot modify owner on " + canonical
                );
            }
        }
    }

    private static DataRecord parseVariableAssignment(String rawValue) {
        if ("true".equalsIgnoreCase(rawValue) || "false".equalsIgnoreCase(rawValue)) {
            return DataRecord.single(BOOLEAN_VALUE, Map.of("value", Boolean.parseBoolean(rawValue)));
        }
        try {
            if (rawValue.contains(".")) {
                return DataRecord.single(DOUBLE_VALUE, Map.of("value", Double.parseDouble(rawValue)));
            }
            return DataRecord.single(INTEGER_VALUE, Map.of("value", Integer.parseInt(rawValue)));
        } catch (NumberFormatException ignored) {
            return DataRecord.single(STRING_VALUE, Map.of("value", rawValue));
        }
    }

    private boolean passesPayloadFilter(EventCorrelator correlator, String objectPath, String eventName) {
        String filterExpr = correlator.payloadFilterExpr();
        if (filterExpr == null || filterExpr.isBlank()) {
            return true;
        }
        Optional<EventJournalRecord> fromStore = eventJournalStore.findLatest(objectPath, eventName);
        if (fromStore.isPresent()) {
            return evaluatePayloadFilter(filterExpr, fromStore.get());
        }
        return recentEventCache.findLatest(objectPath, eventName)
                .map(event -> evaluatePayloadFilter(filterExpr, event))
                .orElse(false);
    }

    private boolean evaluatePayloadFilter(String filterExpr, EventJournalRecord record) {
        return evaluatePayloadFilter(filterExpr, payloadMap(record));
    }

    private boolean evaluatePayloadFilter(String filterExpr, EventHistoryEntity entity) {
        return evaluatePayloadFilter(filterExpr, payloadMap(entity));
    }

    private boolean evaluatePayloadFilter(String filterExpr, ObjectEvent event) {
        return evaluatePayloadFilter(filterExpr, payloadMap(event));
    }

    private boolean evaluatePayloadFilter(String filterExpr, Map<String, Object> payload) {
        try {
            Object result = expressionEngine.evaluateWithPayload(filterExpr, payload);
            if (result instanceof Boolean bool) {
                return bool;
            }
            return Boolean.parseBoolean(String.valueOf(result));
        } catch (ExpressionException e) {
            throw new IllegalStateException(
                    "Correlator payload filter failed: " + filterExpr + ": " + e.getMessage(),
                    e
            );
        }
    }

    private static IllegalStateException payloadParseFailed(Exception e) {
        String detail = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        return new IllegalStateException("Correlator payload parse failed: " + detail, e);
    }

    private Map<String, Object> payloadMap(EventJournalRecord record) {
        if (record.payloadJson() == null || record.payloadJson().isBlank()) {
            return Map.of();
        }
        try {
            DataRecord dataRecord = entityMapper.readDataRecordStrict(record.payloadJson());
            return payloadMap(dataRecord);
        } catch (Exception e) {
            throw payloadParseFailed(e);
        }
    }

    private Map<String, Object> payloadMap(EventHistoryEntity entity) {
        if (entity.getPayloadJson() == null || entity.getPayloadJson().isBlank()) {
            return Map.of();
        }
        try {
            DataRecord record = entityMapper.readDataRecordStrict(entity.getPayloadJson());
            return payloadMap(record);
        } catch (Exception e) {
            throw payloadParseFailed(e);
        }
    }

    private Map<String, Object> payloadMap(ObjectEvent event) {
        if (event.payload() == null || event.payload().rowCount() == 0) {
            return Map.of();
        }
        return payloadMap(event.payload());
    }

    private static Map<String, Object> payloadMap(DataRecord record) {
        if (record == null || record.rowCount() == 0) {
            return Map.of();
        }
        return new LinkedHashMap<>(record.firstRow());
    }

    private boolean thresholdMet(EventCorrelator correlator, String objectPath, Instant now) {
        if (correlator.windowSeconds() <= 0) {
            return correlator.minOccurrences() <= 1
                    || windowStore.countHitsSince(
                    correlator.id(), objectPath, now.minusSeconds(1)) >= correlator.minOccurrences();
        }
        Instant since = now.minusSeconds(correlator.windowSeconds());
        long hits = windowStore.countHitsSince(correlator.id(), objectPath, since);
        return hits >= correlator.minOccurrences();
    }

    private void recordHit(String correlatorId, String objectPath, String eventName, Instant now) {
        windowStore.recordHit(correlatorId, objectPath, eventName, now);
    }

    private static boolean isInCooldown(EventCorrelator correlator, Instant now) {
        if (correlator.cooldownSeconds() <= 0 || correlator.lastTriggeredAt() == null) {
            return false;
        }
        return correlator.lastTriggeredAt()
                .plusSeconds(correlator.cooldownSeconds())
                .isAfter(now);
    }

    /**
     * Direct variable write. Correlator create and update already check the window and then store it themselves.
     */
    public void validateExternalWindow(PlatformObject node, String name, DataRecord value) {
        if (node == null
                || node.type() != ObjectType.CORRELATOR
                || value == null
                || value.rowCount() == 0
                || !"windowSeconds".equals(name)) {
            return;
        }
        Object raw = value.firstRow().get("value");
        Long window = readLongValue(raw);
        if (window == null) {
            if (raw instanceof Number || isNumericText(raw)) {
                throw new IllegalArgumentException("windowSeconds must be an integer");
            }
            return;
        }
        if (window < 0) {
            throw new IllegalArgumentException("windowSeconds must be >= 0");
        }
        if (window > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("windowSeconds must be <= " + Integer.MAX_VALUE);
        }
        if (window == 0) {
            String pattern = patternName(node);
            if ("SEQUENCE".equals(pattern)) {
                throw new IllegalArgumentException("windowSeconds must be > 0 for SEQUENCE pattern");
            }
            if ("WINDOW".equals(pattern)) {
                throw new IllegalArgumentException("windowSeconds must be > 0 for WINDOW pattern");
            }
        }
    }

    /**
     * Direct variable write. Correlator create and update already require {@code minOccurrences} of at least 1
     * and then store it themselves. A value above {@link Integer#MAX_VALUE} is rejected so {@code intValue()}
     * cannot wrap it to zero. An integral fraction such as {@code 0.0} is read as that integer.
     */
    public void validateExternalMinOccurrences(PlatformObject node, String name, DataRecord value) {
        if (node == null
                || node.type() != ObjectType.CORRELATOR
                || value == null
                || value.rowCount() == 0
                || !"minOccurrences".equals(name)) {
            return;
        }
        Object raw = value.firstRow().get("value");
        Long occurrences = readLongValue(raw);
        if (occurrences == null) {
            if (raw instanceof Number || isNumericText(raw)) {
                throw new IllegalArgumentException("minOccurrences must be an integer");
            }
            return;
        }
        if (occurrences < 1) {
            throw new IllegalArgumentException("minOccurrences must be >= 1");
        }
        if (occurrences > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("minOccurrences must be <= " + Integer.MAX_VALUE);
        }
    }

    private static String patternName(PlatformObject node) {
        return node.getVariable("patternType")
                .flatMap(variable -> variable.value())
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString)
                .orElse("COUNT");
    }

    private static Long readLongValue(Object raw) {
        if (raw instanceof Integer || raw instanceof Long || raw instanceof Short || raw instanceof Byte) {
            return ((Number) raw).longValue();
        }
        if (raw instanceof Number number) {
            return integralToLong(number.doubleValue());
        }
        if (raw instanceof String text && !text.isBlank()) {
            String trimmed = text.trim();
            try {
                return Long.valueOf(trimmed);
            } catch (NumberFormatException ex) {
                try {
                    return integralToLong(Double.parseDouble(trimmed));
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    /**
     * An integral value outside the {@code long} range is clamped, so the caller's range check names the bound
     * instead of reporting a non-integer. NaN and a fraction have no integer reading and return {@code null}.
     */
    private static Long integralToLong(double value) {
        if (Double.isNaN(value) || (Double.isFinite(value) && value != Math.rint(value))) {
            return null;
        }
        // Bound before the narrowing cast so a value outside the long range cannot truncate.
        if (value >= (double) Long.MAX_VALUE) {
            return Long.MAX_VALUE;
        }
        if (value <= (double) Long.MIN_VALUE) {
            return Long.MIN_VALUE;
        }
        return (long) value;
    }

    /**
     * Direct variable write. Correlator create and update already reject a negative cooldown
     * or sequence gap and then store the value themselves. Zero stays allowed. A value above
     * {@link Integer#MAX_VALUE} is rejected so {@code intValue()} cannot wrap it to a negative delay.
     * An integral fraction such as {@code -3.0} is read as that integer; a non-integral number is rejected.
     */
    public void validateExternalCooldown(PlatformObject node, String name, DataRecord value) {
        if (node == null
                || node.type() != ObjectType.CORRELATOR
                || value == null
                || value.rowCount() == 0
                || (!"cooldownSeconds".equals(name) && !"sequenceGapSeconds".equals(name))) {
            return;
        }
        Object raw = value.firstRow().get("value");
        Long seconds = readLongValue(raw);
        if (seconds == null) {
            if (raw instanceof Number || isNumericText(raw)) {
                throw new IllegalArgumentException(name + " must be an integer");
            }
            return;
        }
        if (seconds < 0) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
        if (seconds > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(name + " must be <= " + Integer.MAX_VALUE);
        }
    }

    private static boolean isNumericText(Object raw) {
        if (!(raw instanceof String text) || text.isBlank()) {
            return false;
        }
        try {
            Double.parseDouble(text.trim());
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    /**
     * Direct variable write. Checks the format of an SMS or email target the same way correlator
     * create and update do. An empty or blank target is rejected earlier, by
     * {@code validateExternalCorrelatorFields} with the same {@code actionTarget is required} message as
     * create. When notification checks are not wired, the format check is skipped instead of failing
     * the request.
     */
    public void validateExternalActionTarget(PlatformObject node, String name, DataRecord value) {
        if (node == null
                || node.type() != ObjectType.CORRELATOR
                || value == null
                || value.rowCount() == 0
                || (!"actionType".equals(name) && !"actionTarget".equals(name))) {
            return;
        }
        Object raw = value.firstRow().get("value");
        if (raw == null || ("actionType".equals(name) && !(raw instanceof String))) {
            return;
        }
        String text = String.valueOf(raw);
        String type = "actionType".equals(name) ? text : storedText(node, "actionType");
        String target = "actionTarget".equals(name) ? text : storedText(node, "actionTarget");
        if (notificationDispatchService == null) {
            return;
        }
        if (CorrelatorActionType.SEND_SMS.name().equals(type)) {
            notificationDispatchService.validateSmsTarget(target);
        } else if (CorrelatorActionType.SEND_EMAIL.name().equals(type)) {
            notificationDispatchService.validateEmailTarget(target);
        }
    }

    /**
     * Direct variable write. Correlator create and update already require a declared source event
     * when a target object is set, and then store the trimmed name themselves. A blank target object
     * skips the lookup. Writing {@code targetObjectPath} checks the names already stored, and
     * {@code secondEventName} is checked the same way as {@code eventName}. A value with surrounding
     * whitespace is rejected so the stored name matches the trimmed name create and update keep, and a
     * {@code secondEventName} list must already be in the normalized form create and update store
     * ({@code a,b}: no spaces around entries, no empty entries).
     */
    public void validateExternalSourceEvent(PlatformObject node, String name, DataRecord value) {
        if (node == null
                || node.type() != ObjectType.CORRELATOR
                || value == null
                || value.rowCount() == 0
                || (!"eventName".equals(name)
                        && !"secondEventName".equals(name)
                        && !"targetObjectPath".equals(name))) {
            return;
        }
        Object raw = value.firstRow().get("value");
        if (!(raw instanceof String text)) {
            return;
        }
        if (!text.equals(text.trim())) {
            throw new IllegalArgumentException(name + " must not have surrounding whitespace");
        }
        if ("eventName".equals(name)) {
            validateSourceEvent(storedText(node, "targetObjectPath"), text);
            return;
        }
        if ("secondEventName".equals(name)) {
            if (!text.equals(normalizeSecondEventName(text))) {
                throw new IllegalArgumentException(
                        "secondEventName must be comma-separated names without spaces or empty entries"
                );
            }
            validateSecondSourceEvents(storedText(node, "targetObjectPath"), text);
            return;
        }
        validateSourceEvent(text, storedText(node, "eventName"));
        String secondEventName = storedText(node, "secondEventName");
        if (!secondEventName.isBlank()) {
            validateSecondSourceEvents(text, secondEventName);
        }
    }

    private static String storedText(PlatformObject node, String name) {
        return node.getVariable(name)
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .filter(String.class::isInstance)
                .map(Object::toString)
                .orElse("");
    }

    /**
     * Direct variable write. Correlator create and update already check the filter and then store it themselves.
     */
    public void validateExternalPayloadFilter(PlatformObject node, String name, DataRecord value) {
        if (node == null
                || node.type() != ObjectType.CORRELATOR
                || value == null
                || value.rowCount() == 0
                || !"payloadFilterExpr".equals(name)) {
            return;
        }
        Object raw = value.firstRow().get("value");
        if (!(raw instanceof String text)) {
            return;
        }
        validatePayloadFilter(text);
    }

    /**
     * Direct variable write. Correlator create and update accept only the declared pattern and action names,
     * then check the pattern against the window, event names and second event, and the action against its
     * target. This applies the same cross-field rules to a single-field write: {@code patternType},
     * {@code eventName} and {@code secondEventName} are checked against the stored pattern fields, and
     * {@code actionType}, {@code actionTarget} and {@code targetObjectPath} against each other (webhook URL,
     * fire event, report, workflow, and {@code SET_VARIABLE} assignment with its object path).
     * An empty, blank or {@code null} target is rejected for every action type, including
     * {@code SEND_EMAIL} and {@code SEND_SMS}; the format of an email or SMS target is checked by
     * {@code validateExternalActionTarget}.
     * Because each write is checked against the stored value of the other field, the action type and its
     * target cannot be switched to an incompatible pair one variable at a time; correlator update changes
     * them together.
     */
    public void validateExternalCorrelatorFields(PlatformObject node, String name, DataRecord value) {
        if (node == null
                || node.type() != ObjectType.CORRELATOR
                || value == null
                || value.rowCount() == 0
                || (!"patternType".equals(name) && !"actionType".equals(name)
                        && !"actionTarget".equals(name) && !"secondEventName".equals(name)
                        && !"eventName".equals(name) && !"targetObjectPath".equals(name))) {
            return;
        }
        Object raw = value.firstRow().get("value");
        String text;
        if (raw instanceof String stringValue) {
            text = stringValue;
        } else if ("patternType".equals(name) || "actionType".equals(name)) {
            throw new IllegalArgumentException("Unknown " + name + ": " + raw);
        } else if ("actionTarget".equals(name)) {
            if (raw == null) {
                throw new IllegalArgumentException("actionTarget is required");
            }
            // Variable.setValue projects a non-string cell onto a declared STRING field with
            // String.valueOf (Variable.coerceCell), so check the text that would be stored.
            text = String.valueOf(raw);
        } else {
            return;
        }
        switch (name) {
            case "patternType" -> {
                try {
                    CorrelatorPatternType.valueOf(text);
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException("Unknown " + name + ": " + text, ex);
                }
                validatePatternRules(
                        text,
                        storedText(node, "eventName"),
                        storedText(node, "secondEventName"),
                        storedInt(node, "windowSeconds")
                );
            }
            case "eventName" -> {
                if (text.isBlank()) {
                    throw new IllegalArgumentException("eventName is required");
                }
                if (!text.equals(text.trim())) {
                    throw new IllegalArgumentException("eventName must not have surrounding whitespace");
                }
                validatePatternRules(
                        patternName(node),
                        text,
                        storedText(node, "secondEventName"),
                        storedInt(node, "windowSeconds")
                );
            }
            case "secondEventName" -> validatePatternRules(
                    patternName(node),
                    storedText(node, "eventName"),
                    text,
                    storedInt(node, "windowSeconds")
            );
            case "actionTarget" -> validateStoredAction(
                    storedText(node, "actionType"),
                    text,
                    storedText(node, "targetObjectPath").trim()
            );
            case "targetObjectPath" -> {
                String actionTypeName = storedText(node, "actionType");
                if (CorrelatorActionType.FIRE_EVENT.name().equals(actionTypeName)
                        || CorrelatorActionType.SET_VARIABLE.name().equals(actionTypeName)) {
                    validateStoredAction(actionTypeName, storedText(node, "actionTarget"), text.trim());
                }
            }
            default -> {
                CorrelatorActionType actionType;
                try {
                    actionType = CorrelatorActionType.valueOf(text);
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException("Unknown " + name + ": " + text, ex);
                }
                validateStoredAction(
                        actionType.name(),
                        storedText(node, "actionTarget"),
                        storedText(node, "targetObjectPath").trim()
                );
            }
        }
    }

    private void validateStoredAction(String actionTypeName, String actionTarget, String objectPath) {
        CorrelatorActionType actionType;
        try {
            actionType = CorrelatorActionType.valueOf(actionTypeName);
        } catch (IllegalArgumentException ex) {
            return;
        }
        if (actionTarget.isBlank()) {
            throw new IllegalArgumentException("actionTarget is required");
        }
        if (actionType == CorrelatorActionType.SEND_EMAIL || actionType == CorrelatorActionType.SEND_SMS) {
            return;
        }
        if (actionType == CorrelatorActionType.SET_VARIABLE && !actionTarget.contains("=")) {
            throw new IllegalArgumentException("actionTarget must be variableName=value for SET_VARIABLE");
        }
        switch (actionType) {
            case SEND_WEBHOOK -> OutboundUrlSafety.requireSafeHttpUrl(actionTarget, "", false);
            case FIRE_EVENT -> validateFireEventAction(objectPath, actionType, actionTarget);
            case OPEN_OPERATOR_REPORT -> validateAndResolveOpenReportAction(actionType, actionTarget);
            case RUN_WORKFLOW -> validateAndResolveWorkflowAction(actionType, actionTarget);
            case SET_VARIABLE -> validateSetVariableAction(objectPath, actionType, actionTarget);
            default -> {
            }
        }
    }

    /**
     * Pattern rules shared by correlator create/update and by a single-field variable write.
     */
    private static void validatePatternRules(
            String pattern,
            String eventName,
            String secondEventName,
            int windowSeconds
    ) {
        if ("SEQUENCE".equals(pattern)) {
            if (secondEventName == null || secondEventName.isBlank()) {
                throw new IllegalArgumentException("secondEventName is required for SEQUENCE pattern");
            }
            if (eventName != null && eventName.equals(secondEventName)) {
                throw new IllegalArgumentException("secondEventName must differ from eventName");
            }
            if (windowSeconds <= 0) {
                throw new IllegalArgumentException("windowSeconds must be > 0 for SEQUENCE pattern");
            }
            return;
        }
        if ("EVENT_CHAIN".equals(pattern)) {
            if (secondEventName == null || secondEventName.isBlank()) {
                throw new IllegalArgumentException(
                        "secondEventName chain (comma-separated) is required for EVENT_CHAIN"
                );
            }
            return;
        }
        if ("WINDOW".equals(pattern) && (secondEventName == null || secondEventName.isBlank())) {
            throw new IllegalArgumentException(
                    "secondEventName (comma-separated event set) is required for WINDOW"
            );
        }
        if ("WINDOW".equals(pattern) && windowSeconds <= 0) {
            throw new IllegalArgumentException("windowSeconds must be > 0 for WINDOW pattern");
        }
    }

    private static int storedInt(PlatformObject node, String name) {
        Long value = node.getVariable(name)
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(EventCorrelatorService::readLongValue)
                .orElse(null);
        if (value == null) {
            return 0;
        }
        return value > Integer.MAX_VALUE ? Integer.MAX_VALUE : value.intValue();
    }

    private void validatePayloadFilter(String payloadFilterExpr) {
        if (payloadFilterExpr == null || payloadFilterExpr.isBlank()) {
            return;
        }
        try {
            expressionEngine.validatePayloadCelCompile(payloadFilterExpr);
        } catch (ExpressionException ex) {
            throw new IllegalArgumentException("payloadFilterExpr: " + ex.getMessage(), ex);
        }
    }

    private static boolean matchesObject(String filterPath, String eventPath) {
        return filterPath == null || filterPath.isBlank() || filterPath.equals(eventPath);
    }

    private void validateSourceEvent(String objectPath, String eventName) {
        if (objectPath == null || objectPath.isBlank()) {
            return;
        }
        String path = objectPath.trim();
        PlatformObject node = objectManager.tree().findByPath(path)
                .orElseThrow(() -> new UnknownObjectReferenceException(path));
        String name = eventName == null ? "" : eventName.trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Unknown event: " + name);
        }
        if (node.events().containsKey(name) || isAlertRaiseEvent(name)) {
            return;
        }
        throw new IllegalArgumentException("Unknown event: " + name);
    }

    /**
     * Alert raises are declared on {@link ObjectType#ALERT} nodes (ADR-0039); device-scoped
     * correlators still match them at runtime via payload {@code targetObjectPath}.
     */
    private boolean isAlertRaiseEvent(String eventName) {
        for (PlatformObject alert : objectManager.tree().findByTypes(java.util.Set.of(ObjectType.ALERT))) {
            if (alert.events().containsKey(eventName)) {
                return true;
            }
        }
        return false;
    }

    private void validateSecondSourceEvents(String objectPath, String secondEventName) {
        if (objectPath == null || objectPath.isBlank() || secondEventName == null || secondEventName.isBlank()) {
            return;
        }
        for (String part : secondEventName.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isBlank()) {
                validateSourceEvent(objectPath, trimmed);
            }
        }
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String normalizeSecondEventName(String secondEventName) {
        if (secondEventName == null) {
            return null;
        }
        String trimmed = secondEventName.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        String[] parts = trimmed.split(",");
        StringBuilder normalized = new StringBuilder();
        for (String part : parts) {
            String event = part.trim();
            if (event.isEmpty()) {
                continue;
            }
            if (normalized.length() > 0) {
                normalized.append(',');
            }
            normalized.append(event);
        }
        return normalized.toString();
    }
    private void validateFireEventAction(String objectPath, CorrelatorActionType actionType, String actionTarget) {
        if (actionType != CorrelatorActionType.FIRE_EVENT) {
            return;
        }
        if (objectPath == null || objectPath.isBlank()) {
            throw new IllegalArgumentException("FIRE_EVENT requires objectPath");
        }
        PlatformObject node = objectManager.tree().findByPath(objectPath).orElse(null);
        if (node == null) {
            throw new UnknownObjectReferenceException(objectPath);
        }
        if (!node.events().containsKey(actionTarget)) {
            throw new IllegalArgumentException("Unknown event: " + actionTarget);
        }
    }

    private String resolveOptionalObjectPath(String objectPath) {
        if (objectPath == null || objectPath.isBlank()) {
            return "";
        }
        return objectManager.tree().findByPath(objectPath)
                .map(PlatformObject::path)
                .filter(java.util.Objects::nonNull)
                .orElse(objectPath);
    }

    private String validateAndResolveOpenReportAction(CorrelatorActionType actionType, String actionTarget) {
        if (actionType != CorrelatorActionType.OPEN_OPERATOR_REPORT) {
            return actionTarget;
        }
        PlatformObject report = objectManager.tree().findByPath(actionTarget)
                .filter(node -> node.type() == ObjectType.REPORT)
                .orElseThrow(() -> new IllegalArgumentException("Unknown report: " + actionTarget));
        return report.path() != null ? report.path() : actionTarget;
    }

    private void validateSetVariableAction(String objectPath, CorrelatorActionType actionType, String actionTarget) {
        if (actionType != CorrelatorActionType.SET_VARIABLE) {
            return;
        }
        int separator = actionTarget.indexOf('=');
        if (separator <= 0 || separator >= actionTarget.length() - 1) {
            throw new IllegalArgumentException("SET_VARIABLE actionTarget must be variableName=value");
        }
        String variableName = actionTarget.substring(0, separator).trim();
        String rawValue = actionTarget.substring(separator + 1).trim();
        if (variableName.isBlank() || rawValue.isBlank()) {
            throw new IllegalArgumentException("SET_VARIABLE actionTarget must be variableName=value");
        }
        if (objectPath == null || objectPath.isBlank()) {
            throw new IllegalArgumentException("SET_VARIABLE requires objectPath");
        }
        PlatformObject node = objectManager.tree().findByPath(objectPath).orElse(null);
        if (node == null) {
            throw new UnknownObjectReferenceException(objectPath);
        }
        Variable variable = node.getVariable(variableName).orElse(null);
        if (variable == null) {
            throw new IllegalArgumentException("Unknown variable: " + variableName);
        }
        variable.requireCompatibleValue(parseVariableAssignment(rawValue));
    }

    private String validateAndResolveWorkflowAction(CorrelatorActionType actionType, String actionTarget) {
        if (actionType != CorrelatorActionType.RUN_WORKFLOW) {
            return actionTarget;
        }
        PlatformObject workflow = objectManager.tree().findByPath(actionTarget)
                .filter(node -> node.type() == ObjectType.WORKFLOW)
                .orElseThrow(() -> new IllegalArgumentException("Unknown workflow: " + actionTarget));
        return workflow.path() != null ? workflow.path() : actionTarget;
    }

    private static void validateRequest(
            CorrelatorPatternType patternType,
            String eventName,
            String secondEventName,
            CorrelatorActionType actionType,
            String actionTarget,
            int minOccurrences,
            int windowSeconds,
            int cooldownSeconds,
            int sequenceGapSeconds
    ) {
        if (eventName == null || eventName.isBlank()) {
            throw new IllegalArgumentException("eventName is required");
        }
        if (actionTarget == null || actionTarget.isBlank()) {
            throw new IllegalArgumentException("actionTarget is required");
        }
        if (minOccurrences < 1) {
            throw new IllegalArgumentException("minOccurrences must be >= 1");
        }
        if (windowSeconds < 0) {
            throw new IllegalArgumentException("windowSeconds must be >= 0");
        }
        if (cooldownSeconds < 0) {
            throw new IllegalArgumentException("cooldownSeconds must not be negative");
        }
        if (sequenceGapSeconds < 0) {
            throw new IllegalArgumentException("sequenceGapSeconds must not be negative");
        }
        if (actionType == CorrelatorActionType.SET_VARIABLE && !actionTarget.contains("=")) {
            throw new IllegalArgumentException("actionTarget must be variableName=value for SET_VARIABLE");
        }
        if (actionType == CorrelatorActionType.SEND_WEBHOOK) {
            // SSRF guard: webhook targets must be safe outbound http(s) URLs (checked at dispatch too).
            OutboundUrlSafety.requireSafeHttpUrl(actionTarget, "", false);
        }
        validatePatternRules(patternType == null ? "" : patternType.name(), eventName, secondEventName, windowSeconds);
    }

    private void validateEmailAction(CorrelatorActionType actionType, String actionTarget) {
        if (actionType == CorrelatorActionType.SEND_EMAIL) {
            notificationDispatchService.validateEmailTarget(actionTarget);
        }
    }

    private void validateSmsAction(CorrelatorActionType actionType, String actionTarget) {
        if (actionType == CorrelatorActionType.SEND_SMS) {
            notificationDispatchService.validateSmsTarget(actionTarget);
        }
    }

    public record CreateCorrelatorRequest(
            String name,
            String objectPath,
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
        public CreateCorrelatorRequest(
                String name,
                String objectPath,
                CorrelatorPatternType patternType,
                String eventName,
                String secondEventName,
                int windowSeconds,
                int minOccurrences,
                int cooldownSeconds,
                int sequenceGapSeconds,
                CorrelatorActionType actionType,
                String actionTarget,
                boolean enabled
        ) {
            this(name, objectPath, patternType, eventName, secondEventName, windowSeconds, minOccurrences,
                    cooldownSeconds, sequenceGapSeconds, actionType, actionTarget, "", enabled);
        }
    }

    public record UpdateCorrelatorRequest(
            String name,
            String objectPath,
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
    }
}
