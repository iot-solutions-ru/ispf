package com.ispf.server.plugin.blueprint;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.plugin.blueprint.BlueprintAttachment;
import com.ispf.plugin.blueprint.BlueprintAlertTemplate;
import com.ispf.plugin.blueprint.BlueprintCatalogRoots;
import com.ispf.plugin.blueprint.BlueprintBindingRule;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintException;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.plugin.blueprint.BlueprintSqlBindingTemplate;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.plugin.blueprint.BlueprintVariableDefinition;
import com.ispf.server.api.dto.ObjectDto;
import com.ispf.server.function.FunctionDeployAuthzService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.analytics.formula.AnalyticsFormula;
import com.ispf.server.platform.analytics.formula.AnalyticsFormulaService;
import com.ispf.server.plugin.blueprint.dto.BlueprintAttachmentDto;
import com.ispf.server.plugin.blueprint.dto.BlueprintDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * REST API for the Models plugin.
 */
@RestController
@RequestMapping("/api/v1/blueprints")
public class BlueprintController {

    private final BlueprintRegistry blueprintRegistry;
    private final BlueprintEngine blueprintEngine;
    private final ObjectManager objectManager;
    private final BlueprintPersistenceService blueprintPersistence;
    private final BlueprintMergeService blueprintMergeService;
    private final BlueprintApplicationService blueprintApplicationService;
    private final AnalyticsFormulaService analyticsFormulaService;
    private final BlueprintAnalyticsFormulaSupport blueprintAnalyticsFormulaSupport;
    private final BlueprintBindingRulesMerger blueprintBindingRulesMerger;
    private final BlueprintTenantOwnership ownership;
    private ObjectProvider<FunctionDeployAuthzService> functionDeployAuthzService;
    private BlueprintSaveValidator blueprintSaveValidator;

    @Autowired(required = false)
    void setBlueprintSaveValidator(BlueprintSaveValidator blueprintSaveValidator) {
        this.blueprintSaveValidator = blueprintSaveValidator;
    }

    public BlueprintController(
            BlueprintRegistry blueprintRegistry,
            BlueprintEngine blueprintEngine,
            ObjectManager objectManager,
            BlueprintPersistenceService blueprintPersistence,
            BlueprintMergeService blueprintMergeService,
            BlueprintApplicationService blueprintApplicationService,
            AnalyticsFormulaService analyticsFormulaService,
            BlueprintAnalyticsFormulaSupport blueprintAnalyticsFormulaSupport,
            BlueprintBindingRulesMerger blueprintBindingRulesMerger,
            BlueprintTenantOwnership ownership
    ) {
        this.blueprintRegistry = blueprintRegistry;
        this.blueprintEngine = blueprintEngine;
        this.objectManager = objectManager;
        this.blueprintPersistence = blueprintPersistence;
        this.blueprintMergeService = blueprintMergeService;
        this.blueprintApplicationService = blueprintApplicationService;
        this.analyticsFormulaService = analyticsFormulaService;
        this.blueprintAnalyticsFormulaSupport = blueprintAnalyticsFormulaSupport;
        this.blueprintBindingRulesMerger = blueprintBindingRulesMerger;
        this.ownership = ownership != null ? ownership : BlueprintTenantOwnership.NONE;
    }

    private void validateForSave(BlueprintDefinition model) {
        validateForSave(model, null);
    }

    private void validateForSave(BlueprintDefinition model, BlueprintDefinition existing) {
        if (blueprintSaveValidator != null) {
            blueprintSaveValidator.validate(model, existing);
        }
    }

    @Autowired(required = false)
    void setFunctionDeployAuthzService(ObjectProvider<FunctionDeployAuthzService> functionDeployAuthzService) {
        this.functionDeployAuthzService = functionDeployAuthzService;
    }

    /**
     * The blueprint catalog ({@code root.platform.*-blueprints}) is global: a tenant-scoped caller may use it but
     * not change it. Checked before anything is touched, so a refused request has no side effect.
     */
    private static void requireGlobalCatalogScope() {
        if (ObjectTreeTenantContext.current().isTenant()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "The blueprint catalog is global; tenant users cannot change it");
        }
    }

    @GetMapping
    public List<BlueprintDto> list() {
        String tenantId = ownership.callerTenantId();
        return blueprintRegistry.all().stream()
                .filter(model -> BlueprintTenantOwnership.isVisibleTo(model, tenantId))
                .map(BlueprintDto::from)
                .toList();
    }

    private BlueprintDefinition requireBlueprint(String id) {
        BlueprintDefinition model;
        try {
            model = blueprintRegistry.requireById(id);
        } catch (BlueprintException ex) {
            if (ex.getMessage() != null && ex.getMessage().startsWith("Model not found")) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Blueprint not found: " + id, ex);
            }
            throw ex;
        }
        return ownership.requireVisible(model, id);
    }

    private BlueprintDefinition requireModifiableBlueprint(String id) {
        return ownership.requireModifiable(requireBlueprint(id), id);
    }

    @GetMapping("/{id}")
    public BlueprintDto get(@PathVariable String id) {
        return BlueprintDto.from(requireBlueprint(id));
    }

    @GetMapping("/by-name/{name}")
    public BlueprintDto getByName(@PathVariable String name) {
        return blueprintRegistry.findByName(name)
                .filter(ownership::isVisible)
                .map(BlueprintDto::from)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Blueprint not found: " + name
                ));
    }

    @PostMapping
    public BlueprintDto create(@Valid @RequestBody CreateModelRequest request) {
        requireGlobalCatalogScope();
        Instant now = Instant.now();
        Map<String, String> parameters = ownership.withOwner(enrichParametersWithFormulaRefs(
                request.bindings(),
                request.parameters()
        ), null);
        String contextPath = request.type() == BlueprintType.SINGLETON
                ? "root.platform.singleton-blueprints." + request.name()
                : null;
        FunctionDeployAuthzService deployAuthz = functionDeployAuthzService != null
                ? functionDeployAuthzService.getIfAvailable()
                : null;
        List<FunctionDescriptor> functions = deployAuthz != null
                ? deployAuthz.prepareBlueprintFunctionsForSave(request.functions(), null, contextPath)
                : request.functions();
        BlueprintDefinition model = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                request.name(),
                request.description(),
                request.type(),
                request.targetObjectType(),
                request.suitabilityExpression(),
                request.variables(),
                request.events(),
                functions,
                request.bindings(),
                request.sqlBindings(),
                request.alertRules(),
                parameters,
                now,
                now
        );
        validateForSave(model);
        try {
            blueprintEngine.releaseOrphanedName(model.name())
                    .ifPresent(old -> blueprintPersistence.delete(old.id()));
            BlueprintDefinition created = blueprintEngine.createBlueprint(model);
            blueprintPersistence.persist(created, false);
            return BlueprintDto.from(created);
        } catch (BlueprintException e) {
            HttpStatus status = e.getMessage() != null && e.getMessage().contains("already exists")
                    ? HttpStatus.CONFLICT
                    : HttpStatus.BAD_REQUEST;
            throw new ResponseStatusException(status, e.getMessage());
        }
    }

    @PutMapping("/{id}")
    public BlueprintDto update(@PathVariable String id, @Valid @RequestBody UpdateModelRequest request) {
        requireGlobalCatalogScope();
        BlueprintDefinition existing = requireModifiableBlueprint(id);
        FunctionDeployAuthzService deployAuthz = functionDeployAuthzService != null
                ? functionDeployAuthzService.getIfAvailable()
                : null;
        BlueprintType effectiveType = request.type() != null ? request.type() : existing.type();
        String effectiveName = request.name() != null ? request.name() : existing.name();
        String contextPath = effectiveType == BlueprintType.SINGLETON
                ? "root.platform.singleton-blueprints." + effectiveName
                : null;
        List<FunctionDescriptor> functions = deployAuthz != null
                ? deployAuthz.prepareBlueprintFunctionsForSave(
                        request.functions() != null ? request.functions() : existing.functions(),
                        existing,
                        contextPath
                )
                : (request.functions() != null ? request.functions() : existing.functions());
        List<BlueprintBindingRule> bindings = request.bindings() != null ? request.bindings() : existing.bindings();
        Map<String, String> baseParameters = request.parameters() != null ? request.parameters() : existing.parameters();
        Map<String, String> parameters = ownership.withOwner(
                enrichParametersWithFormulaRefs(bindings, baseParameters),
                BlueprintTenantOwnership.ownerTenantId(existing)
        );
        BlueprintDefinition updated = new BlueprintDefinition(
                existing.id(),
                effectiveName,
                request.description() != null ? request.description() : existing.description(),
                effectiveType,
                request.targetObjectType() != null ? request.targetObjectType() : existing.targetObjectType(),
                request.suitabilityExpression() != null ? request.suitabilityExpression() : existing.suitabilityExpression(),
                request.variables() != null ? request.variables() : existing.variables(),
                request.events() != null ? request.events() : existing.events(),
                functions,
                bindings,
                request.sqlBindings() != null ? request.sqlBindings() : existing.sqlBindings(),
                request.alertRules() != null ? request.alertRules() : existing.alertRules(),
                parameters,
                existing.createdAt(),
                Instant.now()
        );
        validateForSave(updated, existing);
        try {
            BlueprintDefinition saved = blueprintEngine.updateBlueprint(updated);
            blueprintPersistence.persist(saved, false);
            if (saved.type() == BlueprintType.SINGLETON) {
                String instancePath = BlueprintEngine.singletonInstancePath(saved);
                objectManager.persistNodeTree(instancePath);
                blueprintApplicationService.syncJavaFunctions(instancePath);
            }
            return BlueprintDto.from(saved);
        } catch (BlueprintException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable String id) {
        requireGlobalCatalogScope();
        BlueprintDefinition existing = requireModifiableBlueprint(id);
        FunctionDeployAuthzService deployAuthz = functionDeployAuthzService != null
                ? functionDeployAuthzService.getIfAvailable()
                : null;
        if (deployAuthz != null) {
            deployAuthz.assertCanDeleteBlueprint(existing);
        }
        blueprintEngine.deleteBlueprint(id);
        blueprintPersistence.delete(id);
    }

    @PostMapping("/{id}/apply")
    public BlueprintAttachmentDto apply(
            @PathVariable String id,
            @RequestParam @NotBlank String objectPath
    ) {
        try {
            BlueprintDefinition model = requireBlueprint(id);
            assertManualMixinAllowed(model);
            BlueprintAttachmentDto attachment = BlueprintAttachmentDto.from(
                    blueprintApplicationService.applyBlueprintWithRules(id, objectPath)
            );
            return attachment;
        } catch (BlueprintException | IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @PostMapping("/{id}/instantiate")
    public ObjectDto instantiate(
            @PathVariable String id,
            @Valid @RequestBody InstantiateModelRequest request
    ) {
        requireBlueprint(id);
        try {
            blueprintApplicationService.instantiateWithRules(
                    id,
                    request.parentPath(),
                    request.instanceName(),
                    request.parameters() != null ? request.parameters() : Map.of()
            );
            String path = objectManager.tree().resolveChildPath(request.parentPath(), request.instanceName());
            return ObjectDto.from(
                    objectManager.require(path),
                    null,
                    com.ispf.server.plugin.blueprint.dto.AppliedBlueprintDto.resolve(
                            objectManager.require(path),
                            blueprintRegistry
                    )
            );
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @PostMapping("/from-object")
    public BlueprintDto createFromObject(@Valid @RequestBody CreateFromObjectRequest request) {
        requireGlobalCatalogScope();
        try {
            PlatformObject sourceObject = objectManager.require(request.sourcePath());
            FunctionDeployAuthzService deployAuthz = functionDeployAuthzService != null
                    ? functionDeployAuthzService.getIfAvailable()
                    : null;
            if (deployAuthz != null) {
                deployAuthz.assertCanCreateBlueprintFromObject(sourceObject);
            }
            BlueprintDefinition model = blueprintEngine.draftFromObject(
                    request.sourcePath(),
                    request.blueprintName(),
                    request.description(),
                    request.type() != null ? request.type() : BlueprintType.INSTANCE
            );
            model = blueprintBindingRulesMerger.captureFromObject(request.sourcePath(), model);
            model = withParameters(model, ownership.withOwner(model.parameters(), null));
            if (deployAuthz != null) {
                List<FunctionDescriptor> prepared = deployAuthz.prepareBlueprintFunctionsForSave(
                        model.functions(), null, request.sourcePath());
                model = new BlueprintDefinition(
                        model.id(), model.name(), model.description(), model.type(),
                        model.targetObjectType(), model.suitabilityExpression(),
                        model.variables(), model.events(), prepared,
                        model.bindingRules(), model.sqlBindings(), model.alertRules(),
                        model.parameters(), model.createdAt(), model.updatedAt()
                );
            }
            validateForSave(model);
            model = blueprintEngine.createBlueprint(model);
            blueprintPersistence.persist(model, false);
            objectManager.persistNodeTree(model.catalogObjectPath());
            return BlueprintDto.from(model);
        } catch (BlueprintException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @GetMapping("/attachments")
    public List<BlueprintAttachmentDto> attachments(@RequestParam(required = false) String objectPath) {
        List<BlueprintAttachment> list;
        if (objectPath != null && !objectPath.isBlank()) {
            objectManager.require(objectPath);
            list = blueprintEngine.attachmentsForObject(objectPath);
        } else {
            list = blueprintEngine.attachments();
        }
        return list.stream()
                .filter(attachment -> ObjectTreeTenantContext.isCanonicalVisible(attachment.objectPath()))
                .map(BlueprintAttachmentDto::from)
                .toList();
    }

    @PostMapping("/{id}/upgrade")
    public Map<String, Object> upgradeModel(
            @PathVariable String id,
            @RequestParam @NotBlank String targetPath,
            @RequestParam(required = false) String targetVersion
    ) {
        try {
            BlueprintDefinition model = requireBlueprint(id);
            assertManualMixinAllowed(model, targetPath);
            if (targetVersion != null && !targetVersion.isBlank()
                    && !targetVersion.equals(model.blueprintVersion())) {
                throw new BlueprintException(
                        "Model version mismatch: requested " + targetVersion + ", actual " + model.blueprintVersion()
                );
            }
            BlueprintAttachmentDto attachment = BlueprintAttachmentDto.from(
                    blueprintApplicationService.applyBlueprintWithRules(id, targetPath)
            );
            return Map.of(
                    "status", "OK",
                    "targetPath", targetPath,
                    "blueprintVersion", model.blueprintVersion(),
                    "attachmentId", attachment.id(),
                    "warnings", attachment.warnings()
            );
        } catch (BlueprintException | IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @PostMapping("/merge-preview")
    public Map<String, Object> mergePreview(@Valid @RequestBody MergePreviewRequest request) {
        requireBlueprint(request.baseModelId());
        requireBlueprint(request.theirsModelId());
        return blueprintMergeService.mergePreview(
                request.baseModelId(),
                request.theirsModelId(),
                request.objectPath()
        );
    }

    @PostMapping("/merge-apply")
    public Map<String, Object> mergeApply(@Valid @RequestBody MergeApplyRequest request) {
        requireBlueprint(request.baseModelId());
        requireBlueprint(request.theirsModelId());
        return blueprintMergeService.applyMerge(
                request.baseModelId(),
                request.theirsModelId(),
                request.objectPath(),
                request.resolutions()
        );
    }

    @PostMapping("/{id}/upgrade-instances")
    public Map<String, Object> upgradeInstances(
            @PathVariable String id,
            @RequestParam(defaultValue = "false") boolean dryRun
    ) {
        try {
            BlueprintDefinition model = requireModifiableBlueprint(id);
            LinkedHashSet<String> targets = new LinkedHashSet<>();
            for (BlueprintAttachment attachment : blueprintEngine.attachments()) {
                if (id.equals(attachment.blueprintId())
                        && ObjectTreeTenantContext.isCanonicalVisible(attachment.objectPath())) {
                    targets.add(attachment.objectPath());
                }
            }
            for (com.ispf.core.object.PlatformObject node : objectManager.tree().all()) {
                if (blueprintEngine.isBlueprintCatalogPath(node.path())) {
                    continue;
                }
                if (model.type() == com.ispf.plugin.blueprint.BlueprintType.INSTANCE
                        && node.type() != model.targetObjectType()) {
                    continue;
                }
                node.templateId().ifPresent(templateId -> {
                    if (id.equals(templateId) || model.name().equals(templateId)) {
                        targets.add(node.path());
                    }
                });
            }
            List<String> upgraded = new ArrayList<>();
            for (String targetPath : targets) {
                com.ispf.core.object.PlatformObject target = objectManager.require(targetPath);
                if (model.type() == com.ispf.plugin.blueprint.BlueprintType.MIXIN
                        && !model.suitabilityExpression().isBlank()
                        && !blueprintEngine.isSuitable(model, target)) {
                    continue;
                }
                if (dryRun) {
                    upgraded.add(targetPath);
                    continue;
                }
                blueprintApplicationService.applyBlueprintWithRules(id, targetPath);
                upgraded.add(targetPath);
            }
            return Map.of(
                    "status", dryRun ? "DRY_RUN" : "OK",
                    "dryRun", dryRun,
                    "blueprintVersion", model.blueprintVersion(),
                    "upgraded", upgraded,
                    "count", upgraded.size()
            );
        } catch (BlueprintException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    private void assertManualMixinAllowed(BlueprintDefinition model) {
        assertManualMixinAllowed(model, null);
    }

    /**
     * Auto-managed MIXINs (non-blank suitability) reject first-time manual apply/detach.
     * Re-apply / upgrade on an already-attached target is allowed.
     */
    private void assertManualMixinAllowed(BlueprintDefinition model, String targetPath) {
        if (model.type() != com.ispf.plugin.blueprint.BlueprintType.MIXIN
                || model.suitabilityExpression().isBlank()) {
            return;
        }
        if (targetPath != null
                && objectManager.require(targetPath).appliedBlueprintIds().contains(model.id())) {
            return;
        }
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "MIXIN blueprint '" + model.name()
                        + "' defines suitabilityExpression and is managed automatically; "
                        + "manual apply/detach is only allowed when suitabilityExpression is blank"
        );
    }

    @GetMapping("/{id}/diff")
    public Map<String, Object> diff(
            @PathVariable String id,
            @RequestParam @NotBlank String objectPath
    ) {
        BlueprintDefinition model = blueprintEngine.flattenInheritance(requireBlueprint(id));
        PlatformObject object = objectManager.require(objectPath);
        LinkedHashSet<String> modelVariables = model.variables().stream()
                .map(BlueprintVariableDefinition::name)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        LinkedHashSet<String> objectVariables = new LinkedHashSet<>(object.variables().keySet());
        LinkedHashSet<String> modelEvents = model.events().stream()
                .map(EventDescriptor::name)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        LinkedHashSet<String> objectEvents = new LinkedHashSet<>(object.events().keySet());
        LinkedHashSet<String> modelFunctions = model.functions().stream()
                .map(FunctionDescriptor::name)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        LinkedHashSet<String> objectFunctions = new LinkedHashSet<>(object.functions().keySet());

        List<String> variablesToAdd = modelVariables.stream()
                .filter(name -> !objectVariables.contains(name))
                .toList();
        List<String> variablesOnlyOnObject = objectVariables.stream()
                .filter(name -> !modelVariables.contains(name))
                .toList();
        List<String> eventsToAdd = modelEvents.stream()
                .filter(name -> !objectEvents.contains(name))
                .toList();
        List<String> functionsToAdd = modelFunctions.stream()
                .filter(name -> !objectFunctions.contains(name))
                .toList();

        return Map.of(
                "objectPath", objectPath,
                "blueprintVersion", model.blueprintVersion(),
                "variablesToAdd", variablesToAdd,
                "variablesOnlyOnObject", variablesOnlyOnObject,
                "eventsToAdd", eventsToAdd,
                "functionsToAdd", functionsToAdd,
                "bindingsCount", model.bindings().size()
        );
    }

    @GetMapping("/{id}/instances")
    public List<Map<String, String>> listInstances(@PathVariable String id) {
        BlueprintDefinition model = requireBlueprint(id);
        LinkedHashSet<String> paths = new LinkedHashSet<>();
        for (BlueprintAttachment attachment : blueprintEngine.attachments()) {
            if (id.equals(attachment.blueprintId())) {
                paths.add(attachment.objectPath());
            }
        }
        for (com.ispf.core.object.PlatformObject node : objectManager.tree().all()) {
            if (BlueprintCatalogRoots.isCatalogPath(node.path()) || BlueprintCatalogRoots.isLegacyPath(node.path())) {
                continue;
            }
            if (model.type() == com.ispf.plugin.blueprint.BlueprintType.INSTANCE
                    && node.type() != model.targetObjectType()) {
                continue;
            }
            node.templateId().ifPresent(templateId -> {
                if (id.equals(templateId) || model.name().equals(templateId)) {
                    paths.add(node.path());
                }
            });
        }
        return paths.stream()
                .filter(ownership::isPathVisible)
                .map(path -> Map.of("objectPath", path))
                .toList();
    }

    private static BlueprintDefinition withParameters(BlueprintDefinition model, Map<String, String> parameters) {
        return new BlueprintDefinition(
                model.id(),
                model.name(),
                model.description(),
                model.type(),
                model.targetObjectType(),
                model.suitabilityExpression(),
                model.variables(),
                model.events(),
                model.functions(),
                model.bindingRules(),
                model.sqlBindings(),
                model.alertRules(),
                parameters,
                model.createdAt(),
                model.updatedAt()
        );
    }

    private Map<String, String> enrichParametersWithFormulaRefs(
            List<BlueprintBindingRule> bindings,
            Map<String, String> parameters
    ) {
        if (bindings == null || bindings.isEmpty()) {
            return parameters != null ? parameters : Map.of();
        }
        LinkedHashSet<String> formulaIds = new LinkedHashSet<>();
        for (BlueprintBindingRule binding : bindings) {
            if (binding.formulaRef() != null && !binding.formulaRef().isBlank()) {
                formulaIds.add(binding.formulaRef().trim());
            }
        }
        if (formulaIds.isEmpty()) {
            return parameters != null ? parameters : Map.of();
        }
        List<AnalyticsFormula> formulas = new ArrayList<>();
        for (String formulaId : formulaIds) {
            analyticsFormulaService.findForCatalog(formulaId).ifPresent(formulas::add);
        }
        return blueprintAnalyticsFormulaSupport.embedFormulasInParameters(formulas, parameters);
    }

    public record CreateModelRequest(
            @NotBlank String name,
            String description,
            BlueprintType type,
            ObjectType targetObjectType,
            String suitabilityExpression,
            List<BlueprintVariableDefinition> variables,
            List<EventDescriptor> events,
            List<FunctionDescriptor> functions,
            List<BlueprintBindingRule> bindings,
            List<BlueprintSqlBindingTemplate> sqlBindings,
            List<BlueprintAlertTemplate> alertRules,
            Map<String, String> parameters
    ) {
    }

    public record UpdateModelRequest(
            String name,
            String description,
            BlueprintType type,
            ObjectType targetObjectType,
            String suitabilityExpression,
            List<BlueprintVariableDefinition> variables,
            List<EventDescriptor> events,
            List<FunctionDescriptor> functions,
            List<BlueprintBindingRule> bindings,
            List<BlueprintSqlBindingTemplate> sqlBindings,
            List<BlueprintAlertTemplate> alertRules,
            Map<String, String> parameters
    ) {
    }

    public record InstantiateModelRequest(
            @NotBlank String parentPath,
            @NotBlank String instanceName,
            Map<String, String> parameters
    ) {
    }

    public record CreateFromObjectRequest(
            @NotBlank String sourcePath,
            @NotBlank String blueprintName,
            String description,
            BlueprintType type
    ) {
    }

    public record MergePreviewRequest(
            @NotBlank String baseModelId,
            @NotBlank String theirsModelId,
            @NotBlank String objectPath
    ) {
    }

    public record MergeApplyRequest(
            @NotBlank String baseModelId,
            @NotBlank String theirsModelId,
            @NotBlank String objectPath,
            List<BlueprintMergeService.MergeResolution> resolutions
    ) {
    }
}
