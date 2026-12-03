package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.security.acl.VariableMemberAccessService;
import com.ispf.server.spi.WorkflowObjectAccess;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
public class WorkflowObjectAccessService implements WorkflowObjectAccess {

    private static final Set<ObjectType> OWNED_TYPES = EnumSet.of(
            ObjectType.WORKFLOW,
            ObjectType.CORRELATOR,
            ObjectType.SCHEDULE,
            ObjectType.PROCESS_PROGRAM
    );

    private final ObjectManager objectManager;
    private final SystemObjectStructureService structureService;
    private ObjectProvider<VariableMemberAccessService> variableMemberAccessService;
    private ObjectProvider<ObjectAccessService> objectAccessService;
    private ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver;

    public WorkflowObjectAccessService(
            ObjectManager objectManager,
            SystemObjectStructureService structureService
    ) {
        this.objectManager = objectManager;
        this.structureService = structureService;
    }

    @Autowired(required = false)
    void setSecurityProviders(
            ObjectProvider<VariableMemberAccessService> variableMemberAccessService,
            ObjectProvider<ObjectAccessService> objectAccessService,
            ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver
    ) {
        this.variableMemberAccessService = variableMemberAccessService;
        this.objectAccessService = objectAccessService;
        this.authorPrincipalResolver = authorPrincipalResolver;
    }

    @Override
    public boolean isInitialized() {
        return objectManager.isInitialized();
    }

    @Override
    public List<PlatformObject> all() {
        return objectManager.tree().all();
    }

    @Override
    public List<PlatformObject> findByType(ObjectType type) {
        return objectManager.tree().findByTypes(EnumSet.of(type));
    }

    @Override
    public Optional<PlatformObject> findByPath(String path) {
        return objectManager.tree().findByPath(path);
    }

    @Override
    public PlatformObject require(String path) {
        return objectManager.require(path);
    }

    @Override
    public List<PlatformObject> childrenOf(String path) {
        return objectManager.tree().childrenOf(path);
    }

    @Override
    public void setVariableValue(String path, String name, DataRecord value) {
        objectManager.setVariableValue(path, name, value);
    }

    @Override
    public void setSystemVariableValue(String path, String name, DataRecord value) {
        objectManager.setSystemVariableValue(path, name, value);
    }

    @Override
    public void setAuthorizedVariableValue(String path, String name, DataRecord value) {
        if (VariableAclRequestContext.isMemberEnforced()) {
            PlatformObject node = objectManager.require(path);
            String canonical = node.path() != null ? node.path() : path;
            Authentication auth = VariableAclRequestContext.requireAuthentication();
            if ("owner".equals(name) && node.type() != null && OWNED_TYPES.contains(node.type())) {
                AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                        ? authorPrincipalResolver.getIfAvailable()
                        : null;
                if (resolver == null || !resolver.isGlobalAdminCaller()) {
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            "Only global admins may modify owner on " + canonical
                    );
                }
            }
            if ("@bindingRules".equals(name) || "@bindings".equals(name)) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Binding rules cannot be modified directly via workflow setVariable on " + canonical
                );
            }
            Optional<Variable> variable = node.getVariable(name);
            VariableMemberAccessService memberAccess = variableMemberAccessService != null
                    ? variableMemberAccessService.getIfAvailable()
                    : null;
            ObjectAccessService access = objectAccessService != null
                    ? objectAccessService.getIfAvailable()
                    : null;
            if (variable.isPresent() && memberAccess != null) {
                memberAccess.requireWrite(variable.get(), canonical, auth);
            } else if (access != null) {
                access.requireWrite(canonical, auth);
            }
        }
        objectManager.setVariableValue(path, name, value);
    }

    @Override
    public void requireAuthorizedVariableRead(String path, String name) {
        if (!VariableAclRequestContext.isMemberEnforced()) {
            return;
        }
        PlatformObject node = objectManager.require(path);
        String canonical = node.path() != null ? node.path() : path;
        Authentication auth = VariableAclRequestContext.requireAuthentication();
        Optional<Variable> variable = node.getVariable(name);
        VariableMemberAccessService memberAccess = variableMemberAccessService != null
                ? variableMemberAccessService.getIfAvailable()
                : null;
        ObjectAccessService access = objectAccessService != null
                ? objectAccessService.getIfAvailable()
                : null;
        if (variable.isPresent() && memberAccess != null) {
            memberAccess.requireRead(variable.get(), canonical, auth);
        } else if (access != null) {
            access.requireRead(canonical, auth);
        }
    }

    @Override
    public void requireMemberInvokeEvent(String objectPath, String eventName) {
        if (!VariableAclRequestContext.isMemberEnforced()) {
            return;
        }
        ObjectAccessService access = objectAccessService != null
                ? objectAccessService.getIfAvailable()
                : null;
        if (access == null) {
            return;
        }
        Authentication auth = VariableAclRequestContext.requireAuthentication();
        PlatformObject node = objectManager.tree().findByPath(objectPath).orElse(null);
        String canonical = node != null && node.path() != null ? node.path() : objectPath;
        List<String> invokeRoles = node != null && node.events().get(eventName) != null
                ? node.events().get(eventName).invokeRoles()
                : List.of();
        access.requireMemberInvoke(canonical, "event", eventName, invokeRoles, auth);
    }

    @Override
    public void requireMemberInvokeWorkflow(String workflowPath) {
        if (!VariableAclRequestContext.isMemberEnforced()) {
            return;
        }
        ObjectAccessService access = objectAccessService != null
                ? objectAccessService.getIfAvailable()
                : null;
        if (access == null) {
            return;
        }
        Authentication auth = VariableAclRequestContext.requireAuthentication();
        access.requireMemberInvoke(workflowPath, "workflow", workflowPath, List.of(), auth);
    }

    @Override
    public void persistNodeTree(String path) {
        objectManager.persistNodeTree(path);
    }

    @Override
    public void ensureWorkflowStructure(String path) {
        structureService.ensureWorkflowStructure(path);
    }
}
