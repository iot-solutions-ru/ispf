package com.ispf.server.object;

import com.ispf.core.binding.BindingRule;
import com.ispf.core.binding.BindingRulesConstants;
import com.ispf.core.binding.BindingTarget;
import com.ispf.core.dashboard.DashboardContextConstants;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.expression.BindingEvaluationContext;
import com.ispf.expression.BindingExpressionEvaluator;
import com.ispf.expression.BindingStatePort;
import com.ispf.expression.ExpressionEngine;
import com.ispf.expression.ExpressionException;
import com.ispf.core.ref.PlatformRef;
import com.ispf.core.ref.PlatformRefKind;
import com.ispf.core.ref.PlatformRefParser;
import com.ispf.server.ref.PlatformRefResolver;
import com.ispf.server.binding.BindingInvokeAuditService;
import com.ispf.server.dashboard.DashboardContextSupport;
import com.ispf.server.event.EventService;
import com.ispf.server.persistence.ObjectEntityMapper;
import tools.jackson.databind.ObjectMapper;
import com.ispf.server.object.pubsub.ObjectChangePublicationService;
import com.ispf.server.plugin.blueprint.UnresolvedBindingPlaceholders;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.security.acl.VariableMemberAccessService;
import com.ispf.server.workflow.WorkflowWebhookIndexUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class BindingRuleEngine {

    private static final Logger log = LoggerFactory.getLogger(BindingRuleEngine.class);

    private static final int MAX_PASSES = 8;
    private static final int MAX_DEPTH = 16;
    private static final ThreadLocal<Integer> ACTIVATION_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final AtomicLong TRUNCATION_TOTAL = new AtomicLong();

    private static final DataSchema CONTEXT_VALUE_SCHEMA = DataSchema.builder("dashboardContext")
            .field("value", FieldType.STRING)
            .build();

    private static final DataSchema ACTION_RESULT_SCHEMA = DataSchema.builder("bindingActionResult")
            .field("value", FieldType.STRING)
            .build();

    private final ObjectManager objectManager;
    private final BindingRulesService bindingRulesService;
    private final BindingExpressionEvaluator expressionEvaluator;
    private final ExpressionEngine expressionEngine;
    private final BindingEvaluationContext evaluationContext;
    private final ObjectChangePublicationService publicationService;
    private final BindingRuleAsyncExecutor asyncExecutor;
    private final BindingInvokeAuditService bindingAuditService;
    private final ObjectEntityMapper entityMapper;
    private final ObjectMapper objectMapper;
    private final EventService eventService;
    private final BindingStatePort bindingStatePort;
    private ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver;
    private ObjectProvider<VariableMemberAccessService> variableMemberAccessService;
    private ObjectProvider<ObjectAccessService> objectAccessService;

    public BindingRuleEngine(
            ObjectManager objectManager,
            BindingRulesService bindingRulesService,
            BindingExpressionEvaluator expressionEvaluator,
            ExpressionEngine expressionEngine,
            BindingEvaluationContext evaluationContext,
            ObjectChangePublicationService publicationService,
            BindingRuleAsyncExecutor asyncExecutor,
            BindingInvokeAuditService bindingAuditService,
            ObjectEntityMapper entityMapper,
            ObjectMapper objectMapper,
            EventService eventService,
            BindingStatePort bindingStatePort
    ) {
        this.objectManager = objectManager;
        this.bindingRulesService = bindingRulesService;
        this.expressionEvaluator = expressionEvaluator;
        this.expressionEngine = expressionEngine;
        this.evaluationContext = evaluationContext;
        this.publicationService = publicationService;
        this.asyncExecutor = asyncExecutor;
        this.bindingAuditService = bindingAuditService;
        this.entityMapper = entityMapper;
        this.objectMapper = objectMapper;
        this.eventService = eventService;
        this.bindingStatePort = bindingStatePort;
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

    public void onStartup(String objectPath) {
        runRules(objectPath, Trigger.startup(), false);
    }

    public void onContextChange(String objectPath) {
        runRules(objectPath, Trigger.contextChange(), true);
    }

    public void onVariableChanged(String ruleObjectPath, String changedObjectPath, String changedVariable) {
        if (BindingRulesConstants.isReservedVariable(changedVariable)
                || DashboardContextConstants.isReservedVariable(changedVariable)
                || BindingStateVariables.BINDING_STATE.equals(changedVariable)) {
            return;
        }
        runRules(ruleObjectPath, Trigger.variableChange(changedObjectPath, changedVariable), true);
    }

    public void onEvent(String objectPath, String eventName) {
        if (eventName == null || eventName.isBlank()) {
            return;
        }
        runRules(objectPath, Trigger.event(objectPath, eventName), false);
    }

    public void onRemoteEvent(String ruleObjectPath, String firedObjectPath, String eventName) {
        if (eventName == null || eventName.isBlank()) {
            return;
        }
        runRules(ruleObjectPath, Trigger.event(firedObjectPath, eventName), false);
    }

    public void onPeriodic(String objectPath, String ruleId) {
        if (ruleId == null || ruleId.isBlank()) {
            return;
        }
        runRules(objectPath, Trigger.periodic(ruleId), false);
    }

    public void runRulesForObject(String objectPath) {
        runRules(objectPath, Trigger.manual(), false);
    }

    private static IllegalStateException truncated(String objectPath, String limit) {
        long total = TRUNCATION_TOTAL.incrementAndGet();
        log.error(
                "Binding rule chain truncated at {} ({}); totalTruncations={}. "
                        + "Break write/activate cycles or move logic to a hub function "
                        + "(docs/en/anti-patterns.md, docs/en/bindings.md#execution).",
                objectPath,
                limit,
                total
        );
        return new IllegalStateException("Binding rule chain truncated at " + objectPath + ": " + limit);
    }

    /** Test / diagnostics counter for cascade stop-loss hits. */
    public static long truncationTotal() {
        return TRUNCATION_TOTAL.get();
    }

    private void runRules(String objectPath, Trigger trigger, boolean guardDepth) {
        ObjectTreeTenantContext.runForOwnerPath(objectPath, () -> {
            if (guardDepth) {
                int depth = ACTIVATION_DEPTH.get();
                if (depth >= MAX_DEPTH) {
                    throw truncated(objectPath, "depth limit " + MAX_DEPTH);
                }
                ACTIVATION_DEPTH.set(depth + 1);
            }
            try {
                Set<String> changedVariables = new LinkedHashSet<>();
                // Event rules this chain already emitted; a later pass must not emit them again.
                Set<String> firedEventRules = new LinkedHashSet<>();
                Trigger currentTrigger = trigger;
                boolean changedInPass = false;
                for (int pass = 0; pass < MAX_PASSES; pass++) {
                    changedInPass = evaluatePass(objectPath, currentTrigger, changedVariables, firedEventRules);
                    if (!changedInPass) {
                        break;
                    }
                    currentTrigger = Trigger.manual();
                }
                if (changedInPass) {
                    throw truncated(objectPath, "pass limit " + MAX_PASSES);
                }
                String publishPath = objectManager.tree() != null
                        ? objectManager.tree().resolveVisiblePath(objectPath).orElse(objectPath)
                        : objectPath;
                for (String variableName : changedVariables) {
                    if (shouldPublishVariableUpdate(variableName)) {
                        publicationService.publishVariableChange(publishPath, variableName, null);
                    }
                }
            } finally {
                if (guardDepth) {
                    ACTIVATION_DEPTH.set(Math.max(0, ACTIVATION_DEPTH.get() - 1));
                }
            }
        });
    }

    private static boolean shouldPublishVariableUpdate(String variableName) {
        return !BindingRulesConstants.isReservedVariable(variableName)
                && !BindingStateVariables.BINDING_STATE.equals(variableName);
    }

    private boolean evaluatePass(
            String objectPath,
            Trigger trigger,
            Set<String> changedVariables,
            Set<String> firedEventRules
    ) {
        PlatformObject object = objectManager.require(objectPath);
        String canonicalPath = object.path() != null ? object.path() : objectPath;
        List<BindingRule> rules = bindingRulesService.listRules(canonicalPath).stream()
                .filter(BindingRule::enabled)
                .filter(BindingRule::isReactive)
                .sorted(Comparator.comparingInt(BindingRule::order))
                .toList();
        boolean changed = false;
        for (BindingRule rule : rules) {
            if (UnresolvedBindingPlaceholders.blocksEvaluation(rule)) {
                continue;
            }
            if (!matchesTrigger(canonicalPath, rule, trigger)) {
                continue;
            }
            if (rule.activators().async()) {
                scheduleAsyncRule(canonicalPath, rule, trigger);
                continue;
            }
            if (evaluateRule(object, rule, changedVariables, firedEventRules, trigger)) {
                changed = true;
            }
        }
        return changed;
    }

    private void scheduleAsyncRule(String objectPath, BindingRule rule, Trigger trigger) {
        asyncExecutor.schedule(objectPath, rule, () ->
                ObjectTreeTenantContext.runForOwnerPath(objectPath, () -> runSingleAsyncRule(objectPath, rule, trigger)));
    }

    private void runSingleAsyncRule(String objectPath, BindingRule rule, Trigger trigger) {
        if (UnresolvedBindingPlaceholders.blocksEvaluation(rule)) {
            return;
        }
        PlatformObject object = objectManager.require(objectPath);
        String canonicalPath = object.path() != null ? object.path() : objectPath;
        if (!matchesTrigger(canonicalPath, rule, trigger)) {
            return;
        }
        Set<String> changedVariables = new LinkedHashSet<>();
        if (evaluateRule(object, rule, changedVariables, new LinkedHashSet<>(), trigger)) {
            for (String variableName : changedVariables) {
                if (shouldPublishVariableUpdate(variableName)) {
                    publicationService.publishVariableChange(canonicalPath, variableName, null);
                }
            }
        }
    }

    private boolean matchesTrigger(String objectPath, BindingRule rule, Trigger trigger) {
        return switch (trigger.kind()) {
            case STARTUP -> rule.activators().onStartup();
            case MANUAL -> true;
            case VARIABLE_CHANGE -> rule.activators().matchesVariableChange(
                    objectPath,
                    trigger.changedObjectPath(),
                    trigger.changedVariable()
            );
            case CONTEXT_CHANGE -> rule.activators().onContextChange();
            case EVENT -> rule.activators().matchesEvent(
                    objectPath,
                    trigger.changedObjectPath() != null ? trigger.changedObjectPath() : objectPath,
                    trigger.eventName()
            );
            case PERIODIC -> rule.id().equals(trigger.ruleId()) && rule.activators().hasPeriodicSchedule();
        };
    }

    private boolean evaluateRule(
            PlatformObject object,
            BindingRule rule,
            Set<String> changedVariables,
            Set<String> firedEventRules,
            Trigger trigger
    ) {
        AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                ? authorPrincipalResolver.getIfAvailable()
                : null;
        if (resolver != null) {
            return resolver.supplyAsAuthor(rule.author(), object.path(), () ->
                    evaluateRuleInternal(object, rule, changedVariables, firedEventRules, trigger));
        }
        return evaluateRuleInternal(object, rule, changedVariables, firedEventRules, trigger);
    }

    private boolean evaluateRuleInternal(
            PlatformObject object,
            BindingRule rule,
            Set<String> changedVariables,
            Set<String> firedEventRules,
            Trigger trigger
    ) {
        BindingTarget target = rule.target();
        if (target.isContext()) {
            return evaluateContextRule(object, rule, changedVariables, trigger);
        }
        if (target.isEvent()) {
            return evaluateEventRule(object, rule, firedEventRules, trigger);
        }
        if (target.isAction()) {
            return evaluateActionRule(object, rule, trigger);
        }
        return evaluateVariableRule(object, rule, changedVariables, trigger);
    }

    private boolean evaluateVariableRule(
            PlatformObject object,
            BindingRule rule,
            Set<String> changedVariables,
            Trigger trigger
    ) {
        long start = System.nanoTime();
        boolean success = true;
        boolean changed = false;
        String error = null;
        DataRecord previous = null;
        DataRecord next = null;
        try {
            if (!conditionPasses(object, rule.condition())) {
                return false;
            }
            ResolvedVariableTarget target = resolveVariableTarget(object.path(), rule.target());
            if (target == null) {
                // Soft-fail so recordCel in finally persists; do not abort the rule pass / TX.
                success = false;
                error = "Unknown target variable: " + describeVariableTarget(rule.target());
                log.warn("Binding rule {} on {}: {}", rule.id(), object.path(), error);
                return false;
            }
            Optional<DataRecord> computed = expressionEvaluator.evaluate(
                    object,
                    target.evalVariableName(),
                    rule.expression(),
                    target.variable().schema(),
                    evaluationContext
            );
            if (computed.isEmpty()) {
                success = false;
                error = "Expression returned empty";
                return false;
            }
            DataRecord nextValue = computed.get();
            previous = target.variable().value().orElse(null);
            next = nextValue;
            if (!BindingExpressionEvaluator.recordsEqual(previous, nextValue)) {
                if (target.node().type() == ObjectType.WORKFLOW) {
                    try {
                        objectManager.guardWorkflowWrite(
                                target.node(),
                                target.evalVariableName(),
                                nextValue,
                                () -> {
                                    applyVariableTarget(object, target, nextValue, changedVariables);
                                    return null;
                                }
                        );
                    } catch (IllegalArgumentException | WorkflowWebhookIndexUnavailableException ex) {
                        success = false;
                        error = ex.getMessage();
                        log.warn("Binding rule {} on {}: {}", rule.id(), object.path(), error);
                        return false;
                    }
                } else {
                    applyVariableTarget(object, target, nextValue, changedVariables);
                }
                changed = true;
                return true;
            }
            return false;
        } catch (RuntimeException ex) {
            success = false;
            error = ex.getMessage();
            throw ex;
        } finally {
            bindingAuditService.recordCel(
                    object.path(),
                    rule,
                    trigger.kind().name(),
                    success,
                    changed,
                    error,
                    System.nanoTime() - start,
                    entityMapper.auditDiff(previous, next)
            );
        }
    }

    private void applyVariableTarget(
            PlatformObject object,
            ResolvedVariableTarget target,
            DataRecord nextValue,
            Set<String> changedVariables
    ) {
        if (VariableAclRequestContext.isMemberEnforced() && variableMemberAccessService != null) {
            VariableMemberAccessService memberAccess = variableMemberAccessService.getIfAvailable();
            if (memberAccess != null) {
                memberAccess.requireWrite(
                        target.variable(),
                        target.objectPath(),
                        VariableAclRequestContext.requireAuthentication()
                );
            }
        }
        if (target.objectPath().equals(object.path())) {
            target.variable().setComputedValue(nextValue);
            objectManager.persistBindingRuleTarget(object.path(), target.variable());
            changedVariables.add(target.evalVariableName());
        } else {
            target.variable().setComputedValue(nextValue);
            objectManager.persistBindingRuleTarget(target.objectPath(), target.variable());
            if (shouldPublishVariableUpdate(target.evalVariableName())) {
                publicationService.publishVariableChange(
                        target.objectPath(),
                        target.evalVariableName(),
                        null
                );
            }
        }
    }

    private ResolvedVariableTarget resolveVariableTarget(String ruleObjectPath, BindingTarget target) {
        if (target.ref() != null && !target.ref().isBlank()) {
            PlatformRef ref = PlatformRefResolver.resolve(
                    PlatformRefParser.parseVariableSource(target.ref()),
                    ruleObjectPath
            );
            return objectManager.tree().findByPath(ref.object())
                    .flatMap(node -> node.getVariable(ref.name())
                            .map(variable -> new ResolvedVariableTarget(node, ref.object(), variable, ref.name())))
                    .orElse(null);
        }
        if (target.variableName() == null || target.variableName().isBlank()) {
            return null;
        }
        return objectManager.tree().findByPath(ruleObjectPath)
                .flatMap(node -> node.getVariable(target.variableName())
                        .map(variable -> new ResolvedVariableTarget(
                                node, ruleObjectPath, variable, target.variableName())))
                .orElse(null);
    }

    private static String describeVariableTarget(BindingTarget target) {
        if (target.ref() != null && !target.ref().isBlank()) {
            return target.ref();
        }
        return target.variableName();
    }

    private record ResolvedVariableTarget(
            PlatformObject node,
            String objectPath,
            Variable variable,
            String evalVariableName
    ) {
    }

    private boolean evaluateContextRule(
            PlatformObject object,
            BindingRule rule,
            Set<String> changedVariables,
            Trigger trigger
    ) {
        if (object.type() != ObjectType.DASHBOARD) {
            return false;
        }
        long start = System.nanoTime();
        boolean success = true;
        boolean changed = false;
        String error = null;
        String previousJson = null;
        String nextJson = null;
        try {
            if (!conditionPasses(object, rule.condition())) {
                return false;
            }
            if (VariableAclRequestContext.isMemberEnforced() && objectAccessService != null) {
                ObjectAccessService access = objectAccessService.getIfAvailable();
                if (access != null) {
                    access.requireWrite(object.path(), VariableAclRequestContext.requireAuthentication());
                }
            }
            Object computed = expressionEngine.evaluate(rule.expression(), object, readContextMap(object));
            String currentJson = readContextJson(object);
            Map<String, Object> context = DashboardContextSupport.parseContextJson(currentJson, objectMapper);
            previousJson = DashboardContextSupport.toJson(context, objectMapper);
            DashboardContextSupport.setAtPath(context, rule.target().path(), computed);
            nextJson = DashboardContextSupport.toJson(context, objectMapper);
            if (nextJson.equals(previousJson)) {
                return false;
            }
            persistDashboardContext(object.path(), nextJson);
            changedVariables.add(DashboardContextConstants.VARIABLE);
            changed = true;
            return true;
        } catch (RuntimeException ex) {
            success = false;
            error = ex.getMessage();
            throw ex;
        } finally {
            bindingAuditService.recordCel(
                    object.path(),
                    rule,
                    trigger.kind().name(),
                    success,
                    changed,
                    error,
                    System.nanoTime() - start,
                    entityMapper.auditDiff(previousJson, nextJson)
            );
        }
    }

    private boolean evaluateActionRule(PlatformObject object, BindingRule rule, Trigger trigger) {
        long start = System.nanoTime();
        boolean success = true;
        boolean changed = false;
        String error = null;
        try {
            if (!conditionPasses(object, rule.condition())) {
                return false;
            }
            Optional<DataRecord> computed = expressionEvaluator.evaluate(
                    object,
                    "_action",
                    rule.expression(),
                    ACTION_RESULT_SCHEMA,
                    evaluationContext
            );
            if (computed.isEmpty()) {
                success = false;
                error = "Expression returned empty";
                return false;
            }
            changed = true;
            return true;
        } catch (RuntimeException ex) {
            success = false;
            error = ex.getMessage();
            throw ex;
        } finally {
            bindingAuditService.recordCel(
                    object.path(),
                    rule,
                    trigger.kind().name(),
                    success,
                    changed,
                    error,
                    System.nanoTime() - start,
                    null
            );
        }
    }

    private boolean evaluateEventRule(
            PlatformObject object,
            BindingRule rule,
            Set<String> firedEventRules,
            Trigger trigger
    ) {
        long start = System.nanoTime();
        boolean success = true;
        boolean changed = false;
        String error = null;
        String latchKey = eventLatchKey(object.path(), rule.id());
        try {
            if (!conditionPasses(object, rule.condition())) {
                firedEventRules.remove(rule.id());
                if (isEventLatched(latchKey)) {
                    bindingStatePort.putBoolean(latchKey, false);
                }
                return false;
            }
            if (firedEventRules.contains(rule.id())) {
                return false;
            }
            // A blank condition never turns false, so a latch kept across chains would never re-arm.
            boolean conditional = !rule.condition().isBlank();
            boolean latched = conditional && isEventLatched(latchKey);
            if (latched && !trigger.isOccurrence()) {
                return false;
            }
            ResolvedEventTarget target = resolveEventTarget(object.path(), rule.target());
            if (target == null) {
                success = false;
                error = "Unknown event target: " + describeEventTarget(rule.target());
                log.warn("Binding rule {} on {}: {}", rule.id(), object.path(), error);
                return false;
            }
            PlatformObject targetObject = objectManager.tree().findByPath(target.objectPath()).orElse(null);
            if (targetObject == null || targetObject.events().get(target.eventName()) == null) {
                success = false;
                error = "Unknown event: " + target.eventName() + " on " + target.objectPath();
                log.warn("Binding rule {} on {}: {}", rule.id(), object.path(), error);
                return false;
            }
            if (VariableAclRequestContext.isMemberEnforced() && objectAccessService != null) {
                ObjectAccessService access = objectAccessService.getIfAvailable();
                if (access != null) {
                    access.requireMemberInvoke(
                            target.objectPath(),
                            "event",
                            target.eventName(),
                            targetObject.events().get(target.eventName()).invokeRoles(),
                            VariableAclRequestContext.requireAuthentication()
                    );
                }
            }
            Object computed = expressionEngine.evaluate(rule.expression(), object, readContextMap(object));
            DataRecord payload = payloadFromExpressionResult(computed);
            boolean claim = conditional && !latched;
            if (claim) {
                // Set before firing: a synchronous listener of this event can re-enter this rule.
                bindingStatePort.putBoolean(latchKey, true);
            }
            try {
                eventService.fire(target.objectPath(), target.eventName(), payload);
            } catch (RuntimeException ex) {
                if (claim) {
                    releaseEventLatch(latchKey, ex);
                }
                throw ex;
            }
            firedEventRules.add(rule.id());
            changed = true;
            // An emission writes no variable, so it must not request another pass.
            return false;
        } catch (RuntimeException ex) {
            success = false;
            error = ex.getMessage();
            throw ex;
        } finally {
            bindingAuditService.recordCel(
                    object.path(),
                    rule,
                    trigger.kind().name(),
                    success,
                    changed,
                    error,
                    System.nanoTime() - start,
                    null
            );
        }
    }

    private boolean isEventLatched(String latchKey) {
        return bindingStatePort.previousBoolean(latchKey).orElse(false);
    }

    private void releaseEventLatch(String latchKey, RuntimeException cause) {
        try {
            bindingStatePort.putBoolean(latchKey, false);
        } catch (RuntimeException ex) {
            cause.addSuppressed(ex);
        }
    }

    // Stateful functions key @bindingState entries by target variable; the '@' prefix keeps these apart.
    private static String eventLatchKey(String objectPath, String ruleId) {
        return objectPath + "|@event:" + ruleId;
    }

    private ResolvedEventTarget resolveEventTarget(String ruleObjectPath, BindingTarget target) {
        if (target.ref() != null && !target.ref().isBlank()) {
            PlatformRef ref = PlatformRefResolver.resolve(PlatformRefParser.parse(target.ref()), ruleObjectPath);
            if (ref.kind() != PlatformRefKind.EVENT) {
                return null;
            }
            return new ResolvedEventTarget(ref.object(), ref.name());
        }
        if (target.eventName() == null || target.eventName().isBlank()) {
            return null;
        }
        return new ResolvedEventTarget(ruleObjectPath, target.eventName());
    }

    private static String describeEventTarget(BindingTarget target) {
        if (target.ref() != null && !target.ref().isBlank()) {
            return target.ref();
        }
        return target.eventName();
    }

    private record ResolvedEventTarget(String objectPath, String eventName) {
    }

    private void persistDashboardContext(String objectPath, String contextJson) {
        DataRecord record = DataRecord.single(CONTEXT_VALUE_SCHEMA, Map.of("value", contextJson));
        objectManager.upsertSystemVariable(
                objectPath,
                DashboardContextConstants.VARIABLE,
                CONTEXT_VALUE_SCHEMA,
                record
        );
    }

    private static String readContextJson(PlatformObject object) {
        return object.getVariable(DashboardContextConstants.VARIABLE)
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString)
                .filter(value -> !value.isBlank())
                .orElse(DashboardContextSupport.EMPTY_JSON);
    }

    private static DataRecord payloadFromExpressionResult(Object computed) {
        DataSchema schema = DataSchema.builder("ruleEventPayload")
                .field("value", FieldType.STRING)
                .build();
        String value = computed != null ? String.valueOf(computed) : "";
        return DataRecord.single(schema, Map.of("value", value));
    }

    private boolean conditionPasses(PlatformObject object, String condition) {
        if (condition == null || condition.isBlank()) {
            return true;
        }
        try {
            Map<String, Object> context = readContextMap(object);
            Object result = expressionEngine.evaluate(condition, object, context);
            if (result instanceof Boolean bool) {
                return bool;
            }
            throw new IllegalStateException(
                    "Binding condition failed at " + object.path() + ": " + condition
                            + ": condition must be boolean, was " + result.getClass().getSimpleName()
            );
        } catch (ExpressionException ex) {
            throw new IllegalStateException(
                    "Binding condition failed at " + object.path() + ": " + condition + ": " + ex.getMessage(),
                    ex
            );
        }
    }

    private Map<String, Object> readContextMap(PlatformObject object) {
        return DashboardContextSupport.parseContextJson(readContextJson(object), objectMapper);
    }

    private record Trigger(
            Kind kind,
            String changedObjectPath,
            String changedVariable,
            String eventName,
            String ruleId
    ) {
        enum Kind { STARTUP, VARIABLE_CHANGE, MANUAL, CONTEXT_CHANGE, EVENT, PERIODIC }

        /** Event and timer activations are occurrences of their own; the other kinds re-evaluate object state. */
        boolean isOccurrence() {
            return kind == Kind.EVENT || kind == Kind.PERIODIC;
        }

        static Trigger startup() {
            return new Trigger(Kind.STARTUP, null, null, null, null);
        }

        static Trigger manual() {
            return new Trigger(Kind.MANUAL, null, null, null, null);
        }

        static Trigger contextChange() {
            return new Trigger(Kind.CONTEXT_CHANGE, null, null, null, null);
        }

        static Trigger variableChange(String changedObjectPath, String changedVariable) {
            return new Trigger(Kind.VARIABLE_CHANGE, changedObjectPath, changedVariable, null, null);
        }

        static Trigger event(String firedObjectPath, String eventName) {
            return new Trigger(Kind.EVENT, firedObjectPath, null, eventName, null);
        }

        static Trigger periodic(String ruleId) {
            return new Trigger(Kind.PERIODIC, null, null, null, ruleId);
        }
    }
}
