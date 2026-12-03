package com.ispf.server.object;

import com.ispf.core.object.UnknownObjectReferenceException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.ispf.analytics.engine.AnalyticsTagDefinition;
import com.ispf.core.binding.BindingActivators;
import com.ispf.core.binding.BindingCascadeAnalyzer;
import com.ispf.core.binding.BindingRule;
import com.ispf.core.binding.BindingRuleKind;
import com.ispf.core.binding.BindingRulesConstants;
import com.ispf.core.binding.BindingTarget;
import com.ispf.core.binding.BindingVariableRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.BlueprintOwnedMember;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.expression.BindingDependencyParser;
import com.ispf.server.config.AnalyticsProperties;
import com.ispf.server.dashboard.DashboardContextSupport;
import com.ispf.server.history.HistorianRollupBuckets;
import com.ispf.server.history.VariableHistoryService;
import com.ispf.server.platform.analytics.engine.AnalyticsEngineScheduler;
import com.ispf.server.platform.analytics.engine.AnalyticsTagCatalogService;
import com.ispf.server.platform.analytics.engine.HistorianBindingRuleCompiler;
import com.ispf.server.platform.analytics.formula.BindingFormulaResolver;
import com.ispf.server.plugin.blueprint.UnresolvedBindingPlaceholders;
import com.ispf.core.ref.PlatformRef;
import com.ispf.core.ref.PlatformRefKind;
import com.ispf.core.ref.PlatformRefParser;
import com.ispf.server.ref.PlatformRefResolver;
import com.ispf.server.platform.analytics.pack.AnalyticsExtensionRegistry;
import com.ispf.server.security.AuthorPrincipalResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.Objects;

@Service
public class BindingRulesService {

    private static final Logger log = LoggerFactory.getLogger(BindingRulesService.class);

    private static final DataSchema RULES_SCHEMA = DataSchema.builder("bindingRulesJson")
            .field("value", FieldType.STRING)
            .build();

    private static final DataSchema DOUBLE_VALUE_SCHEMA = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();

    private final ObjectManager objectManager;
    private final ObjectMapper objectMapper;
    private final BindingPeriodicScheduleRegistry periodicScheduleRegistry;
    private final BindingPeriodicScheduler periodicScheduler;
    private final AnalyticsProperties analyticsProperties;
    private final AnalyticsEngineScheduler engineScheduler;
    private final AnalyticsExtensionRegistry extensionRegistry;
    private final BindingFormulaResolver bindingFormulaResolver;
    private final AnalyticsTagCatalogService tagCatalogService;
    private ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver;
    private final ConcurrentHashMap<String, Object> rulesLocks = new ConcurrentHashMap<>();
    /** Parsed rules cache — invalidated on every {@link #saveRules}. */
    private final ConcurrentHashMap<String, List<BindingRule>> rulesCache = new ConcurrentHashMap<>();

    public BindingRulesService(
            ObjectManager objectManager,
            ObjectMapper objectMapper,
            BindingPeriodicScheduleRegistry periodicScheduleRegistry,
            @Lazy BindingPeriodicScheduler periodicScheduler,
            AnalyticsProperties analyticsProperties,
            @Lazy AnalyticsEngineScheduler engineScheduler,
            AnalyticsExtensionRegistry extensionRegistry,
            BindingFormulaResolver bindingFormulaResolver,
            @Lazy AnalyticsTagCatalogService tagCatalogService
    ) {
        this.objectManager = objectManager;
        this.objectMapper = objectMapper;
        this.periodicScheduleRegistry = periodicScheduleRegistry;
        this.periodicScheduler = periodicScheduler;
        this.analyticsProperties = analyticsProperties;
        this.engineScheduler = engineScheduler;
        this.extensionRegistry = extensionRegistry;
        this.bindingFormulaResolver = bindingFormulaResolver;
        this.tagCatalogService = tagCatalogService;
    }

    @Autowired(required = false)
    void setAuthorPrincipalResolver(ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver) {
        this.authorPrincipalResolver = authorPrincipalResolver;
    }

    public List<BindingRule> listRules(String objectPath) {
        String canonicalPath = resolveCanonicalPath(objectPath);
        List<BindingRule> cached = rulesCache.get(canonicalPath);
        if (cached != null) {
            return cached;
        }
        PlatformObject object = objectManager.require(canonicalPath);
        List<BindingRule> rules = List.copyOf(readRules(object));
        rulesCache.put(canonicalPath, rules);
        return rules;
    }

    /** Drop cached rules for one object (or all when {@code objectPath} is null). */
    public void invalidateRulesCache(String objectPath) {
        if (objectPath == null || objectPath.isBlank()) {
            rulesCache.clear();
            return;
        }
        rulesCache.remove(objectPath);
        String canonical = ObjectTreeTenantContext.canonicalizeInputPath(objectPath);
        if (!objectPath.equals(canonical)) {
            rulesCache.remove(canonical);
        }
    }

    /** Drops cached rules for {@code objectPath} and any descendant paths ({@code objectPath.*}). */
    public void forgetSubtree(String objectPath) {
        if (objectPath == null || objectPath.isBlank()) {
            return;
        }
        String canonical = ObjectTreeTenantContext.canonicalizeInputPath(objectPath);
        String descendantPrefix = canonical + ".";
        rulesCache.keySet().removeIf(key -> key.equals(canonical) || key.startsWith(descendantPrefix));
    }

    public List<BindingRule> saveRules(String objectPath, List<BindingRule> rules) {
        return saveRules(objectPath, rules, false, null);
    }

    /**
     * Saves rules materialized from a blueprint. {@code customRuleAuthors} maps each rule that comes from a
     * user-saved or bundle-deployed blueprint to the rules author the server recorded when that blueprint was
     * saved (null for a row saved before V104); rules absent from the map come from built-in blueprints. With no
     * authenticated caller (startup sync, platform deploys), a changed custom rule takes the recorded author, so
     * whoever last saved the blueprint stays accountable for its content across restarts.
     */
    public List<BindingRule> saveRulesFromBlueprint(
            String objectPath,
            List<BindingRule> rules,
            boolean allowUnresolved,
            Map<String, String> customRuleAuthors
    ) {
        return saveRules(
                objectPath,
                rules,
                allowUnresolved,
                customRuleAuthors != null ? customRuleAuthors : Map.of()
        );
    }

    /**
     * For startup blueprint sync and blueprint detach, which may re-save a previously saved rule
     * that still contains unresolved placeholders so clean sibling rules can still be persisted.
     * Unresolved rules are written as-is (no formula resolve / validate); evaluation skips them.
     */
    public List<BindingRule> saveRulesAllowingUnresolvedPlaceholders(String objectPath, List<BindingRule> rules) {
        return saveRules(objectPath, rules, true, null);
    }

    /** @param customRuleAuthors null for direct writes; see {@link #saveRulesFromBlueprint}. */
    private List<BindingRule> saveRules(
            String objectPath,
            List<BindingRule> rules,
            boolean allowUnresolved,
            Map<String, String> customRuleAuthors
    ) {
        String canonicalPath = resolveCanonicalPath(objectPath);
        synchronized (rulesLocks.computeIfAbsent(canonicalPath, ignored -> new Object())) {
            assertOwnedRulesRetained(canonicalPath, rules);
            List<BindingRule> normalized = normalizeRules(rules, allowUnresolved).stream()
                    .map(rule -> allowUnresolved && UnresolvedBindingPlaceholders.present(rule)
                            ? rule
                            : bindingFormulaResolver.resolve(rule))
                    .toList();
            normalized = enforceRuleAuthorship(canonicalPath, normalized, customRuleAuthors);
            for (BindingRule rule : normalized) {
                if (allowUnresolved && UnresolvedBindingPlaceholders.present(rule)) {
                    continue;
                }
                validateRule(canonicalPath, rule, allowUnresolved);
            }
            List<BindingRule> forCascade = allowUnresolved
                    ? normalized.stream().filter(rule -> !UnresolvedBindingPlaceholders.present(rule)).toList()
                    : normalized;
            for (String warning : BindingCascadeAnalyzer.warnings(forCascade)) {
                log.warn("[binding:{}] {}", canonicalPath, warning);
            }
            boolean historianChanged = normalized.stream().anyMatch(BindingRule::isHistorian);
            writeRules(canonicalPath, normalized);
            List<BindingRule> frozen = List.copyOf(normalized);
            rulesCache.put(canonicalPath, frozen);
            periodicScheduleRegistry.syncObject(
                    canonicalPath,
                    frozen.stream()
                            .filter(BindingRule::isReactive)
                            .filter(rule -> !UnresolvedBindingPlaceholders.present(rule))
                            .toList()
            );
            periodicScheduler.reschedule();
            if (historianChanged) {
                engineScheduler.syncSchedules();
            }
            tagCatalogService.invalidateCatalog();
            return frozen;
        }
    }

    /**
     * Upgrade backfill: gives {@code author} to every rule on the object that has none and leaves other rules
     * untouched. Returns the number of rules changed.
     */
    public int assignMissingAuthors(String objectPath, String author) {
        String canonicalPath = resolveCanonicalPath(objectPath);
        synchronized (rulesLocks.computeIfAbsent(canonicalPath, ignored -> new Object())) {
            List<BindingRule> rules = readRules(objectManager.require(canonicalPath));
            int changed = 0;
            List<BindingRule> updated = new ArrayList<>(rules.size());
            for (BindingRule rule : rules) {
                if (rule.author() == null || rule.author().isBlank()) {
                    updated.add(rule.withAuthor(author));
                    changed++;
                } else {
                    updated.add(rule);
                }
            }
            if (changed > 0) {
                writeRules(canonicalPath, updated);
                rulesCache.put(canonicalPath, List.copyOf(updated));
            }
            return changed;
        }
    }

    public BindingRule upsertRule(String objectPath, BindingRule rule) {
        String canonicalPath = resolveCanonicalPath(objectPath);
        validateRule(canonicalPath, rule, false);
        List<BindingRule> rules = new ArrayList<>(listRules(canonicalPath));
        rules.removeIf(existing -> existing.id().equals(rule.id()));
        rules.add(rule);
        return saveRules(canonicalPath, rules).stream()
                .filter(r -> r.id().equals(rule.id()))
                .findFirst()
                .orElseThrow();
    }

    public void deleteRule(String objectPath, String ruleId) {
        String canonicalPath = resolveCanonicalPath(objectPath);
        PlatformObject node = objectManager.require(canonicalPath);
        BlueprintOwnedMember.assertDeletableBindingRule(node, ruleId);
        AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                ? authorPrincipalResolver.getIfAvailable()
                : null;
        if (resolver != null) {
            for (BindingRule existing : readRules(node)) {
                if (Objects.equals(existing.id(), ruleId)) {
                    resolver.requireCanModifyOwned(existing.author(), "binding rule", canonicalPath + "#" + ruleId);
                }
            }
        }
        List<BindingRule> rules = listRules(canonicalPath).stream()
                .filter(rule -> !rule.id().equals(ruleId))
                .toList();
        saveRules(canonicalPath, rules);
    }

    private List<BindingRule> enforceRuleAuthorship(
            String canonicalPath,
            List<BindingRule> normalized,
            Map<String, String> customRuleAuthors
    ) {
        PlatformObject node = objectManager.require(canonicalPath);
        List<BindingRule> existingRules = readRules(node);
        Map<String, BindingRule> existingById = new LinkedHashMap<>();
        for (BindingRule existing : existingRules) {
            if (existing.id() != null) {
                existingById.put(existing.id(), existing);
            }
        }
        AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                ? authorPrincipalResolver.getIfAvailable()
                : null;
        String callerName = resolver != null ? resolver.currentAuthorName() : null;
        Set<String> incomingIds = normalized.stream()
                .map(BindingRule::id)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        // Startup sync and platform deploys rewrite blueprint rules with no caller at all; authors then come from
        // the blueprint provenance below, so there is no caller whose edit rights could be checked. A live
        // ispf:system principal is a caller (tenant-capped) and is checked like any other.
        boolean platformMaterialization = resolver != null && customRuleAuthors != null
                && resolver.currentAuthentication() == null;
        AuthorPrincipalResolver guard = platformMaterialization ? null : resolver;
        if (guard != null) {
            for (BindingRule existing : existingRules) {
                if (existing.id() != null && !incomingIds.contains(existing.id())) {
                    guard.requireCanModifyOwned(
                            existing.author(),
                            "binding rule",
                            canonicalPath + "#" + existing.id()
                    );
                }
            }
        }
        List<BindingRule> result = new ArrayList<>(normalized.size());
        for (BindingRule rule : normalized) {
            BindingRule existing = rule.id() != null ? existingById.get(rule.id()) : null;
            if (existing != null) {
                boolean unchanged = Objects.equals(rule.withAuthor(existing.author()), existing);
                if (unchanged) {
                    result.add(existing);
                    continue;
                }
                if (guard != null) {
                    guard.requireCanModifyOwned(
                            existing.author(),
                            "binding rule",
                            canonicalPath + "#" + existing.id()
                    );
                }
                result.add(rule.withAuthor(
                        authorForWrite(resolver, callerName, existing.author(), rule.id(), customRuleAuthors)));
            } else {
                result.add(rule.withAuthor(authorForWrite(resolver, callerName, null, rule.id(), customRuleAuthors)));
            }
        }
        return result;
    }

    /** The incoming rule's {@code author} is never used: it comes from a request, bundle or blueprint payload. */
    private static String authorForWrite(
            AuthorPrincipalResolver resolver,
            String callerName,
            String existingAuthor,
            String ruleId,
            Map<String, String> customRuleAuthors
    ) {
        if (callerName != null) {
            return callerName;
        }
        if (resolver == null) {
            return existingAuthor;
        }
        if (customRuleAuthors != null && ruleId != null && customRuleAuthors.containsKey(ruleId)) {
            String recorded = customRuleAuthors.get(ruleId);
            // A pre-V104 blueprint row has no recorded author and has not been saved since the upgrade, so the
            // rule's content is still what the owner backfill attributed.
            return recorded != null ? recorded : existingAuthor;
        }
        return resolver.ownerForWrite(existingAuthor);
    }

    private String resolveCanonicalPath(String objectPath) {
        if (objectPath == null || objectPath.isBlank()) {
            return objectPath;
        }
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        if (!scope.isUnscoped()) {
            PlatformObject object = objectManager.require(objectPath);
            if (object != null && object.path() != null) {
                return object.path();
            }
            return ObjectTreeTenantContext.canonicalizeInputPath(objectPath, scope);
        }
        if (objectManager.tree() != null) {
            return objectManager.tree().findByPath(objectPath)
                    .map(PlatformObject::path)
                    .filter(Objects::nonNull)
                    .orElse(objectPath);
        }
        return objectPath;
    }

    public static BindingActivators defaultActivators(String objectPath, String expression) {
        var remoteRefs = BindingDependencyParser.parseRefAtDependencies(expression);
        if (!remoteRefs.isEmpty()) {
            return new BindingActivators(false, new ArrayList<>(remoteRefs), null, 0);
        }
        return BindingActivators.onLocalChange();
    }

    public static List<BindingVariableRef> refsFromActivators(List<BindingVariableRef> activators) {
        if (activators == null) {
            return List.of();
        }
        return activators.stream()
                .map(BindingVariableRef::normalize)
                .toList();
    }

    private void assertOwnedRulesRetained(String objectPath, List<BindingRule> incoming) {
        PlatformObject node = objectManager.require(objectPath);
        Set<String> incomingIds = incoming.stream().map(BindingRule::id).collect(Collectors.toSet());
        for (BindingRule current : readRules(node)) {
            if (!incomingIds.contains(current.id())) {
                BlueprintOwnedMember.assertDeletableBindingRule(node, current.id());
            }
        }
    }

    private void validateRule(String objectPath, BindingRule rule, boolean allowUnresolved) {
        if (rule.isHistorian()) {
            validateHistorianRule(objectPath, rule);
            return;
        }
        validateActivators(objectPath, rule.activators());
        PlatformObject object = objectManager.require(objectPath);
        BindingTarget target = rule.target();
        if (target.isVariable()) {
            if (target.ref() != null && !target.ref().isBlank()) {
                validateVariableTargetRef(objectPath, target.ref());
                return;
            }
            if (target.variableName() == null || target.variableName().isBlank()) {
                throw new IllegalArgumentException("Variable target.variableName or target.ref is required");
            }
            if (object.getVariable(target.variableName()).isEmpty()) {
                throw new IllegalArgumentException("Unknown target variable: " + target.variableName());
            }
            Variable variable = object.getVariable(target.variableName()).orElseThrow();
            DataSchema schema = variable.schema();
            if (schema == null || schema.field(target.field()).isEmpty()) {
                throw new IllegalArgumentException("Unknown target field: " + target.field());
            }
            return;
        }
        if (target.isContext()) {
            if (object.type() != ObjectType.DASHBOARD) {
                throw new IllegalArgumentException("Context target is only allowed on DASHBOARD objects");
            }
            // Dot-path inside @dashboardContext JSON (params.mode, widgets.*.visible) — not an object tree path.
            try {
                DashboardContextSupport.normalizeContextTargetPath(target.path());
            } catch (IllegalArgumentException ex) {
                // Blueprint sync/detach must re-save legacy bad roots without aborting sibling rules.
                if (allowUnresolved) {
                    return;
                }
                throw ex;
            }
            return;
        }
        if (target.isEvent()) {
            if (target.ref() != null && !target.ref().isBlank()) {
                validateEventTargetRef(objectPath, target.ref());
                return;
            }
            if (target.eventName() == null || target.eventName().isBlank()) {
                throw new IllegalArgumentException("Event target.eventName or target.ref is required");
            }
            if (object.events().get(target.eventName()) == null) {
                throw new IllegalArgumentException("Unknown event: " + target.eventName());
            }
            return;
        }
        if (target.isAction()) {
            return;
        }
    }

    /**
     * Live-saved rules must not keep blueprint placeholders. An unresolved
     * {@code ${...}} variable activator collapses to {@code self/*} and fires on every local update.
     */
    private void validateActivators(String objectPath, BindingActivators activators) {
        if (activators == null) {
            return;
        }
        String onEventRef = activators.onEventRef();
        if (onEventRef != null && !onEventRef.isBlank()) {
            if (onEventRef.contains("${")) {
                throw new IllegalArgumentException("Unresolved placeholder in onEventRef: " + onEventRef);
            }
            PlatformRef ref = PlatformRefResolver.resolve(PlatformRefParser.parse(onEventRef), objectPath);
            if (ref.kind() != PlatformRefKind.EVENT) {
                throw new IllegalArgumentException("onEventRef must use /evt/ grammar: " + onEventRef);
            }
        }
        String onEvent = activators.onEvent();
        if (onEvent != null && !onEvent.isBlank()) {
            String event = onEvent.trim();
            if (!event.isBlank()) {
                PlatformObject object = objectManager.require(objectPath);
                if (object.events().get(event) == null) {
                    throw new IllegalArgumentException("Unknown event: " + event);
                }
            }
        }
        for (BindingVariableRef variableRef : activators.onVariableChange()) {
            String raw = variableRef.ref();
            if (raw != null && !raw.isBlank()) {
                if (raw.contains("${")) {
                    throw new IllegalArgumentException("Unresolved placeholder in onVariableChange ref: " + raw);
                }
                PlatformRefParser.parseVariableSource(raw);
            }
            validateActivatorVariable(objectPath, variableRef);
        }
    }

    private void validateActivatorVariable(String objectPath, BindingVariableRef variableRef) {
        String variableName = variableRef.variableName();
        if (variableName == null || variableName.isBlank() || BindingVariableRef.ANY.equals(variableName)) {
            return;
        }
        String activatorPath = variableRef.objectPath();
        if (activatorPath == null || activatorPath.isBlank() || BindingVariableRef.SELF.equals(activatorPath)) {
            activatorPath = objectPath;
        } else if (BindingVariableRef.ANY.equals(activatorPath)) {
            return;
        }
        PlatformObject targetNode = objectManager.tree().findByPath(activatorPath).orElse(null);
        String resolvedActivator = targetNode != null && targetNode.path() != null
                ? targetNode.path()
                : ObjectTreeTenantContext.canonicalizeInputPath(activatorPath);
        // Remote activators may name a variable that first telemetry creates later.
        if (!objectPath.equals(resolvedActivator)) {
            if (targetNode == null) {
                throw new UnknownObjectReferenceException(activatorPath);
            }
            return;
        }
        boolean present = targetNode != null && targetNode.getVariable(variableName).isPresent();
        if (!present) {
            throw new IllegalArgumentException("Unknown variable: " + variableName);
        }
    }

    private void validateVariableTargetRef(String ruleObjectPath, String refRaw) {
        PlatformRef ref = PlatformRefResolver.resolve(PlatformRefParser.parseVariableSource(refRaw), ruleObjectPath);
        PlatformObject targetObject = objectManager.require(ref.object());
        if (targetObject.getVariable(ref.name()).isEmpty()) {
            throw new IllegalArgumentException("Unknown target variable ref: " + refRaw);
        }
    }

    private void validateEventTargetRef(String ruleObjectPath, String refRaw) {
        PlatformRef ref = PlatformRefResolver.resolve(PlatformRefParser.parse(refRaw), ruleObjectPath);
        if (ref.kind() != PlatformRefKind.EVENT) {
            throw new IllegalArgumentException("Event target ref must use /evt/ grammar: " + refRaw);
        }
        PlatformObject targetObject = objectManager.require(ref.object());
        if (targetObject.events().get(ref.name()) == null) {
            throw new IllegalArgumentException("Unknown target event ref: " + refRaw);
        }
    }

    private void validateHistorianRule(String objectPath, BindingRule rule) {
        if (!rule.target().isVariable()) {
            throw new IllegalArgumentException("Historian rules must target a variable");
        }
        String windowBucket = rule.windowBucket() != null && !rule.windowBucket().isBlank()
                ? rule.windowBucket()
                : "5m";
        validateWindowBucket(windowBucket);
        if (rule.rollupBuckets() != null) {
            for (String bucket : rule.rollupBuckets()) {
                validateWindowBucket(bucket);
            }
        }
        AnalyticsTagDefinition compiled = HistorianBindingRuleCompiler.compile(
                        objectPath,
                        rule,
                        analyticsProperties,
                        extensionHelperIds())
                .orElseThrow(() -> new IllegalArgumentException(
                        "Historian rule does not compile: " + rule.id()));
        ensureHistorianTargetVariable(objectPath, rule, compiled);
    }

    private static void validateWindowBucket(String windowBucket) {
        VariableHistoryService.parseBucket(windowBucket);
    }

    private void ensureHistorianTargetVariable(
            String objectPath,
            BindingRule rule,
            AnalyticsTagDefinition compiled
    ) {
        String variableName = rule.target().variableName();
        PlatformObject object = objectManager.require(objectPath);
        if (object.getVariable(variableName).isPresent()) {
            return;
        }
        objectManager.createVariable(
                objectPath,
                variableName,
                DOUBLE_VALUE_SCHEMA,
                true,
                true,
                DataRecord.single(DOUBLE_VALUE_SCHEMA, Map.of("value", 0.0)),
                false,
                null
        );
    }

    private Set<String> extensionHelperIds() {
        return extensionRegistry.registeredFunctions().stream()
                .map(AnalyticsExtensionRegistry.RegisteredAnalyticsFunction::helperId)
                .collect(Collectors.toUnmodifiableSet());
    }

    List<BindingRule> readRules(PlatformObject object) {
        return object.getVariable(BindingRulesConstants.RULES_VARIABLE)
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString)
                .filter(json -> !json.isBlank())
                .map(this::parseRules)
                .orElse(List.of());
    }

    private List<BindingRule> parseRules(String json) {
        try {
            List<BindingRuleDto> dtos = objectMapper.readValue(json, new TypeReference<>() {});
            return dtos.stream().map(BindingRuleDto::toRule).toList();
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid binding rules JSON: " + e.getMessage());
        }
    }

    private void writeRules(String objectPath, List<BindingRule> rules) {
        try {
            List<BindingRuleDto> dtos = rules.stream().map(BindingRuleDto::from).toList();
            String json = objectMapper.writeValueAsString(dtos);
            DataRecord record = DataRecord.single(RULES_SCHEMA, Map.of("value", json));
            objectManager.upsertSystemVariable(objectPath, BindingRulesConstants.RULES_VARIABLE, RULES_SCHEMA, record);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to persist binding rules", e);
        }
    }

    private List<BindingRule> normalizeRules(List<BindingRule> rules, boolean allowUnresolved) {
        List<BindingRule> normalized = new ArrayList<>();
        for (BindingRule rule : rules) {
            BindingActivators activators = normalizeActivators(rule.activators(), rule.expression());
            BindingRuleKind kind = rule.kind() != null ? rule.kind() : BindingRuleKind.REACTIVE;
            String windowBucket = blankToNull(rule.windowBucket());
            List<String> rollupBuckets = normalizeRollupBuckets(rule.rollupBuckets(), windowBucket);
            boolean softContext = allowUnresolved || UnresolvedBindingPlaceholders.present(rule);
            BindingTarget target = normalizeContextTarget(rule.target(), softContext);
            normalized.add(new BindingRule(
                    rule.id(),
                    rule.name(),
                    rule.enabled(),
                    rule.order(),
                    kind,
                    activators,
                    rule.condition(),
                    rule.expression(),
                    target,
                    windowBucket,
                    rollupBuckets,
                    rule.formulaRef(),
                    rule.formulaParams(),
                    rule.formulaScope(),
                    rule.formulaAppId(),
                    rule.author()
            ));
        }
        normalized.sort((left, right) -> Integer.compare(left.order(), right.order()));
        return normalized;
    }

    private static List<String> normalizeRollupBuckets(List<String> rollupBuckets, String windowBucket) {
        if (rollupBuckets != null && !rollupBuckets.isEmpty()) {
            return List.copyOf(rollupBuckets);
        }
        if (windowBucket == null || windowBucket.isBlank()) {
            return null;
        }
        return HistorianRollupBuckets.defaultForWindow(windowBucket);
    }

    /**
     * @param soft when true (blueprint sync/detach or unresolved placeholders), leave an invalid
     *             path as-is; strict live save still rejects via {@link #validateRule}.
     */
    private static BindingTarget normalizeContextTarget(BindingTarget target, boolean soft) {
        if (target == null || !target.isContext()) {
            return target;
        }
        try {
            String canonical = DashboardContextSupport.normalizeContextTargetPath(target.path());
            if (canonical.equals(target.path())) {
                return target;
            }
            return new BindingTarget(
                    target.kind(),
                    target.variableName(),
                    target.field(),
                    canonical,
                    target.eventName(),
                    target.ref()
            );
        } catch (IllegalArgumentException ex) {
            if (soft) {
                return target;
            }
            throw ex;
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static BindingActivators normalizeActivators(BindingActivators activators, String expression) {
        String onEvent = activators.onEvent();
        if (onEvent != null) {
            onEvent = onEvent.trim();
            if (onEvent.isBlank()) {
                onEvent = null;
            }
        }
        String onEventRef = activators.onEventRef();
        if (onEventRef != null) {
            onEventRef = onEventRef.trim();
            if (onEventRef.isBlank()) {
                onEventRef = null;
            }
        }
        if (activators.periodicMs() < 0) {
            throw new IllegalArgumentException("periodicMs must not be negative");
        }
        long periodicMs = activators.periodicMs();
        if (!Objects.equals(onEvent, activators.onEvent())
                || !Objects.equals(onEventRef, activators.onEventRef())
                || periodicMs != activators.periodicMs()) {
            activators = new BindingActivators(
                    activators.onStartup(),
                    activators.onVariableChange(),
                    onEvent,
                    periodicMs,
                    activators.asyncFlag(),
                    activators.onContextChangeFlag(),
                    onEventRef
            );
        }
        if (activators.onVariableChange().isEmpty()
                && !activators.onStartup()
                && !activators.onContextChange()
                && !activators.hasPeriodicSchedule()
                && (activators.onEvent() == null || activators.onEvent().isBlank())
                && (activators.onEventRef() == null || activators.onEventRef().isBlank())) {
            activators = defaultActivators("", expression);
        }
        return activators;
    }

    private record BindingRuleDto(
            String id,
            String name,
            boolean enabled,
            int order,
            String kind,
            BindingActivatorsDto activators,
            String condition,
            String expression,
            BindingTargetDto target,
            String windowBucket,
            List<String> rollupBuckets,
            String formulaRef,
            Map<String, String> formulaParams,
            String formulaScope,
            String formulaAppId,
            String author
    ) {
        static BindingRuleDto from(BindingRule rule) {
            return new BindingRuleDto(
                    rule.id(),
                    rule.name(),
                    rule.enabled(),
                    rule.order(),
                    rule.kind().name().toLowerCase(Locale.ROOT),
                    BindingActivatorsDto.from(rule.activators()),
                    rule.condition(),
                    rule.expression(),
                    new BindingTargetDto(
                            rule.target().kind(),
                            rule.target().variableName(),
                            rule.target().field(),
                            rule.target().path(),
                            rule.target().eventName(),
                            rule.target().ref()
                    ),
                    rule.windowBucket(),
                    rule.rollupBuckets(),
                    rule.formulaRef(),
                    rule.formulaParams(),
                    rule.formulaScope(),
                    rule.formulaAppId(),
                    rule.author()
            );
        }

        BindingRule toRule() {
            BindingRuleKind parsedKind = BindingRuleKind.REACTIVE;
            if (kind != null && !kind.isBlank()) {
                parsedKind = BindingRuleKind.valueOf(kind.trim().toUpperCase(Locale.ROOT));
            }
            return new BindingRule(
                    id,
                    name,
                    enabled,
                    order,
                    parsedKind,
                    activators != null ? activators.toActivators() : null,
                    condition,
                    expression,
                    new BindingTarget(
                            target.kind(),
                            target.variableName(),
                            target.field(),
                            target.path(),
                            target.eventName(),
                            target.ref()
                    ),
                    windowBucket,
                    rollupBuckets,
                    formulaRef,
                    formulaParams,
                    formulaScope,
                    formulaAppId,
                    author
            );
        }
    }

    private record BindingActivatorsDto(
            boolean onStartup,
            List<BindingVariableRefDto> onVariableChange,
            String onEvent,
            long periodicMs,
            Boolean async,
            Boolean onContextChange,
            String onEventRef
    ) {
        static BindingActivatorsDto from(BindingActivators activators) {
            return new BindingActivatorsDto(
                    activators.onStartup(),
                    activators.onVariableChange().stream().map(BindingVariableRefDto::from).toList(),
                    activators.onEvent(),
                    activators.periodicMs(),
                    activators.async(),
                    activators.onContextChange(),
                    activators.onEventRef()
            );
        }

        BindingActivators toActivators() {
            List<BindingVariableRef> refs = onVariableChange != null
                    ? onVariableChange.stream().map(BindingVariableRefDto::toRef).toList()
                    : List.of();
            return new BindingActivators(
                    onStartup,
                    refs,
                    onEvent,
                    periodicMs,
                    async != null && async,
                    onContextChange != null && onContextChange,
                    onEventRef
            );
        }
    }

    private record BindingVariableRefDto(String objectPath, String variableName, String ref) {
        static BindingVariableRefDto from(BindingVariableRef ref) {
            return new BindingVariableRefDto(ref.objectPath(), ref.variableName(), ref.ref());
        }

        BindingVariableRef toRef() {
            return new BindingVariableRef(objectPath, variableName, ref);
        }
    }

    private record BindingTargetDto(
            String kind,
            String variableName,
            String field,
            String path,
            String eventName,
            String ref
    ) {
    }
}
