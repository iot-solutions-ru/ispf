package com.ispf.server.object;

import com.ispf.core.binding.BindingRule;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.application.function.ApplicationFunctionHandler;
import com.ispf.server.application.function.ApplicationFunctionStore;
import com.ispf.server.bootstrap.PlatformCatalogSortOrder;
import com.ispf.server.bootstrap.SystemObjectDescriptions;
import com.ispf.server.config.IspfRoles;
import com.ispf.server.driver.DriverRuntimeService;
import com.ispf.server.function.FunctionInvokeAccessService;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.persistence.ObjectNodeRepository;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.persistence.entity.ObjectNodeEntity;
import com.ispf.server.persistence.entity.ObjectVariableEntity;
import com.ispf.server.security.AuthorPrincipalResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Tree structure CRUD: create / delete / reorder / persistNodeTree and catalog folder helpers.
 * Extracted from {@link ObjectManager} (ADR-0048 Wave 4).
 */
@Service
public class TreeCrudService {

    private final ObjectManager objectManager;
    private final ObjectNodeRepository nodeRepository;
    private final ObjectVariableRepository variableRepository;
    private final ObjectEntityMapper mapper;
    private final ObjectProvider<VisualGroupService> visualGroupService;
    private final ObjectProvider<DriverRuntimeService> driverRuntimeService;
    private ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver;
    private ObjectProvider<FunctionInvokeAccessService> invokeAccessService;
    private ObjectProvider<ApplicationFunctionStore> applicationFunctionStore;
    private ObjectProvider<BindingRulesService> bindingRulesService;

    private static final Set<ObjectType> OWNED_AUTOMATION_TYPES = Set.of(
            ObjectType.WORKFLOW,
            ObjectType.CORRELATOR,
            ObjectType.SCHEDULE,
            ObjectType.PROCESS_PROGRAM
    );

    public TreeCrudService(
            @Lazy ObjectManager objectManager,
            ObjectNodeRepository nodeRepository,
            ObjectVariableRepository variableRepository,
            ObjectEntityMapper mapper,
            ObjectProvider<VisualGroupService> visualGroupService,
            ObjectProvider<DriverRuntimeService> driverRuntimeService
    ) {
        this.objectManager = objectManager;
        this.nodeRepository = nodeRepository;
        this.variableRepository = variableRepository;
        this.mapper = mapper;
        this.visualGroupService = visualGroupService;
        this.driverRuntimeService = driverRuntimeService;
    }

    @Autowired(required = false)
    void setSecurityProviders(
            ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver,
            ObjectProvider<FunctionInvokeAccessService> invokeAccessService,
            ObjectProvider<ApplicationFunctionStore> applicationFunctionStore,
            ObjectProvider<BindingRulesService> bindingRulesService
    ) {
        this.authorPrincipalResolver = authorPrincipalResolver;
        this.invokeAccessService = invokeAccessService;
        this.applicationFunctionStore = applicationFunctionStore;
        this.bindingRulesService = bindingRulesService;
    }

    @Transactional
    public PlatformObject create(
            String parentPath,
            String name,
            ObjectType type,
            String displayName,
            String description,
            String templateId
    ) {
        var objectTree = objectManager.tree();
        String fullPath = objectTree.resolveChildPath(parentPath, name);
        String leaf = fullPath.substring(fullPath.lastIndexOf('.') + 1);
        StoredTextLimits.requireAtMost(fullPath, StoredTextLimits.OBJECT_PATH, "path");
        StoredTextLimits.requireAtMost(
                displayName != null ? displayName : leaf,
                StoredTextLimits.DISPLAY_NAME,
                "displayName"
        );
        StoredTextLimits.requireAtMost(templateId, StoredTextLimits.TEMPLATE_ID, "templateId");
        if (objectTree.findByPath(fullPath).isPresent()) {
            throw new IllegalArgumentException("Object already exists: " + fullPath);
        }
        String canonicalParent = fullPath.substring(0, fullPath.lastIndexOf('.'));
        if (objectTree.findByPath(canonicalParent).isPresent()) {
            // Cached parent. require still rejects a row deleted on another cluster node.
            objectManager.require(parentPath);
        } else {
            Optional<ObjectNodeEntity> storedParent = nodeRepository.findByPath(canonicalParent);
            if (storedParent.isEmpty()) {
                // require reloads a path that is not in memory and, on a cluster, drops
                // every in-memory descendant when the row is already gone. A rejected
                // create must not do that.
                throw new ObjectNotFoundException(parentPath);
            }
            objectManager.require(parentPath);
        }
        PlatformObject node = new PlatformObject(
                UUID.randomUUID().toString(),
                fullPath,
                type,
                displayName,
                description,
                templateId,
                PlatformCatalogSortOrder.forPath(fullPath).orElseGet(() -> nextSortOrder(canonicalParent))
        );
        objectTree.register(node);
        forgetCreatedNodeIfTransactionRollsBack(fullPath);
        node.setRevision(1L);
        node.setLastChangedBy(ObjectRevisionContext.actor());
        node.setLastChangedAt(Instant.now());
        objectManager.persistNode(node);
        objectManager.publish(ObjectChangeEvent.of(ObjectChangeType.CREATED, fullPath, node.revision(), node.lastChangedBy()));
        return node;
    }

    /**
     * {@code register} updates the live tree before the database insert commits. A later failure
     * in the same transaction rolls the row back and must drop the node, or a rejected create
     * stays readable.
     */
    private void forgetCreatedNodeIfTransactionRollsBack(String path) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    objectManager.removePathFromMemoryIfPresent(path);
                }
            }
        });
    }

    @Transactional
    public void reorderChildren(String parentPath, List<String> orderedPaths) {
        if (parentPath == null || parentPath.isBlank()) {
            throw new IllegalArgumentException("parentPath is required");
        }
        var objectTree = objectManager.tree();
        PlatformObject parent = objectTree.require(parentPath);
        String canonicalParent = parent.path();
        List<PlatformObject> children = structuralChildrenOf(canonicalParent);
        if (children.isEmpty()) {
            throw new IllegalArgumentException("No children under: " + parentPath);
        }
        if (orderedPaths == null || orderedPaths.size() != children.size()) {
            throw new IllegalArgumentException("orderedPaths must list all direct children");
        }
        List<String> canonicalOrdered = orderedPaths.stream()
                .map(path -> objectTree.require(path).path())
                .toList();
        Set<String> expected = children.stream().map(PlatformObject::path).collect(Collectors.toSet());
        Set<String> provided = new LinkedHashSet<>(canonicalOrdered);
        if (!expected.equals(provided)) {
            throw new IllegalArgumentException("orderedPaths must match direct children of " + parentPath);
        }
        for (int index = 0; index < canonicalOrdered.size(); index++) {
            String path = canonicalOrdered.get(index);
            PlatformObject node = objectTree.require(path);
            node.setSortOrder(index);
            objectManager.persistNode(node);
        }
        objectManager.publish(ObjectChangeEvent.of(ObjectChangeType.UPDATED, canonicalParent));
    }

    /** Direct children visible in the structural tree (excludes visual-group members). */
    List<PlatformObject> structuralChildrenOf(String parentPath) {
        VisualGroupService groups = visualGroupService.getIfAvailable();
        return objectManager.tree().childrenOf(parentPath).stream()
                .filter(node -> groups == null || !groups.isHiddenFromStructuralTree(node.path()))
                .toList();
    }

    @Transactional
    public PlatformObject reconcileType(String path, ObjectType expectedType) {
        PlatformObject node = objectManager.tree().require(path);
        String canonical = node.path();
        if (node.type() != expectedType) {
            objectManager.tree().updateNodeType(canonical, expectedType);
            objectManager.persistNode(node);
            objectManager.publish(ObjectChangeEvent.of(ObjectChangeType.UPDATED, canonical));
        }
        return node;
    }

    @Transactional
    public void ensureSystemCatalogFolder(String path, ObjectType type, String templateId) {
        SystemObjectDescriptions.Entry entry = SystemObjectDescriptions.resolve(path)
                .orElseThrow(() -> new IllegalStateException("Missing system description: " + path));
        String canonicalPath = objectManager.tree().requireVisiblePath(path);
        if (objectManager.tree().findByPath(canonicalPath).isPresent()) {
            objectManager.updateInfo(canonicalPath, entry.displayName(), entry.description());
            reconcileType(canonicalPath, type);
            return;
        }
        Optional<ObjectNodeEntity> persisted = nodeRepository.findByPath(canonicalPath);
        if (persisted.isPresent()) {
            attachPersistedNode(persisted.get());
            objectManager.updateInfo(canonicalPath, entry.displayName(), entry.description());
            reconcileType(canonicalPath, type);
            return;
        }
        int lastDot = canonicalPath.lastIndexOf('.');
        create(
                canonicalPath.substring(0, lastDot),
                canonicalPath.substring(lastDot + 1),
                type,
                entry.displayName(),
                entry.description(),
                templateId
        );
    }

    private void attachPersistedNode(ObjectNodeEntity entity) {
        if (objectManager.tree().findByPath(entity.getPath()).isPresent()) {
            return;
        }
        PlatformObject node = new PlatformObject(
                entity.getId(),
                entity.getPath(),
                entity.getType(),
                entity.getDisplayName(),
                entity.getDescription(),
                entity.getTemplateId(),
                entity.getSortOrder(),
                entity.getRevision(),
                entity.getLastChangedBy(),
                entity.getLastChangedAt(),
                entity.getCreatedAt()
        );
        node.setappliedBlueprintIds(mapper.readappliedBlueprintIds(entity.getappliedBlueprintIdsJson()));
        node.setBlueprintContributions(mapper.readBlueprintContributions(entity.getBlueprintContributionsJson()));
        node.setBindingAuditEnabled(entity.isBindingAuditEnabled());
        node.setFunctionAuditEnabled(entity.isFunctionAuditEnabled());
        node.setEventJournalEnabled(entity.isEventJournalEnabled());
        for (EventDescriptor event : mapper.readEvents(entity.getEventsJson())) {
            node.addEvent(event);
        }
        for (FunctionDescriptor function : mapper.readFunctions(entity.getFunctionsJson())) {
            node.addFunction(function);
        }
        objectManager.tree().register(node);
        for (ObjectVariableEntity varEntity : variableRepository.findByObjectPathIn(List.of(entity.getPath()))) {
            node.addVariable(mapper.toVariable(varEntity));
        }
    }

    /**
     * A missing path throws before any row is written. That exception must not mark a caller's
     * transaction rollback-only: bulk delete catches it per path and still commits the paths that
     * were removed in the same request.
     */
    @Transactional(noRollbackFor = ObjectNotFoundException.class)
    public void delete(String path) {
        if (path == null || path.isBlank() || "root".equals(path)) {
            throw new IllegalArgumentException("Cannot delete root object");
        }
        String canonical = objectManager.tree().requireVisiblePath(path);
        if ("root".equals(canonical)) {
            throw new IllegalArgumentException("Cannot delete root object");
        }
        List<ObjectNodeEntity> toDelete = nodeRepository.findByPathPrefixOrderByPathLengthDesc(canonical);
        if (toDelete.isEmpty() && objectManager.tree().findByPath(canonical).isEmpty()) {
            throw new ObjectNotFoundException(path);
        }
        guardSubtreeDelete(canonical, toDelete);
        stopDriversUnder(canonical);
        objectManager.removePathFromMemoryIfPresent(canonical);
        for (ObjectNodeEntity entity : toDelete) {
            variableRepository.deleteByObjectPath(entity.getPath());
            nodeRepository.deleteById(entity.getId());
        }
        objectManager.publish(ObjectChangeEvent.of(ObjectChangeType.DELETED, canonical));
    }

    private void guardSubtreeDelete(String canonicalRoot, List<ObjectNodeEntity> toDelete) {
        AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                ? authorPrincipalResolver.getIfAvailable()
                : null;
        if (resolver == null) {
            return;
        }
        Authentication caller = resolver.currentAuthentication();
        if (!resolver.isCallerAuthEnforced(caller)
                || !resolver.isAuthenticated(caller)
                || IspfRoles.isGlobalAdmin(caller)) {
            return;
        }
        Set<String> candidatePaths = new LinkedHashSet<>();
        candidatePaths.add(canonicalRoot);
        String prefix = canonicalRoot + ".";
        for (PlatformObject live : objectManager.tree().all()) {
            if (live.path().equals(canonicalRoot) || live.path().startsWith(prefix)) {
                candidatePaths.add(live.path());
            }
        }
        for (ObjectNodeEntity entity : toDelete) {
            candidatePaths.add(entity.getPath());
        }
        FunctionInvokeAccessService invokeAccess = invokeAccessService != null
                ? invokeAccessService.getIfAvailable()
                : null;
        ApplicationFunctionStore appStore = applicationFunctionStore != null
                ? applicationFunctionStore.getIfAvailable()
                : null;
        BindingRulesService rulesService = bindingRulesService != null
                ? bindingRulesService.getIfAvailable()
                : null;
        for (String candidatePath : candidatePaths) {
            PlatformObject node = objectManager.tree().findByPath(candidatePath).orElse(null);
            if (node != null) {
                if (node.type() != null && OWNED_AUTOMATION_TYPES.contains(node.type())) {
                    String owner = node.getVariable("owner")
                            .flatMap(Variable::value)
                            .map(r -> r.firstRow().get("value"))
                            .map(Object::toString)
                            .filter(v -> !v.isBlank())
                            .orElse(null);
                    if (resolver.isOwnerProtectedFromCaller(owner, candidatePath)) {
                        throw new ResponseStatusException(
                                HttpStatus.FORBIDDEN,
                                "Non-admin cannot delete admin-owned "
                                        + node.type().name().toLowerCase(java.util.Locale.ROOT) + ": " + candidatePath
                        );
                    }
                }
                for (FunctionDescriptor fn : node.functions().values()) {
                    if (fn.runAs()) {
                        throw new ResponseStatusException(
                                HttpStatus.FORBIDDEN,
                                "Non-admin cannot delete object holding runAs function " + fn.name() + " on " + candidatePath
                        );
                    }
                    if (invokeAccess != null && !invokeAccess.canInvoke(candidatePath, fn.name(), fn.invokeRoles(), caller)) {
                        throw new ResponseStatusException(
                                HttpStatus.FORBIDDEN,
                                "Non-admin cannot delete object holding protected function " + fn.name() + " on " + candidatePath
                        );
                    }
                }
                if (rulesService != null) {
                    for (BindingRule rule : rulesService.readRules(node)) {
                        if (resolver.isOwnerProtectedFromCaller(rule.author(), candidatePath)) {
                            throw new ResponseStatusException(
                                    HttpStatus.FORBIDDEN,
                                    "Non-admin cannot delete object holding admin-authored binding rule "
                                            + rule.id() + " on " + candidatePath
                            );
                        }
                    }
                }
            }
            if (appStore != null) {
                for (ApplicationFunctionHandler.DeployedFunction df : appStore.listLatestByObjectPath(candidatePath)) {
                    if (df.runAs()) {
                        throw new ResponseStatusException(
                                HttpStatus.FORBIDDEN,
                                "Non-admin cannot delete object holding deployed runAs function "
                                        + df.functionName() + " on " + candidatePath
                        );
                    }
                    List<String> invokeRoles = node != null && node.functions().get(df.functionName()) != null
                            ? node.functions().get(df.functionName()).invokeRoles()
                            : List.of();
                    if (invokeAccess != null && !invokeAccess.canInvoke(candidatePath, df.functionName(), invokeRoles, caller)) {
                        throw new ResponseStatusException(
                                HttpStatus.FORBIDDEN,
                                "Non-admin cannot delete object holding protected deployed function "
                                        + df.functionName() + " on " + candidatePath
                        );
                    }
                }
            }
        }
    }

    /**
     * Stops every in-memory driver for {@code path} and its descendants before the tree node is removed.
     * HTTP / bulk / agent deletes all go through this path; without it polls keep enqueuing for ghosts.
     */
    private void stopDriversUnder(String path) {
        DriverRuntimeService runtime = driverRuntimeService.getIfAvailable();
        if (runtime == null) {
            return;
        }
        String prefix = path + ".";
        for (String activePath : runtime.activeDevicePaths()) {
            if (activePath.equals(path) || activePath.startsWith(prefix)) {
                runtime.stopIfRunning(activePath);
            }
        }
    }

    @Transactional
    public void persistNodeTree(String path) {
        PlatformObject node = objectManager.tree().require(path);
        String canonical = node.path();
        objectManager.persistNode(node);
        for (Variable variable : node.variables().values()) {
            objectManager.persistVariable(canonical, variable);
        }
        objectManager.publish(ObjectChangeEvent.of(ObjectChangeType.UPDATED, canonical));
    }

    private int nextSortOrder(String parentPath) {
        return objectManager.tree().childrenOf(parentPath).stream()
                .mapToInt(PlatformObject::sortOrder)
                .max()
                .orElse(-1) + 1;
    }
}
