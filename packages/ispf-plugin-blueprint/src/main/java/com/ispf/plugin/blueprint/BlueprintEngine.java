package com.ispf.plugin.blueprint;

import com.ispf.core.object.BlueprintContribution;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.Variable;
import com.ispf.core.binding.BindingRulesConstants;
import com.ispf.expression.ExpressionEngine;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Core engine for blueprint lifecycle — create, apply, instantiate, template export.
 */
public class BlueprintEngine {

    /** Parameter holding the tenant that owns a blueprint; absent for platform blueprints. */
    public static final String OWNER_TENANT_PARAM = "ownerTenantId";

    private final BlueprintRegistry registry;
    private final ObjectTree objectTree;
    private final ExpressionEngine expressionEngine;
    private final List<BlueprintAttachment> attachments = new CopyOnWriteArrayList<>();

    public BlueprintEngine(
            BlueprintRegistry registry,
            ObjectTree objectTree,
            ExpressionEngine expressionEngine
    ) {
        this.registry = registry;
        this.objectTree = objectTree;
        this.expressionEngine = expressionEngine;
    }

    public BlueprintDefinition createBlueprint(BlueprintDefinition model) {
        requireGlobalCatalogScope();
        validateBlueprintType(model);
        ensureCatalogContainers();
        releaseOrphanedName(model.name());
        BlueprintDefinition stored = registry.register(model);
        registerBlueprintObject(stored);
        if (stored.type() == BlueprintType.SINGLETON) {
            ensureSingletonInstance(stored);
        }
        return stored;
    }

    public BlueprintDefinition updateBlueprint(BlueprintDefinition model) {
        requireGlobalCatalogScope();
        validateBlueprintType(model);
        ensureCatalogContainers();
        BlueprintDefinition stored = registry.update(model);
        registerBlueprintObject(stored);
        if (stored.type() == BlueprintType.SINGLETON) {
            syncSingletonInstance(stored);
        }
        return stored;
    }

    /**
     * The catalog ({@code root.platform.*-blueprints} and the registry) is shared by every tenant; a tenant-scoped
     * caller (request, bundle install, agent tool) must not change it. Checked before the registry is touched.
     */
    private static void requireGlobalCatalogScope() {
        if (ObjectTreeTenantContext.current().isTenant()) {
            throw new BlueprintException("The blueprint catalog is global; tenant users cannot change it");
        }
    }

    /**
     * Drops catalog blueprints whose tree node was removed with {@code path} or under it.
     * The caller deletes the persisted definition rows.
     */
    public List<BlueprintDefinition> removeDefinitionsForDeletedPath(String path) {
        if (path == null || path.isBlank()) {
            return List.of();
        }
        String prefix = path + ".";
        List<BlueprintDefinition> removed = new ArrayList<>();
        for (BlueprintDefinition model : List.copyOf(registry.all())) {
            if (model.systemIntrinsic()) {
                continue;
            }
            String catalogPath = model.catalogObjectPath();
            if (!path.equals(catalogPath) && !catalogPath.startsWith(prefix)) {
                continue;
            }
            deleteBlueprint(model.id());
            removed.add(model);
        }
        return removed;
    }

    public void deleteBlueprint(String blueprintId) {
        requireGlobalCatalogScope();
        registry.delete(blueprintId);
        attachments.removeIf(a -> a.blueprintId().equals(blueprintId));
    }

    /** Removes in-memory attachment records for a deleted object path and its descendants ({@code objectPath.*}). */
    public void removeAttachmentsForDeletedSubtree(String objectPath) {
        if (objectPath == null || objectPath.isBlank()) {
            return;
        }
        String descendantPrefix = objectPath + ".";
        attachments.removeIf(a -> objectPath.equals(a.objectPath()) || a.objectPath().startsWith(descendantPrefix));
    }

    /**
     * Merges blueprint variables, events, functions into an existing object (MIXIN / manual apply).
     * Binding rules are merged separately via {@code BlueprintBindingRulesMerger} in ispf-server.
     */
    public BlueprintApplyResult applyBlueprint(String blueprintId, String targetPath) {
        BlueprintDefinition model = registry.requireById(blueprintId);
        if (SystemIntrinsicBlueprints.isIntrinsic(model)) {
            return applyIntrinsicStructure(model, targetPath);
        }
        PlatformObject target = objectTree.require(targetPath);
        assertSuitable(model, target);
        BlueprintDefinition effective = flattenInheritance(model);
        List<BlueprintMergeWarning> warnings = new ArrayList<>();
        mergeModelIntoObject(effective, target, model.parameters(), warnings);
        target.addAppliedBlueprintId(model.id());
        target.putBlueprintContribution(model.id(), contributionFromModel(effective));
        BlueprintAttachment attachment = recordAttachment(model, targetPath);
        return new BlueprintApplyResult(attachment, warnings);
    }

    /**
     * Removes owned contributions of a blueprint from the target object (ADR-0058).
     * Binding rules must be removed by the server-side merger using {@link BlueprintDetachResult#removedBindingRuleIds()}.
     */
    public BlueprintDetachResult detachBlueprint(String blueprintId, String targetPath) {
        BlueprintDefinition model = registry.requireById(blueprintId);
        PlatformObject target = objectTree.require(targetPath);
        if (!target.appliedBlueprintIds().contains(blueprintId)
                && target.blueprintContribution(blueprintId).isEmpty()) {
            return new BlueprintDetachResult(
                    blueprintId, targetPath, List.of(), List.of(), List.of(), List.of(), List.of(), false
            );
        }

        List<String> removedVars = new ArrayList<>();
        List<String> removedEvents = new ArrayList<>();
        List<String> removedFunctions = new ArrayList<>();
        List<String> removedBindings = new ArrayList<>();
        List<String> skipped = new ArrayList<>();

        Optional<BlueprintContribution> owned = target.blueprintContribution(blueprintId);
        if (owned.isPresent()) {
            BlueprintContribution contribution = owned.get();
            for (String name : contribution.variables()) {
                Optional<String> owner = target.ownerOfVariable(name);
                if (owner.isPresent() && !owner.get().equals(blueprintId)) {
                    skipped.add("variable:" + name);
                    continue;
                }
                if (target.getVariable(name).isPresent()) {
                    target.removeVariable(name);
                    removedVars.add(name);
                }
            }
            for (String name : contribution.events()) {
                Optional<String> owner = target.ownerOfEvent(name);
                if (owner.isPresent() && !owner.get().equals(blueprintId)) {
                    skipped.add("event:" + name);
                    continue;
                }
                if (target.events().containsKey(name)) {
                    target.removeEvent(name);
                    removedEvents.add(name);
                }
            }
            for (String name : contribution.functions()) {
                Optional<String> owner = target.ownerOfFunction(name);
                if (owner.isPresent() && !owner.get().equals(blueprintId)) {
                    skipped.add("function:" + name);
                    continue;
                }
                if (target.functions().containsKey(name)) {
                    target.removeFunction(name);
                    removedFunctions.add(name);
                }
            }
            for (String ruleId : contribution.bindingRuleIds()) {
                Optional<String> owner = target.ownerOfBindingRule(ruleId);
                if (owner.isPresent() && !owner.get().equals(blueprintId)) {
                    skipped.add("binding:" + ruleId);
                    continue;
                }
                removedBindings.add(ruleId);
            }
        } else {
            // Legacy apply (no ownership manifest): never hard-delete by model name —
            // only drop attachment / appliedBlueprintIds. Callers can re-apply then detach.
            BlueprintContribution fromModel = contributionFromModel(flattenInheritance(model));
            for (String name : fromModel.variables()) {
                skipped.add("variable:" + name + ":no-ownership");
            }
            for (String name : fromModel.events()) {
                skipped.add("event:" + name + ":no-ownership");
            }
            for (String name : fromModel.functions()) {
                skipped.add("function:" + name + ":no-ownership");
            }
            for (String ruleId : fromModel.bindingRuleIds()) {
                skipped.add("binding:" + ruleId + ":no-ownership");
            }
        }

        target.removeAppliedBlueprintId(blueprintId);
        target.removeBlueprintContribution(blueprintId);
        attachments.removeIf(a -> a.blueprintId().equals(blueprintId) && a.objectPath().equals(targetPath));
        return new BlueprintDetachResult(
                blueprintId,
                targetPath,
                removedVars,
                removedEvents,
                removedFunctions,
                removedBindings,
                skipped,
                true
        );
    }

    public static BlueprintContribution contributionFromModel(BlueprintDefinition model) {
        List<String> vars = model.variables().stream().map(BlueprintVariableDefinition::name).toList();
        List<String> events = model.events().stream().map(EventDescriptor::name).toList();
        List<String> functions = model.functions().stream().map(FunctionDescriptor::name).toList();
        List<String> bindings = model.bindingRules().stream().map(BlueprintBindingRule::id).toList();
        return new BlueprintContribution(vars, events, functions, bindings);
    }

    /** Public suitability check for reevaluation (ADR-0058). */
    public boolean isSuitable(BlueprintDefinition model, PlatformObject target) {
        return isSuitableForAutoApply(model, target);
    }

    public boolean isObjectTypeMatch(BlueprintDefinition model, PlatformObject target) {
        return isObjectTypeCompatible(model, target);
    }

    /**
     * Merges a system-intrinsic schema into an object without catalog attachment or {@code appliedBlueprintIds}.
     */
    public BlueprintApplyResult applyIntrinsicStructure(BlueprintDefinition model, String targetPath) {
        PlatformObject target = objectTree.require(targetPath);
        List<BlueprintMergeWarning> warnings = new ArrayList<>();
        mergeModelIntoObject(flattenInheritance(model), target, model.parameters(), warnings);
        return new BlueprintApplyResult(null, warnings);
    }

    public void applyIntrinsicStructureByName(String blueprintName, String targetPath) {
        registry.findByName(blueprintName).ifPresent(model -> applyIntrinsicStructure(model, targetPath));
    }

    public void removeIntrinsicCatalogNodes() {
        for (String name : SystemIntrinsicBlueprints.NAMES) {
            removeCatalogNodeIfPresent(BlueprintCatalogRoots.MIXIN + "." + name);
        }
    }

    private void removeCatalogNodeIfPresent(String path) {
        if (objectTree.findByPath(path).isPresent()) {
            objectTree.delete(path);
        }
    }

    /**
     * Creates a new child object from a blueprint (INSTANCE / SINGLETON semantics).
     */
    public BlueprintApplyResult instantiateBlueprint(
            String blueprintId,
            String parentPath,
            String instanceName,
            Map<String, String> parameters
    ) {
        BlueprintDefinition model = registry.requireById(blueprintId);
        if (model.type() == BlueprintType.MIXIN) {
            throw new BlueprintException("Mixin Blueprints cannot be instantiated as child objects. Use apply instead.");
        }
        if (model.type() == BlueprintType.SINGLETON) {
            throw new BlueprintException(
                    "Singleton Blueprints use a fixed singleton instance. Open the instance path instead of instantiate."
            );
        }

        String fullPath = objectTree.resolveChildPath(parentPath, instanceName);
        if (objectTree.findByPath(fullPath).isPresent()) {
            throw new BlueprintException("Object already exists: " + fullPath);
        }

        ObjectType objectType = model.targetObjectType() != null
                ? model.targetObjectType()
                : ObjectType.CUSTOM;

        PlatformObject instance = new PlatformObject(
                UUID.randomUUID().toString(),
                fullPath,
                objectType,
                instanceName,
                model.description(),
                model.id()
        );
        objectTree.register(instance);
        BlueprintDefinition effective = flattenInheritance(model);
        List<BlueprintMergeWarning> warnings = new ArrayList<>();
        mergeModelIntoObject(effective, instance, parameters, warnings);
        instance.addAppliedBlueprintId(model.id());
        instance.putBlueprintContribution(model.id(), contributionFromModel(effective));

        BlueprintAttachment attachment = recordAttachment(model, fullPath);
        return new BlueprintApplyResult(attachment, warnings);
    }

    public PlatformObject ensureSingletonInstance(BlueprintDefinition model) {
        if (model.type() != BlueprintType.SINGLETON) {
            throw new BlueprintException("ensureSingletonInstance requires SINGLETON blueprint");
        }
        String instancePath = singletonInstancePath(model);
        PlatformObject instance = objectTree.findByPath(instancePath).orElseGet(() -> {
            ensureParentForSingletonPath(instancePath);
            ObjectType objectType = model.targetObjectType() != null
                    ? model.targetObjectType()
                    : ObjectType.CUSTOM;
            PlatformObject created = new PlatformObject(
                    UUID.randomUUID().toString(),
                    instancePath,
                    objectType,
                    model.name(),
                    model.description(),
                    model.id()
            );
            objectTree.register(created);
            return created;
        });
        BlueprintDefinition effective = flattenInheritance(model);
        List<BlueprintMergeWarning> warnings = new ArrayList<>();
        mergeModelIntoObject(effective, instance, model.parameters(), warnings);
        instance.addAppliedBlueprintId(model.id());
        instance.putBlueprintContribution(model.id(), contributionFromModel(effective));
        recordAttachment(model, instancePath);
        return instance;
    }

    private void syncSingletonInstance(BlueprintDefinition model) {
        ensureSingletonInstance(model);
    }

    /**
     * Live singleton path: by default the catalog node itself
     * ({@code root.platform.singleton-blueprints.{name}}), which carries application logic.
     * Override with {@code parameters.singletonInstancePath} when needed.
     */
    public static String singletonInstancePath(BlueprintDefinition model) {
        String configured = model.parameters().get("singletonInstancePath");
        if (configured != null && !configured.isBlank()) {
            return configured.trim();
        }
        return model.catalogObjectPath();
    }

    private void ensureParentForSingletonPath(String instancePath) {
        int lastDot = instancePath.lastIndexOf('.');
        if (lastDot <= 0) {
            throw new BlueprintException("Invalid singleton instance path: " + instancePath);
        }
        String parentPath = instancePath.substring(0, lastDot);
        if (parentPath.equals(BlueprintCatalogRoots.INSTANCES)
                || parentPath.startsWith(BlueprintCatalogRoots.INSTANCES + ".")) {
            ensureInstancesContainer();
        }
        if (objectTree.findByPath(parentPath).isEmpty()) {
            throw new BlueprintException("Singleton instance parent missing: " + parentPath);
        }
    }

    /**
     * Creates a blueprint definition by snapshotting an existing object (variables/events/functions only).
     */
    public BlueprintDefinition createFromObject(
            String sourcePath,
            String blueprintName,
            String description,
            BlueprintType type
    ) {
        return createBlueprint(draftFromObject(sourcePath, blueprintName, description, type));
    }

    /**
     * Snapshot of an object as a blueprint that is not registered yet.
     * The caller validates the snapshot, then {@link #createBlueprint(BlueprintDefinition)}.
     */
    public BlueprintDefinition draftFromObject(
            String sourcePath,
            String blueprintName,
            String description,
            BlueprintType type
    ) {
        PlatformObject source = objectTree.require(sourcePath);
        List<BlueprintVariableDefinition> variables = source.variables().values().stream()
                .filter(v -> !BindingRulesConstants.isReservedVariable(v.name()))
                .map(v -> BlueprintVariableDefinition.of(
                        v.name(),
                        "",
                        "default",
                        v.schema(),
                        v.readable(),
                        v.writable(),
                        v.value().orElse(null),
                        v.historyEnabled(),
                        v.historyRetentionDays().orElse(null)
                ))
                .toList();

        BlueprintDefinition model = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                blueprintName,
                description != null ? description : "Created from " + sourcePath,
                type,
                source.type(),
                "",
                variables,
                new ArrayList<>(source.events().values()),
                new ArrayList<>(source.functions().values()),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        return model;
    }

    /**
     * Applies Mixin Blueprints with a non-blank applicability (CEL) expression that evaluates to true.
     */
    public List<BlueprintApplyResult> applyMixinBlueprints(String targetPath) {
        PlatformObject target = objectTree.require(targetPath);
        List<BlueprintApplyResult> applied = new ArrayList<>();
        for (BlueprintDefinition model : registry.all()) {
            if (model.type() != BlueprintType.MIXIN) {
                continue;
            }
            if (SystemIntrinsicBlueprints.isIntrinsic(model)) {
                continue;
            }
            if (target.appliedBlueprintIds().contains(model.id())) {
                continue;
            }
            if (!isSuitableForAutoApply(model, target)) {
                continue;
            }
            applied.add(applyBlueprint(model.id(), targetPath));
        }
        return applied;
    }

    public void restoreAttachmentsFromObjects() {
        attachments.clear();
        for (PlatformObject node : objectTree.all()) {
            if (BlueprintCatalogRoots.isDefinitionPath(node.path())) {
                continue;
            }
            for (String modelId : node.appliedBlueprintIds()) {
                registry.findById(modelId).ifPresent(model ->
                        recordAttachment(model, node.path())
                );
            }
        }
    }

    public List<BlueprintAttachment> attachments() {
        return List.copyOf(attachments);
    }

    public List<BlueprintAttachment> attachmentsForObject(String objectPath) {
        return attachments.stream()
                .filter(a -> a.objectPath().equals(objectPath))
                .toList();
    }

    public void refreshBlueprintCatalogNodes() {
        ensureCatalogContainers();
        removeIntrinsicCatalogNodes();
        for (BlueprintDefinition model : registry.all()) {
            if (!SystemIntrinsicBlueprints.isIntrinsic(model)) {
                registerBlueprintObject(model);
            }
        }
    }

    public boolean isBlueprintCatalogPath(String path) {
        return BlueprintCatalogRoots.isCatalogPath(path);
    }

    private BlueprintAttachment recordAttachment(BlueprintDefinition model, String targetPath) {
        BlueprintAttachment attachment = new BlueprintAttachment(
                UUID.randomUUID().toString(),
                model.id(),
                model.name(),
                model.type(),
                targetPath,
                Instant.now()
        );
        attachments.removeIf(a -> a.blueprintId().equals(model.id()) && a.objectPath().equals(targetPath));
        attachments.add(attachment);
        return attachment;
    }

    public void ensureCatalogContainers() {
        ensureCatalogContainer(BlueprintCatalogRoots.MIXIN, "Mixin Blueprints", "Mixin blueprints applied to existing objects");
        ensureCatalogContainer(BlueprintCatalogRoots.INSTANCE, "Instance Types", "Blueprints for new object instances");
        ensureCatalogContainer(BlueprintCatalogRoots.SINGLETON, "Singleton Blueprints",
                "Singleton live hubs with application logic");
        ensureInstancesContainer();
    }

    private void ensureInstancesContainer() {
        if (objectTree.findByPath(BlueprintCatalogRoots.INSTANCES).isEmpty()) {
            objectTree.register(new PlatformObject(
                    UUID.randomUUID().toString(),
                    BlueprintCatalogRoots.INSTANCES,
                    ObjectType.CUSTOM,
                    "Instances",
                    "User-created object instances (devices, meters, …)",
                    null
            ));
        }
    }

    /**
     * A deleted catalog node leaves the definition in memory. The same name may be created again.
     * A definition whose node is still in the tree keeps the name. The catalog is global, so the node is looked up
     * outside any tenant scope: a tenant caller must not see a live global node as missing.
     * The caller deletes the persisted row for the returned definition.
     */
    public Optional<BlueprintDefinition> releaseOrphanedName(String name) {
        Optional<BlueprintDefinition> existing = registry.findByName(name);
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        BlueprintDefinition model = existing.get();
        boolean catalogNodePresent = ObjectTreeTenantContext.callUnscoped(
                () -> objectTree.findByPath(model.catalogObjectPath()).isPresent());
        if (model.systemIntrinsic() || catalogNodePresent) {
            throw new BlueprintException("Model already exists: " + name);
        }
        deleteBlueprint(model.id());
        return Optional.of(model);
    }

    private void ensureCatalogContainer(String path, String displayName, String description) {
        if (objectTree.findByPath(path).isEmpty()) {
            String parentPath = path.substring(0, path.lastIndexOf('.'));
            if (objectTree.findByPath(parentPath).isEmpty()) {
                throw new BlueprintException("Catalog parent object missing: " + parentPath);
            }
            objectTree.register(new PlatformObject(
                    UUID.randomUUID().toString(),
                    path,
                    ObjectType.BLUEPRINT,
                    displayName,
                    description,
                    null
            ));
        }
    }

    private void registerBlueprintObject(BlueprintDefinition model) {
        if (SystemIntrinsicBlueprints.isIntrinsic(model)) {
            removeCatalogNodeIfPresent(model.catalogObjectPath());
            return;
        }
        ensureCatalogContainers();
        String path = model.catalogObjectPath();

        PlatformObject modelObject = objectTree.findByPath(path).orElseGet(() -> {
            PlatformObject node = new PlatformObject(
                    UUID.randomUUID().toString(),
                    path,
                    ObjectType.BLUEPRINT,
                    model.name(),
                    model.description(),
                    model.id()
            );
            objectTree.register(node);
            return node;
        });

        modelObject.updateInfo(model.name(), model.description());

        modelObject.addVariable(new Variable(
                BlueprintCatalogMetadata.BLUEPRINT_TYPE,
                com.ispf.core.model.DataSchema.builder(BlueprintCatalogMetadata.BLUEPRINT_TYPE).field("value", com.ispf.core.model.FieldType.STRING).build(),
                true,
                false,
                com.ispf.core.model.DataRecord.single(
                        com.ispf.core.model.DataSchema.builder(BlueprintCatalogMetadata.BLUEPRINT_TYPE).field("value", com.ispf.core.model.FieldType.STRING).build(),
                        Map.of("value", model.type().name())
                )
        ));
        modelObject.addVariable(new Variable(
                BlueprintCatalogMetadata.SUITABILITY_EXPRESSION,
                com.ispf.core.model.DataSchema.builder("expr").field("value", com.ispf.core.model.FieldType.STRING).build(),
                true,
                true,
                com.ispf.core.model.DataRecord.single(
                        com.ispf.core.model.DataSchema.builder("expr").field("value", com.ispf.core.model.FieldType.STRING).build(),
                        Map.of("value", model.suitabilityExpression())
                )
        ));
    }

    /**
     * Resolves {@code extendsBlueprintId} from root ancestor down to {@code model}, rejecting cycles.
     */
    public List<BlueprintDefinition> resolveInheritanceChain(BlueprintDefinition model) {
        return resolveInheritanceChain(model, registry);
    }

    public static List<BlueprintDefinition> resolveInheritanceChain(
            BlueprintDefinition model,
            BlueprintRegistry registry
    ) {
        if (model == null) {
            return List.of();
        }
        if (registry == null) {
            return List.of(model);
        }
        Set<String> visitedIds = new LinkedHashSet<>();
        List<BlueprintDefinition> leafToRoot = new ArrayList<>();
        BlueprintDefinition current = model;
        while (current != null) {
            if (!visitedIds.add(current.id())) {
                throw new BlueprintException("Blueprint inheritance cycle detected involving: " + current.name());
            }
            leafToRoot.add(current);
            String parentRef = current.parameters().get("extendsBlueprintId");
            if (parentRef == null || parentRef.isBlank()) {
                break;
            }
            if (parentRef.equals(current.id()) || parentRef.equals(current.name())) {
                throw new BlueprintException("Blueprint inheritance cycle detected involving: " + current.name());
            }
            String ref = parentRef;
            BlueprintDefinition child = current;
            current = registry.findById(ref)
                    .or(() -> registry.findByName(ref))
                    .filter(parent -> mayExtend(child, parent))
                    .orElseThrow(() -> new BlueprintException("Parent model not found: " + ref));
        }
        Collections.reverse(leafToRoot);
        return List.copyOf(leafToRoot);
    }

    /**
     * Flattens inherited {@code variables}, {@code events}, {@code functions}, and {@code bindingRules}
     * from {@code extendsBlueprintId} ancestors so child definitions override parent definitions cleanly
     * before merging into a live object.
     */
    public BlueprintDefinition flattenInheritance(BlueprintDefinition model) {
        return flattenInheritance(model, registry);
    }

    public static BlueprintDefinition flattenInheritance(BlueprintDefinition model, BlueprintRegistry registry) {
        List<BlueprintDefinition> chain = resolveInheritanceChain(model, registry);
        if (chain.size() <= 1) {
            return model;
        }
        Map<String, BlueprintVariableDefinition> varsByName = new LinkedHashMap<>();
        Map<String, EventDescriptor> eventsByName = new LinkedHashMap<>();
        Map<String, FunctionDescriptor> functionsByName = new LinkedHashMap<>();
        Map<String, BlueprintBindingRule> rulesById = new LinkedHashMap<>();
        for (BlueprintDefinition step : chain) {
            for (BlueprintVariableDefinition v : step.variables()) {
                varsByName.put(v.name(), v);
            }
            for (EventDescriptor e : step.events()) {
                eventsByName.put(e.name(), e);
            }
            for (FunctionDescriptor f : step.functions()) {
                functionsByName.put(f.name(), f);
            }
            for (BlueprintBindingRule r : step.bindingRules()) {
                rulesById.put(r.id(), r);
            }
        }
        return new BlueprintDefinition(
                model.id(),
                model.name(),
                model.description(),
                model.type(),
                model.targetObjectType(),
                model.suitabilityExpression(),
                new ArrayList<>(varsByName.values()),
                new ArrayList<>(eventsByName.values()),
                new ArrayList<>(functionsByName.values()),
                new ArrayList<>(rulesById.values()),
                model.sqlBindings(),
                model.alertRules(),
                model.parameters(),
                model.createdAt(),
                model.updatedAt()
        );
    }

    private void mergeModelIntoObject(
            BlueprintDefinition model,
            PlatformObject target,
            @SuppressWarnings("UnusedVariable") Map<String, String> parameters,
            List<BlueprintMergeWarning> warnings
    ) {
        String previousBlueprintId = target.lastAppliedBlueprintId();
        for (BlueprintVariableDefinition varDef : model.variables()) {
            Optional<Variable> existingOpt = target.getVariable(varDef.name());
            if (existingOpt.isPresent()) {
                if (!Optional.of(model.id()).equals(target.ownerOfVariable(varDef.name()))) {
                    warnings.add(new BlueprintMergeWarning(
                            BlueprintMergeWarning.KIND_VARIABLE,
                            varDef.name(),
                            previousBlueprintId,
                            model.id()
                    ));
                }
                Variable merged = existingOpt.get().withMergedBlueprintDefinition(
                        varDef.schema(),
                        varDef.readable(),
                        varDef.writable(),
                        varDef.defaultValue(),
                        varDef.historyEnabled(),
                        varDef.historyRetentionDays()
                );
                target.addVariable(merged);
            } else {
                Variable variable = new Variable(
                        varDef.name(),
                        varDef.schema(),
                        varDef.readable(),
                        varDef.writable(),
                        varDef.defaultValue(),
                        varDef.historyEnabled(),
                        varDef.historyRetentionDays()
                );
                target.addVariable(variable);
            }
        }
        for (EventDescriptor event : model.events()) {
            EventDescriptor existing = target.events().get(event.name());
            if (existing != null && !Optional.of(model.id()).equals(target.ownerOfEvent(event.name()))) {
                warnings.add(new BlueprintMergeWarning(
                        BlueprintMergeWarning.KIND_EVENT,
                        event.name(),
                        previousBlueprintId,
                        model.id()
                ));
            }
            EventDescriptor toAdd = (existing != null
                    && event.invokeRoles().isEmpty()
                    && !existing.invokeRoles().isEmpty())
                    ? new EventDescriptor(
                            event.name(),
                            event.description(),
                            event.payloadSchema(),
                            event.level(),
                            existing.invokeRoles()
                    )
                    : event;
            target.addEvent(toAdd);
        }
        for (FunctionDescriptor function : model.functions()) {
            FunctionDescriptor existing = target.functions().get(function.name());
            if (existing != null && !Optional.of(model.id()).equals(target.ownerOfFunction(function.name()))) {
                warnings.add(new BlueprintMergeWarning(
                        BlueprintMergeWarning.KIND_FUNCTION,
                        function.name(),
                        previousBlueprintId,
                        model.id()
                ));
            }
            FunctionDescriptor toAdd = (existing != null
                    && function.invokeRoles().isEmpty()
                    && !existing.invokeRoles().isEmpty())
                    ? new FunctionDescriptor(
                            function.name(),
                            function.description(),
                            function.inputSchema(),
                            function.outputSchema(),
                            function.sourceType(),
                            function.sourceBody(),
                            function.dataSourcePath(),
                            function.version(),
                            existing.invokeRoles(),
                            function.owner(),
                            function.runAs()
                    )
                    : function;
            target.addFunction(toAdd);
        }
    }

    private void validateBlueprintType(BlueprintDefinition model) {
        if (model.type() == BlueprintType.MIXIN && model.targetObjectType() == null) {
            throw new BlueprintException("Mixin Blueprints require targetObjectType");
        }
        if (model.type() == BlueprintType.MIXIN
                && (!model.sqlBindings().isEmpty() || !model.alertRules().isEmpty())) {
            throw new BlueprintException("Mixin Blueprints cannot declare sqlBindings or alertRules");
        }
        if (model.type() == BlueprintType.INSTANCE && model.targetObjectType() == null) {
            throw new BlueprintException("INSTANCE blueprints require targetObjectType");
        }
        validateNoInheritanceCycle(model);
    }

    private void validateNoInheritanceCycle(BlueprintDefinition model) {
        String parentRef = model.parameters().get("extendsBlueprintId");
        if (parentRef == null || parentRef.isBlank()) {
            return;
        }
        if (parentRef.equals(model.id()) || parentRef.equals(model.name())) {
            throw new BlueprintException("Blueprint inheritance cycle detected involving: " + model.name());
        }
        Set<String> visitedIds = new LinkedHashSet<>();
        visitedIds.add(model.id());
        BlueprintDefinition child = model;
        String currentRef = parentRef;
        while (currentRef != null && !currentRef.isBlank()) {
            if (currentRef.equals(model.id()) || currentRef.equals(model.name())) {
                throw new BlueprintException("Blueprint inheritance cycle detected involving: " + model.name());
            }
            String ref = currentRef;
            Optional<BlueprintDefinition> nextOpt = registry.findById(ref).or(() -> registry.findByName(ref));
            if (nextOpt.isEmpty()) {
                // Allow forward parent references during multi-blueprint import; apply/instantiate still requires parent.
                return;
            }
            BlueprintDefinition next = nextOpt.get();
            if (!mayExtend(child, next)) {
                throw new BlueprintException("Parent model not found: " + ref);
            }
            if (!visitedIds.add(next.id()) || next.name().equals(model.name())) {
                throw new BlueprintException("Blueprint inheritance cycle detected involving: " + model.name());
            }
            child = next;
            currentRef = next.parameters().get("extendsBlueprintId");
        }
    }

    /** A blueprint inherits only from platform blueprints or from blueprints of its own tenant. */
    static boolean mayExtend(BlueprintDefinition child, BlueprintDefinition parent) {
        String parentOwner = ownerTenantId(parent);
        return parentOwner == null || parentOwner.equals(ownerTenantId(child));
    }

    public static String ownerTenantId(BlueprintDefinition model) {
        String owner = model.parameters() == null ? null : model.parameters().get(OWNER_TENANT_PARAM);
        return owner == null || owner.isBlank() ? null : owner.trim();
    }

    private void assertSuitable(BlueprintDefinition model, PlatformObject target) {
        if (!isObjectTypeCompatible(model, target)) {
            throw new BlueprintException("Blueprint " + model.name() + " is not suitable for object " + target.path());
        }
        if (!model.suitabilityExpression().isBlank() && !evaluateSuitabilityExpression(model, target)) {
            throw new BlueprintException(
                    "Blueprint " + model.name() + " applicability expression failed for object " + target.path()
            );
        }
    }

    private boolean isSuitableForAutoApply(BlueprintDefinition model, PlatformObject target) {
        if (!isObjectTypeCompatible(model, target)) {
            return false;
        }
        if (model.suitabilityExpression().isBlank()) {
            return false;
        }
        return evaluateSuitabilityExpression(model, target);
    }

    private boolean isObjectTypeCompatible(BlueprintDefinition model, PlatformObject target) {
        return model.targetObjectType() == null || target.type() == model.targetObjectType();
    }

    private boolean evaluateSuitabilityExpression(BlueprintDefinition model, PlatformObject target) {
        try {
            Object result = expressionEngine.evaluate(model.suitabilityExpression(), target);
            if (result instanceof Boolean bool) {
                return bool;
            }
            return Boolean.parseBoolean(String.valueOf(result));
        } catch (Exception e) {
            return false;
        }
    }
}
