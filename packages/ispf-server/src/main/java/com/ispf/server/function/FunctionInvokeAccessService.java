package com.ispf.server.function;

import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.acl.ObjectAccessService;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.springframework.http.HttpStatus.FORBIDDEN;

@Service
public class FunctionInvokeAccessService {

    private final PrivilegedPlatformFunctionPolicy privilegedPolicy;
    private final ObjectAccessService objectAccessService;
    private final ObjectManager objectManager;

    public FunctionInvokeAccessService(
            PrivilegedPlatformFunctionPolicy privilegedPolicy,
            ObjectAccessService objectAccessService,
            ObjectManager objectManager
    ) {
        this.privilegedPolicy = privilegedPolicy;
        this.objectAccessService = objectAccessService;
        this.objectManager = objectManager;
    }

    /**
     * Enforces object ACL (INVOKE), optional per-function invokeRoles (BL-154),
     * and blocks direct operator invoke of script-only platform functions.
     */
    public void requireDirectInvoke(String objectPath, String functionName, Authentication authentication) {
        List<String> invokeRoles = resolveInvokeRoles(objectPath, functionName);
        requireInvokeAccess(objectPath, functionName, invokeRoles, authentication);
    }

    public void requireInvokeAccess(
            String objectPath,
            String functionName,
            List<String> invokeRoles,
            Authentication authentication
    ) {
        objectAccessService.requireMemberInvoke(objectPath, "function", functionName, invokeRoles, authentication);
        guardScriptOnlyFunction(objectPath, functionName, authentication);
    }

    public boolean canInvoke(
            String objectPath,
            String functionName,
            List<String> invokeRoles,
            Authentication authentication
    ) {
        if (!objectAccessService.canMemberInvoke(objectPath, invokeRoles, authentication)) {
            return false;
        }
        return canInvokeScriptOnly(objectPath, functionName, authentication);
    }

    public boolean canInvokeScriptOnly(String objectPath, String functionName, Authentication authentication) {
        if (!privilegedPolicy.isScriptOnly(objectPath, functionName)) {
            return true;
        }
        if (FunctionInvocationScope.isSystemTrusted() || FunctionInvocationScope.isRunAsElevated()) {
            return true;
        }
        return isPrivilegedDirectCaller(effectiveAuth(authentication));
    }

    /**
     * Save-time defense-in-depth check that a non-admin script author may invoke the referenced target.
     */
    public void requireAuthorCanTarget(String targetObjectPath, String targetFunctionName, Authentication authorAuth) {
        if (!objectAccessService.canInvoke(targetObjectPath, authorAuth)) {
            throw new ResponseStatusException(
                    FORBIDDEN,
                    "Script target invoke denied for " + targetFunctionName + " on " + targetObjectPath
            );
        }
        if (privilegedPolicy.isScriptOnly(targetObjectPath, targetFunctionName)
                && !isPrivilegedDirectCaller(authorAuth)) {
            throw scriptOnlyForbidden(targetObjectPath, targetFunctionName);
        }
        if (targetFunctionName == null || targetFunctionName.isBlank() || objectManager == null || objectManager.tree() == null) {
            return;
        }
        PlatformObject target = objectManager.tree().findByPath(targetObjectPath).orElse(null);
        if (target == null) {
            return;
        }
        FunctionDescriptor descriptor = target.functions().get(targetFunctionName);
        if (descriptor != null && !objectAccessService.hasMemberInvokeRole(targetObjectPath, descriptor.invokeRoles(), authorAuth)) {
            throw new ResponseStatusException(
                    FORBIDDEN,
                    "Script target invoke denied for function " + targetFunctionName + " on " + targetObjectPath
            );
        }
    }

    /**
     * Called from {@link FunctionService} on every invoke — enforces script-only privileges using the
     * active principal (explicit {@code runAs} elevation or {@code systemTrusted}, NEVER bare nesting).
     */
    public void guardScriptOnlyFunction(String objectPath, String functionName, Authentication authentication) {
        if (!privilegedPolicy.isScriptOnly(objectPath, functionName)) {
            return;
        }
        if (FunctionInvocationScope.isSystemTrusted() || FunctionInvocationScope.isRunAsElevated()) {
            return;
        }
        if (isPrivilegedDirectCaller(effectiveAuth(authentication))) {
            return;
        }
        throw scriptOnlyForbidden(objectPath, functionName);
    }

    private List<String> resolveInvokeRoles(String objectPath, String functionName) {
        if (objectManager == null) {
            return List.of();
        }
        try {
            PlatformObject node = objectManager.require(objectPath);
            FunctionDescriptor descriptor = node.functions().get(functionName);
            if (descriptor != null) {
                return descriptor.invokeRoles();
            }
        } catch (RuntimeException ignored) {
            // Object missing — let function runtime return its own not-found.
        }
        return List.of();
    }

    private static Authentication effectiveAuth(Authentication explicitAuth) {
        if (explicitAuth != null) {
            return explicitAuth;
        }
        Object scoped = FunctionInvocationScope.currentPrincipal();
        if (scoped instanceof Authentication scopeAuth) {
            return scopeAuth;
        }
        return SecurityContextHolder.getContext().getAuthentication();
    }

    private boolean isPrivilegedDirectCaller(Authentication authentication) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return false;
        }
        return objectAccessService.isConfigurator(authentication);
    }

    private static ResponseStatusException scriptOnlyForbidden(String objectPath, String functionName) {
        return new ResponseStatusException(
                FORBIDDEN,
                "Function " + functionName + " on " + objectPath
                        + " cannot be invoked directly — use a trusted script entry point"
        );
    }
}
