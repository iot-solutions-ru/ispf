package com.ispf.server.function;

import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.server.application.bundle.ApplicationBundleDeployService;
import com.ispf.server.application.function.ApplicationFunctionHandler;
import com.ispf.server.application.function.ApplicationFunctionStore;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.config.IspfRoles;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.spi.AuthorInvocationScope;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Enforces author-time / deploy-time protections across bundle deployments, rollbacks,
 * single-function deploys, and blueprint edits/applications (Findings 1, 2, 3, 4).
 */
@Service
public class FunctionDeployAuthzService {

    private final AuthorPrincipalResolver authorPrincipalResolver;
    private final FunctionInvokeAccessService invokeAccessService;
    private final ObjectAccessService objectAccessService;
    private final ApplicationFunctionStore functionStore;
    private final ObjectManager objectManager;
    private final FunctionScriptValidator scriptValidator;
    private final BlueprintRegistry blueprintRegistry;

    public FunctionDeployAuthzService(
            AuthorPrincipalResolver authorPrincipalResolver,
            FunctionInvokeAccessService invokeAccessService,
            ObjectAccessService objectAccessService,
            ApplicationFunctionStore functionStore,
            ObjectManager objectManager,
            FunctionScriptValidator scriptValidator,
            BlueprintRegistry blueprintRegistry
    ) {
        this.authorPrincipalResolver = authorPrincipalResolver;
        this.invokeAccessService = invokeAccessService;
        this.objectAccessService = objectAccessService;
        this.functionStore = functionStore;
        this.objectManager = objectManager;
        this.scriptValidator = scriptValidator;
        this.blueprintRegistry = blueprintRegistry;
    }

    public Authentication currentAuthenticatedCaller() {
        Authentication caller = authorPrincipalResolver.currentAuthentication();
        return authorPrincipalResolver.isAuthenticated(caller) ? caller : null;
    }

    public void assertCanDeployManifest(ApplicationBundleDeployService.BundleManifest manifest) {
        if (manifest == null) {
            return;
        }
        Authentication caller = currentAuthenticatedCaller();
        if (caller == null || IspfRoles.isGlobalAdmin(caller)) {
            return;
        }

        Set<String> manifestObjectPaths = new HashSet<>();
        if (manifest.objects() != null) {
            for (ApplicationBundleDeployService.BundleObject obj : manifest.objects()) {
                if (obj != null && obj.parentPath() != null && obj.name() != null) {
                    manifestObjectPaths.add(obj.parentPath().trim() + "." + obj.name().trim());
                }
            }
        }
        Map<String, Set<String>> manifestFunctions = new HashMap<>();
        if (manifest.functions() != null) {
            for (ApplicationBundleDeployService.BundleFunction fn : manifest.functions()) {
                if (fn != null && fn.objectPath() != null && fn.functionName() != null) {
                    manifestFunctions
                            .computeIfAbsent(fn.objectPath().trim(), k -> new HashSet<>())
                            .add(fn.functionName().trim());
                }
            }
        }

        if (manifest.functions() != null) {
            for (ApplicationBundleDeployService.BundleFunction fn : manifest.functions()) {
                if (fn == null) {
                    continue;
                }
                boolean requestedRunAs = fn.descriptor() != null && Boolean.TRUE.equals(fn.descriptor().runAs());
                if (requestedRunAs) {
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            "Non-admin cannot deploy elevated runAs function in bundle: " + fn.functionName()
                    );
                }
                assertNonAdminCanOverwriteTargetFunction(fn.objectPath(), fn.functionName(), caller);
                String sourceType = fn.source() != null ? fn.source().type() : null;
                String sourceBody = fn.source() != null ? fn.source().body() : null;
                validateScriptTargetsBestEffort(
                        fn.objectPath(),
                        sourceType,
                        sourceBody,
                        caller,
                        manifestObjectPaths,
                        manifestFunctions
                );
            }
        }

        if (manifest.blueprints() != null) {
            for (ApplicationBundleDeployService.BundleBlueprint bp : manifest.blueprints()) {
                if (bp == null) {
                    continue;
                }
                if (bp.functions() != null) {
                    for (FunctionDescriptor fn : bp.functions()) {
                        if (fn != null && fn.runAs()) {
                            throw new ResponseStatusException(
                                    HttpStatus.FORBIDDEN,
                                    "Non-admin cannot deploy elevated runAs blueprint function in bundle: "
                                            + bp.name() + "." + fn.name()
                            );
                        }
                    }
                }
                BlueprintDefinition existing = blueprintRegistry.findByName(bp.name()).orElse(null);
                if (existing != null) {
                    assertNonAdminCanEditBlueprint(existing, caller);
                    if (existing.type() == BlueprintType.SINGLETON && bp.functions() != null) {
                        String instancePath = BlueprintEngine.singletonInstancePath(existing);
                        for (FunctionDescriptor fn : bp.functions()) {
                            if (fn != null) {
                                assertNonAdminCanOverwriteTargetFunction(instancePath, fn.name(), caller);
                            }
                        }
                    }
                }
                if (bp.functions() != null) {
                    String catalogPath = bp.type() == BlueprintType.SINGLETON
                            ? "root.platform.singleton-blueprints." + bp.name()
                            : null;
                    for (FunctionDescriptor fn : bp.functions()) {
                        if (fn != null && fn.hasScriptBody() && catalogPath != null) {
                            validateScriptTargetsBestEffort(
                                    catalogPath,
                                    fn.sourceType(),
                                    fn.sourceBody(),
                                    caller,
                                    manifestObjectPaths,
                                    manifestFunctions
                            );
                        }
                    }
                }
            }
        }
    }

    public void assertCanDeploySingleFunction(
            String objectPath,
            String functionName,
            boolean requestedRunAs,
            String sourceType,
            String sourceBody,
            Authentication explicitCaller
    ) {
        Authentication caller = resolveCaller(explicitCaller);
        if (caller == null || IspfRoles.isGlobalAdmin(caller)) {
            return;
        }
        if (requestedRunAs) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Non-admin cannot deploy elevated runAs function: " + functionName
            );
        }
        assertNonAdminCanOverwriteTargetFunction(objectPath, functionName, caller);
        validateScriptTargetsBestEffort(objectPath, sourceType, sourceBody, caller, Set.of(), Map.of());
    }

    public void assertCanRollbackFunction(
            String appId,
            String objectPath,
            String functionName,
            String targetVersion,
            Authentication explicitCaller
    ) {
        Authentication caller = resolveCaller(explicitCaller);
        if (caller == null || IspfRoles.isGlobalAdmin(caller)) {
            return;
        }
        assertNonAdminCanOverwriteTargetFunction(objectPath, functionName, caller);
        ApplicationFunctionHandler.DeployedFunction target = functionStore
                .findByVersion(appId, objectPath, functionName, targetVersion)
                .orElse(null);
        if (target != null && target.runAs()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Non-admin cannot rollback to elevated runAs function version: " + functionName + "@" + targetVersion
            );
        }
    }

    public List<FunctionDescriptor> prepareBlueprintFunctionsForSave(
            List<FunctionDescriptor> incoming,
            BlueprintDefinition existingBlueprint,
            String contextObjectPath
    ) {
        Authentication caller = currentAuthenticatedCaller();
        if (caller == null) {
            return stampServerOwnerWithoutCaller(incoming);
        }
        boolean globalAdmin = IspfRoles.isGlobalAdmin(caller);
        if (!globalAdmin) {
            if (existingBlueprint != null) {
                assertNonAdminCanEditBlueprint(existingBlueprint, caller);
            }
            if (incoming != null) {
                for (FunctionDescriptor fn : incoming) {
                    if (fn != null && fn.runAs()) {
                        throw new ResponseStatusException(
                                HttpStatus.FORBIDDEN,
                                "Non-admin cannot set runAs on blueprint function: " + fn.name()
                        );
                    }
                }
            }
        }
        if (incoming == null) {
            return null;
        }
        String callerName = authorPrincipalResolver.authorName(caller);
        List<FunctionDescriptor> result = new ArrayList<>(incoming.size());
        for (FunctionDescriptor fn : incoming) {
            if (fn == null) {
                continue;
            }
            if (!globalAdmin && fn.hasScriptBody()) {
                validateScriptTargetsBestEffort(
                        contextObjectPath,
                        fn.sourceType(),
                        fn.sourceBody(),
                        caller,
                        Set.of(),
                        Map.of()
                );
            }
            boolean effectiveRunAs = globalAdmin && fn.runAs();
            result.add(fn.withAuthz(callerName, effectiveRunAs));
        }
        return List.copyOf(result);
    }

    public void assertCanDeleteBlueprint(BlueprintDefinition existing) {
        if (existing == null) {
            return;
        }
        Authentication caller = currentAuthenticatedCaller();
        if (caller == null || IspfRoles.isGlobalAdmin(caller)) {
            return;
        }
        assertNonAdminCanEditBlueprint(existing, caller);
    }

    public void assertCanCreateBlueprintFromObject(PlatformObject sourceObject) {
        if (sourceObject == null) {
            return;
        }
        Authentication caller = currentAuthenticatedCaller();
        if (caller == null || IspfRoles.isGlobalAdmin(caller)) {
            return;
        }
        for (FunctionDescriptor fn : sourceObject.functions().values()) {
            if (fn.runAs()) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Non-admin cannot capture elevated runAs function into a blueprint: " + fn.name()
                );
            }
            if (!invokeAccessService.canInvoke(sourceObject.path(), fn.name(), fn.invokeRoles(), caller)) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Non-admin cannot capture non-invokable function into a blueprint: " + fn.name()
                );
            }
        }
    }

    public void assertCanApplyBlueprintToTarget(BlueprintDefinition model, String targetObjectPath) {
        if (model == null || targetObjectPath == null || targetObjectPath.isBlank()) {
            return;
        }
        Authentication caller = currentAuthenticatedCaller();
        if (caller == null || IspfRoles.isGlobalAdmin(caller)) {
            return;
        }
        BlueprintDefinition effective = BlueprintEngine.flattenInheritance(model, blueprintRegistry);
        for (FunctionDescriptor fn : effective.functions()) {
            if (fn != null && fn.runAs()) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Non-admin cannot apply blueprint containing elevated runAs function: "
                                + model.name() + "." + fn.name()
                );
            }
        }
        if (objectManager.tree().findByPath(targetObjectPath).isEmpty()) {
            return;
        }
        for (FunctionDescriptor fn : effective.functions()) {
            if (fn != null) {
                assertNonAdminCanOverwriteTargetFunction(targetObjectPath, fn.name(), caller);
            }
        }
    }

    public String resolveEffectiveDeployOwner(Authentication explicitCaller, boolean requestedRunAs) {
        Authentication caller = resolveCaller(explicitCaller);
        if (caller != null) {
            return authorPrincipalResolver.authorName(caller);
        }
        return requestedRunAs ? AuthorInvocationScope.SYSTEM_OWNER : null;
    }

    public boolean resolveEffectiveDeployRunAs(Authentication explicitCaller, boolean requestedRunAs) {
        Authentication caller = resolveCaller(explicitCaller);
        if (caller == null) {
            return requestedRunAs;
        }
        if (IspfRoles.isGlobalAdmin(caller)) {
            return requestedRunAs;
        }
        if (requestedRunAs) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only global admin may set runAs on a deployed function"
            );
        }
        return false;
    }

    private Authentication resolveCaller(Authentication explicitCaller) {
        if (authorPrincipalResolver.isAuthenticated(explicitCaller)) {
            return explicitCaller;
        }
        return currentAuthenticatedCaller();
    }

    private void assertNonAdminCanEditBlueprint(BlueprintDefinition existing, Authentication caller) {
        for (FunctionDescriptor fn : existing.functions()) {
            if (fn.runAs()) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Non-admin cannot modify blueprint containing elevated runAs function: "
                                + existing.name() + "." + fn.name()
                );
            }
            if (!fn.invokeRoles().isEmpty()
                    && !objectAccessService.hasMemberInvokeRole(existing.catalogObjectPath(), fn.invokeRoles(), caller)) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Non-admin cannot modify blueprint function they cannot invoke: "
                                + existing.name() + "." + fn.name()
                );
            }
        }
    }

    private void assertNonAdminCanOverwriteTargetFunction(
            String objectPath,
            String functionName,
            Authentication caller
    ) {
        if (objectPath == null || objectPath.isBlank() || functionName == null || functionName.isBlank()) {
            return;
        }
        PlatformObject node = objectManager.tree().findByPath(objectPath).orElse(null);
        FunctionDescriptor existing = node != null ? node.functions().get(functionName) : null;
        if (node != null && !objectAccessService.canWrite(objectPath, caller)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Write access denied for " + objectPath
            );
        }
        if (existing != null) {
            if (existing.runAs()) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Non-admin cannot overwrite elevated runAs function: " + functionName + " on " + objectPath
                );
            }
            if (!invokeAccessService.canInvoke(objectPath, functionName, existing.invokeRoles(), caller)) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Non-admin cannot overwrite function they cannot invoke: " + functionName + " on " + objectPath
                );
            }
        }
        ApplicationFunctionHandler.DeployedFunction deployed = functionStore
                .findLatest(objectPath, functionName)
                .orElse(null);
        if (deployed != null) {
            if (deployed.runAs()) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Non-admin cannot overwrite elevated runAs deployed function: "
                                + functionName + " on " + objectPath
                );
            }
            if (authorPrincipalResolver.isAdminOwner(deployed.owner())) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Non-admin cannot overwrite admin-owned deployed function: "
                                + functionName + " on " + objectPath
                );
            }
            List<String> effectiveRoles = existing != null ? existing.invokeRoles() : List.of();
            if (!invokeAccessService.canInvoke(objectPath, functionName, effectiveRoles, caller)) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Non-admin cannot overwrite deployed function they cannot invoke: "
                                + functionName + " on " + objectPath
                );
            }
        }
    }

    private void validateScriptTargetsBestEffort(
            String callerObjectPath,
            String sourceType,
            String sourceBody,
            Authentication caller,
            Set<String> pendingManifestObjects,
            Map<String, Set<String>> pendingManifestFunctions
    ) {
        if (sourceBody == null || sourceBody.isBlank()) {
            return;
        }
        String normalizedType = sourceType == null ? "" : sourceType.trim().toLowerCase(Locale.ROOT);
        if (!normalizedType.isEmpty() && !"script".equals(normalizedType)) {
            return;
        }
        String effectiveSelfPath = callerObjectPath != null && !callerObjectPath.isBlank()
                ? callerObjectPath.trim()
                : "root";
        FunctionScriptValidator.InvokeTargetAccessChecker checker = (targetPath, targetFn) -> {
            if (pendingManifestObjects.contains(targetPath)) {
                return;
            }
            Set<String> bundleFns = pendingManifestFunctions.get(targetPath);
            if (bundleFns != null && targetFn != null && bundleFns.contains(targetFn)) {
                return;
            }
            if (objectManager.tree().findByPath(targetPath).isEmpty()) {
                return;
            }
            invokeAccessService.requireAuthorCanTarget(targetPath, targetFn, caller);
        };
        try {
            scriptValidator.validateResolvedTargets(sourceBody, effectiveSelfPath, objectManager, checker);
        } catch (IllegalArgumentException ignored) {
            // Structural or bundle-forward-ref validation belongs to BundleManifestValidator / save validation.
        }
    }

    /**
     * Platform code saving blueprint functions with no authenticated caller: the payload {@code owner} is
     * never kept; {@code runAs} functions get the server-only {@link AuthorInvocationScope#SYSTEM_OWNER}.
     */
    private static List<FunctionDescriptor> stampServerOwnerWithoutCaller(List<FunctionDescriptor> incoming) {
        if (incoming == null) {
            return null;
        }
        List<FunctionDescriptor> out = new ArrayList<>(incoming.size());
        for (FunctionDescriptor fn : incoming) {
            if (fn != null) {
                out.add(fn.withAuthz(fn.runAs() ? AuthorInvocationScope.SYSTEM_OWNER : null, fn.runAs()));
            }
        }
        return List.copyOf(out);
    }
}
