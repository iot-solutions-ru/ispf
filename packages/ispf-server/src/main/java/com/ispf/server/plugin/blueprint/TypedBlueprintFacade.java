package com.ispf.server.plugin.blueprint;

import com.ispf.core.object.ObjectType;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.blueprint.BlueprintAlertTemplate;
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
import com.ispf.server.security.PlatformRoleService;
import com.ispf.server.plugin.blueprint.dto.BlueprintAttachmentDto;
import com.ispf.server.plugin.blueprint.dto.BlueprintDetachResultDto;
import com.ispf.server.plugin.blueprint.dto.BlueprintDto;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shared CRUD and operations for typed blueprint API facades.
 */
public class TypedBlueprintFacade {

    private final BlueprintType blueprintType;
    private final BlueprintRegistry blueprintRegistry;
    private final BlueprintEngine blueprintEngine;
    private final BlueprintPersistenceService blueprintPersistence;
    private final BlueprintApplicationService blueprintApplicationService;
    private final ObjectManager objectManager;
    private final WatchMixinIndex watchMixinIndex;
    private final BlueprintTenantOwnership ownership;
    private final ObjectProvider<FunctionDeployAuthzService> functionDeployAuthzService;
    private BlueprintSaveValidator blueprintSaveValidator;
    private PlatformRoleService platformRoleService;

    public TypedBlueprintFacade(
            BlueprintType blueprintType,
            BlueprintRegistry blueprintRegistry,
            BlueprintEngine blueprintEngine,
            BlueprintPersistenceService blueprintPersistence,
            BlueprintApplicationService blueprintApplicationService,
            ObjectManager objectManager
    ) {
        this(blueprintType, blueprintRegistry, blueprintEngine, blueprintPersistence,
                blueprintApplicationService, objectManager, null);
    }

    public TypedBlueprintFacade(
            BlueprintType blueprintType,
            BlueprintRegistry blueprintRegistry,
            BlueprintEngine blueprintEngine,
            BlueprintPersistenceService blueprintPersistence,
            BlueprintApplicationService blueprintApplicationService,
            ObjectManager objectManager,
            WatchMixinIndex watchMixinIndex
    ) {
        this(blueprintType, blueprintRegistry, blueprintEngine, blueprintPersistence,
                blueprintApplicationService, objectManager, watchMixinIndex, BlueprintTenantOwnership.NONE);
    }

    public TypedBlueprintFacade(
            BlueprintType blueprintType,
            BlueprintRegistry blueprintRegistry,
            BlueprintEngine blueprintEngine,
            BlueprintPersistenceService blueprintPersistence,
            BlueprintApplicationService blueprintApplicationService,
            ObjectManager objectManager,
            WatchMixinIndex watchMixinIndex,
            BlueprintTenantOwnership ownership
    ) {
        this(
                blueprintType,
                blueprintRegistry,
                blueprintEngine,
                blueprintPersistence,
                blueprintApplicationService,
                objectManager,
                watchMixinIndex,
                ownership,
                null
        );
    }

    public TypedBlueprintFacade(
            BlueprintType blueprintType,
            BlueprintRegistry blueprintRegistry,
            BlueprintEngine blueprintEngine,
            BlueprintPersistenceService blueprintPersistence,
            BlueprintApplicationService blueprintApplicationService,
            ObjectManager objectManager,
            WatchMixinIndex watchMixinIndex,
            BlueprintTenantOwnership ownership,
            ObjectProvider<FunctionDeployAuthzService> functionDeployAuthzService
    ) {
        this.blueprintType = blueprintType;
        this.blueprintRegistry = blueprintRegistry;
        this.blueprintEngine = blueprintEngine;
        this.blueprintPersistence = blueprintPersistence;
        this.blueprintApplicationService = blueprintApplicationService;
        this.objectManager = objectManager;
        this.watchMixinIndex = watchMixinIndex;
        this.ownership = ownership != null ? ownership : BlueprintTenantOwnership.NONE;
        this.functionDeployAuthzService = functionDeployAuthzService;
    }

    @Autowired(required = false)
    void setBlueprintSaveValidator(BlueprintSaveValidator blueprintSaveValidator) {
        this.blueprintSaveValidator = blueprintSaveValidator;
    }

    public void setPlatformRoleService(PlatformRoleService platformRoleService) {
        this.platformRoleService = platformRoleService;
    }

    public List<BlueprintDto> list() {
        String tenantId = ownership.callerTenantId();
        return blueprintRegistry.all().stream()
                .filter(model -> model.type() == blueprintType)
                .filter(model -> BlueprintTenantOwnership.isVisibleTo(model, tenantId))
                .filter(model -> ! com.ispf.plugin.blueprint.SystemIntrinsicBlueprints.isIntrinsic(model))
                .map(BlueprintDto::from)
                .toList();
    }

    public List<BlueprintDto> listForCreate(ObjectType platformType, String parentPath) {
        String tenantId = ownership.callerTenantId();
        return blueprintRegistry.all().stream()
                .filter(model -> model.type() == blueprintType)
                .filter(model -> BlueprintTenantOwnership.isVisibleTo(model, tenantId))
                .filter(model -> ! com.ispf.plugin.blueprint.SystemIntrinsicBlueprints.isIntrinsic(model))
                .filter(model -> platformType == null || model.targetObjectType() == platformType)
                .map(BlueprintDto::from)
                .toList();
    }

    public BlueprintDto get(String id) {
        return BlueprintDto.from(requireTyped(id));
    }

    public BlueprintDto getByName(String name) {
        BlueprintDefinition model;
        try {
            model = blueprintRegistry.requireByName(name);
        } catch (BlueprintException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage(), e);
        }
        ownership.requireVisible(model, name);
        assertType(model);
        return BlueprintDto.from(model);
    }

    public BlueprintDto create(CreatePayload request) {
        validateCreate(request);
        Instant now = Instant.now();
        Map<String, String> parameters = ownership.withOwner(
                mergeReevaluation(request.parameters(), request.reevaluation()),
                null
        );
        String contextPath = blueprintType == BlueprintType.SINGLETON
                ? "root.platform.singleton-blueprints." + request.name()
                : null;
        FunctionDeployAuthzService deployAuthz = functionDeployAuthzService != null
                ? functionDeployAuthzService.getIfAvailable()
                : null;
        List<FunctionDescriptor> functions = deployAuthz != null
                ? deployAuthz.prepareBlueprintFunctionsForSave(request.functions(), null, contextPath)
                : request.functions();
        validateMemberInvokeRoles(functions, request.events(), List.of(), List.of());
        BlueprintDefinition model = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                request.name(),
                request.description(),
                blueprintType,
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
        if (blueprintSaveValidator != null) {
            blueprintSaveValidator.validate(model);
        }
        try {
            blueprintEngine.releaseOrphanedName(model.name())
                    .ifPresent(old -> blueprintPersistence.delete(old.id()));
            BlueprintDefinition created = blueprintEngine.createBlueprint(model);
            blueprintPersistence.persist(created, false);
            rebuildWatchIndex();
            return BlueprintDto.from(created);
        } catch (BlueprintException e) {
            HttpStatus status = e.getMessage() != null && e.getMessage().contains("already exists")
                    ? HttpStatus.CONFLICT
                    : HttpStatus.BAD_REQUEST;
            throw new ResponseStatusException(status, e.getMessage());
        }
    }

    public BlueprintDto update(String id, UpdatePayload request) {
        BlueprintDefinition existing = ownership.requireModifiable(requireTyped(id), id);
        FunctionDeployAuthzService deployAuthz = functionDeployAuthzService != null
                ? functionDeployAuthzService.getIfAvailable()
                : null;
        String effectiveName = request.name() != null ? request.name() : existing.name();
        String contextPath = blueprintType == BlueprintType.SINGLETON
                ? "root.platform.singleton-blueprints." + effectiveName
                : null;
        List<FunctionDescriptor> functions = deployAuthz != null
                ? deployAuthz.prepareBlueprintFunctionsForSave(
                        request.functions() != null ? request.functions() : existing.functions(),
                        existing,
                        contextPath
                )
                : (request.functions() != null ? request.functions() : existing.functions());
        List<EventDescriptor> events = request.events() != null ? request.events() : existing.events();
        validateMemberInvokeRoles(functions, events, existing.functions(), existing.events());
        Map<String, String> parameters = request.parameters() != null
                ? request.parameters()
                : existing.parameters();
        if (request.reevaluation() != null) {
            parameters = mergeReevaluation(parameters, request.reevaluation());
        }
        parameters = ownership.withOwner(parameters, BlueprintTenantOwnership.ownerTenantId(existing));
        BlueprintDefinition updated = new BlueprintDefinition(
                existing.id(),
                effectiveName,
                request.description() != null ? request.description() : existing.description(),
                blueprintType,
                request.targetObjectType() != null ? request.targetObjectType() : existing.targetObjectType(),
                request.suitabilityExpression() != null ? request.suitabilityExpression() : existing.suitabilityExpression(),
                request.variables() != null ? request.variables() : existing.variables(),
                events,
                functions,
                request.bindings() != null ? request.bindings() : existing.bindings(),
                request.sqlBindings() != null ? request.sqlBindings() : existing.sqlBindings(),
                request.alertRules() != null ? request.alertRules() : existing.alertRules(),
                parameters,
                existing.createdAt(),
                Instant.now()
        );
        if (blueprintSaveValidator != null) {
            blueprintSaveValidator.validate(updated, existing);
        }
        try {
            BlueprintDefinition saved = blueprintEngine.updateBlueprint(updated);
            blueprintPersistence.persist(saved, false);
            String persistPath = saved.type() == BlueprintType.SINGLETON
                    ? BlueprintEngine.singletonInstancePath(saved)
                    : saved.catalogObjectPath();
            objectManager.persistNodeTree(persistPath);
            if (saved.type() == BlueprintType.SINGLETON) {
                blueprintApplicationService.syncJavaFunctions(persistPath);
            }
            rebuildWatchIndex();
            return BlueprintDto.from(saved);
        } catch (BlueprintException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    public void delete(String id) {
        BlueprintDefinition existing = ownership.requireModifiable(requireTyped(id), id);
        FunctionDeployAuthzService deployAuthz = functionDeployAuthzService != null
                ? functionDeployAuthzService.getIfAvailable()
                : null;
        if (deployAuthz != null) {
            deployAuthz.assertCanDeleteBlueprint(existing);
        }
        blueprintEngine.deleteBlueprint(id);
        blueprintPersistence.delete(id);
        rebuildWatchIndex();
    }

    public BlueprintAttachmentDto apply(String id, String objectPath) {
        BlueprintDefinition model = requireTyped(id);
        assertManualMixinAllowed(model);
        try {
            return BlueprintAttachmentDto.from(blueprintApplicationService.applyBlueprintWithRules(id, objectPath));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    public BlueprintDetachResultDto detach(String id, String objectPath) {
        BlueprintDefinition model = requireTyped(id);
        assertManualMixinAllowed(model);
        try {
            return BlueprintDetachResultDto.from(blueprintApplicationService.detachBlueprintWithRules(id, objectPath));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    private static void assertManualMixinAllowed(BlueprintDefinition model) {
        if (model.type() == BlueprintType.MIXIN && !model.suitabilityExpression().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "MIXIN blueprint '" + model.name()
                            + "' defines suitabilityExpression and is managed automatically; "
                            + "manual apply/detach is only allowed when suitabilityExpression is blank"
            );
        }
    }

    private void rebuildWatchIndex() {
        if (watchMixinIndex != null) {
            watchMixinIndex.rebuild();
        }
    }

    private static Map<String, String> mergeReevaluation(
            Map<String, String> parameters,
            BlueprintDto.BlueprintReevaluationDto reevaluation
    ) {
        Map<String, String> params = new LinkedHashMap<>(parameters != null ? parameters : Map.of());
        if (reevaluation != null) {
            reevaluation.toModel().writeTo(params);
        }
        return params;
    }

    public ObjectDto instantiate(String id, InstantiatePayload request) {
        if (blueprintType != BlueprintType.INSTANCE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "instantiate is only supported for INSTANCE blueprints");
        }
        requireTyped(id);
        try {
            blueprintApplicationService.instantiateWithRules(
                    id,
                    request.parentPath(),
                    request.instanceName(),
                    request.parameters() != null ? request.parameters() : Map.of()
            );
            String path = objectManager.tree().resolveChildPath(request.parentPath(), request.instanceName());
            return ObjectDto.from(objectManager.require(path));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    public PlatformObject singletonInstance(String id) {
        if (blueprintType != BlueprintType.SINGLETON) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "singleton instance is only for Singleton Blueprints");
        }
        requireTyped(id);
        try {
            return blueprintApplicationService.ensureSingletonInstanceWithRules(id);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    private BlueprintDefinition requireTyped(String id) {
        BlueprintDefinition model;
        try {
            model = blueprintRegistry.requireById(id);
        } catch (BlueprintException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage(), e);
        }
        ownership.requireVisible(model, id);
        assertType(model);
        return model;
    }

    private void assertType(BlueprintDefinition model) {
        if (model.type() != blueprintType) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Blueprint " + model.name() + " is not a " + blueprintType + " blueprint"
            );
        }
    }

    private void validateMemberInvokeRoles(
            List<FunctionDescriptor> functions,
            List<EventDescriptor> events,
            List<FunctionDescriptor> storedFunctions,
            List<EventDescriptor> storedEvents
    ) {
        if (platformRoleService == null) {
            return;
        }
        if (functions != null) {
            for (FunctionDescriptor function : functions) {
                if (function == null) {
                    continue;
                }
                platformRoleService.validateOptionalRoleNames(PlatformRoleService.rolesNotAlreadyStored(
                        function.invokeRoles(),
                        storedInvokeRoles(storedFunctions, function.name())
                ));
            }
        }
        if (events != null) {
            for (EventDescriptor event : events) {
                if (event == null) {
                    continue;
                }
                platformRoleService.validateOptionalRoleNames(PlatformRoleService.rolesNotAlreadyStored(
                        event.invokeRoles(),
                        storedEventRoles(storedEvents, event.name())
                ));
            }
        }
    }

    private static List<String> storedInvokeRoles(List<FunctionDescriptor> stored, String name) {
        if (stored == null || name == null) {
            return List.of();
        }
        for (FunctionDescriptor function : stored) {
            if (function != null && name.equals(function.name())) {
                return function.invokeRoles();
            }
        }
        return List.of();
    }

    private static List<String> storedEventRoles(List<EventDescriptor> stored, String name) {
        if (stored == null || name == null) {
            return List.of();
        }
        for (EventDescriptor event : stored) {
            if (event != null && name.equals(event.name())) {
                return event.invokeRoles();
            }
        }
        return List.of();
    }

    private void validateCreate(CreatePayload request) {
        if (blueprintType == BlueprintType.INSTANCE || blueprintType == BlueprintType.MIXIN) {
            if (request.targetObjectType() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, blueprintType + " blueprints require targetObjectType");
            }
        }
        if (blueprintType == BlueprintType.INSTANCE && request.name() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "name is required");
        }
    }

    public record CreatePayload(
            String name,
            String description,
            ObjectType targetObjectType,
            String suitabilityExpression,
            BlueprintDto.BlueprintReevaluationDto reevaluation,
            List<BlueprintVariableDefinition> variables,
            List<EventDescriptor> events,
            List<FunctionDescriptor> functions,
            List<com.ispf.plugin.blueprint.BlueprintBindingRule> bindings,
            List<BlueprintSqlBindingTemplate> sqlBindings,
            List<BlueprintAlertTemplate> alertRules,
            Map<String, String> parameters
    ) {
    }

    public record UpdatePayload(
            String name,
            String description,
            ObjectType targetObjectType,
            String suitabilityExpression,
            BlueprintDto.BlueprintReevaluationDto reevaluation,
            List<BlueprintVariableDefinition> variables,
            List<EventDescriptor> events,
            List<FunctionDescriptor> functions,
            List<com.ispf.plugin.blueprint.BlueprintBindingRule> bindings,
            List<BlueprintSqlBindingTemplate> sqlBindings,
            List<BlueprintAlertTemplate> alertRules,
            Map<String, String> parameters
    ) {
    }

    public record InstantiatePayload(
            String parentPath,
            String instanceName,
            Map<String, String> parameters
    ) {
    }
}
