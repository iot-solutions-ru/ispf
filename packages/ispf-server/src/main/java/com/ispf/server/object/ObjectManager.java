package com.ispf.server.object;

import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.HistorySampleMode;
import com.ispf.core.object.Variable;
import com.ispf.core.object.VariableStorageMode;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.server.bootstrap.PlatformBootstrap;
import com.ispf.server.bootstrap.SystemObjectDescriptions;
import com.ispf.server.config.BootstrapProperties;
import com.ispf.server.federation.FederationPaths;
import com.ispf.server.history.VariableHistoryService;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.persistence.ObjectNodeRepository;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.persistence.entity.ObjectNodeEntity;
import com.ispf.server.persistence.entity.ObjectVariableEntity;
import com.ispf.server.object.pubsub.ObjectChangePublicationService;
import com.ispf.server.platform.ClusterPlatformBootstrapService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Central facade for object tree operations with database persistence and change events.
 * Tree CRUD, variable config ops, and blueprint bootstrap live in focused collaborators
 * (ADR-0048 Wave 4); cluster replica sync continues to call reload/sync APIs here.
 */
@Service
public class ObjectManager {

    private final ObjectTree objectTree = new ObjectTree();
    private final ObjectNodeRepository nodeRepository;
    private final ObjectVariableRepository variableRepository;
    private final ObjectEntityMapper mapper;
    private final PlatformBootstrap platformBootstrap;
    private final BootstrapProperties bootstrapProperties;
    private final ObjectChangePublicationService publicationService;
    private final ObjectProvider<ObjectManager> self;
    private final ObjectConfigAuditService configAuditService;
    private final ObjectProvider<ClusterPlatformBootstrapService> clusterBootstrapService;
    private final ObjectProvider<DriverTelemetryService> driverTelemetryService;
    private final ObjectTreeBootstrapFacade bootstrapFacade;
    private final TreeCrudService treeCrudService;
    private final ObjectVariableService variableService;
    private final ObjectTreeLoadSyncService loadSyncService;
    private final ObjectMetadataService metadataService;
    private final ObjectProvider<VariableHistoryService> variableHistoryService;
    private final ConcurrentHashMap<String, Object> variablePersistLocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> nodePersistLocks = new ConcurrentHashMap<>();
    /**
     * Tree-wide structural lock. Whole-tree operations ({@link #initialize()},
     * {@link #reloadFromDatabase()}) take the write side; per-path follower syncs take the
     * read side plus the per-path monitor from {@link #lockForNode(String)}, so syncs for
     * different paths run concurrently instead of serializing on this instance.
     * Lock order everywhere: {@code treeSyncLock} → per-path monitor (never the reverse).
     */
    private final ReentrantReadWriteLock treeSyncLock = new ReentrantReadWriteLock();
    private volatile boolean initialized;

    public ObjectManager(
            ObjectNodeRepository nodeRepository,
            ObjectVariableRepository variableRepository,
            ObjectEntityMapper mapper,
            PlatformBootstrap platformBootstrap,
            BootstrapProperties bootstrapProperties,
            @org.springframework.context.annotation.Lazy ObjectChangePublicationService publicationService,
            ObjectProvider<ObjectManager> self,
            ObjectConfigAuditService configAuditService,
            ObjectProvider<ClusterPlatformBootstrapService> clusterBootstrapService,
            ObjectProvider<DriverTelemetryService> driverTelemetryService,
            ObjectTreeBootstrapFacade bootstrapFacade,
            @Lazy TreeCrudService treeCrudService,
            @Lazy ObjectVariableService variableService,
            @Lazy ObjectTreeLoadSyncService loadSyncService,
            @Lazy ObjectMetadataService metadataService,
            ObjectProvider<VariableHistoryService> variableHistoryService
    ) {
        this.nodeRepository = nodeRepository;
        this.variableRepository = variableRepository;
        this.mapper = mapper;
        this.platformBootstrap = platformBootstrap;
        this.bootstrapProperties = bootstrapProperties;
        this.publicationService = publicationService;
        this.self = self;
        this.configAuditService = configAuditService;
        this.clusterBootstrapService = clusterBootstrapService;
        this.driverTelemetryService = driverTelemetryService;
        this.bootstrapFacade = bootstrapFacade;
        this.treeCrudService = treeCrudService;
        this.variableService = variableService;
        this.loadSyncService = loadSyncService;
        this.metadataService = metadataService;
        this.variableHistoryService = variableHistoryService;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @Transactional
    public void initialize() {
        if (initialized) {
            return;
        }
        ObjectTreeTenantContext.runUnscoped(() -> {
            treeSyncLock.writeLock().lock();
            try {
                if (initialized) {
                    return;
                }
                bootstrapFacade.prepareClusterFixtureRole();
                if (nodeRepository.existsByPath("root.platform")) {
                    loadSyncService.loadFromDatabase();
                    ensureBootstrapNodes();
                } else {
                    seedPlatformStructure();
                }
                bootstrapFacade.runCatalogAndFixtures(this);
            } finally {
                treeSyncLock.writeLock().unlock();
            }
        });
    }

    public boolean isInitialized() {
        return initialized;
    }

    public void markInitialized() {
        initialized = true;
    }

    public ObjectTree tree() {
        return objectTree;
    }

    public PlatformObject require(String path) {
        Optional<PlatformObject> found = objectTree.findByPath(path);
        ClusterPlatformBootstrapService cluster = clusterBootstrapService.getIfAvailable();
        if (found.isPresent()) {
            String canonical = found.get().path();
            if (isInitialized() && cluster != null && cluster.isClusterActive()
                    && nodeRepository.findByPath(canonical).isEmpty()) {
                removePathFromMemoryIfPresent(canonical);
                throw new ObjectNotFoundException(path);
            }
            return found.get();
        }
        String canonicalVisible = objectTree.requireVisiblePath(path);
        if (cluster != null && cluster.isClusterActive()) {
            reloadPathFromDatabase(canonicalVisible);
        }
        return objectTree.require(path);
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
        return treeCrudService.create(parentPath, name, type, displayName, description, templateId);
    }

    @Transactional
    public void reorderChildren(String parentPath, List<String> orderedPaths) {
        treeCrudService.reorderChildren(parentPath, orderedPaths);
    }

    /** Direct children visible in the structural tree (excludes visual-group members). */
    List<PlatformObject> structuralChildrenOf(String parentPath) {
        return treeCrudService.structuralChildrenOf(parentPath);
    }

    @Transactional
    public PlatformObject reconcileType(String path, ObjectType expectedType) {
        return treeCrudService.reconcileType(path, expectedType);
    }

    @Transactional
    public void ensureSystemCatalogFolder(String path, ObjectType type, String templateId) {
        treeCrudService.ensureSystemCatalogFolder(path, type, templateId);
    }

    @Transactional
    public PlatformObject updateInfo(String path, String displayName, String description) {
        return metadataService.updateInfo(path, displayName, description);
    }

    @Transactional
    public PlatformObject updateBindingAuditEnabled(String path, boolean enabled) {
        return metadataService.updateBindingAuditEnabled(path, enabled);
    }

    public boolean isBindingAuditEnabled(String path) {
        return metadataService.isBindingAuditEnabled(path);
    }

    @Transactional
    public PlatformObject updateFunctionAuditEnabled(String path, boolean enabled) {
        return metadataService.updateFunctionAuditEnabled(path, enabled);
    }

    public boolean isFunctionAuditEnabled(String path) {
        return metadataService.isFunctionAuditEnabled(path);
    }

    @Transactional
    public PlatformObject updateEventJournalEnabled(String path, boolean enabled) {
        return metadataService.updateEventJournalEnabled(path, enabled);
    }

    public boolean isEventJournalEnabled(String path) {
        return metadataService.isEventJournalEnabled(path);
    }

    @Transactional
    public void delete(String path) {
        treeCrudService.delete(path);
    }

    public Variable setDriverTelemetryValue(String path, String name, DataRecord value) {
        return driverTelemetryService.getObject().setDriverTelemetryValue(path, name, value);
    }

    public Variable setDriverTelemetryValue(String path, String name, DataRecord value, Instant observedAt) {
        return driverTelemetryService.getObject().setDriverTelemetryValue(path, name, value, observedAt);
    }

    /**
     * Event-journal-only fast path: skip RAM live-value update — journal stores do not need
     * object-tree computed value per tick. Historian-only path updates RAM (see above).
     */
    Variable resolveDriverTelemetryVariable(String path, String name, DataRecord value) {
        PlatformObject node = objectTree.require(path);
        return node.getVariable(name).orElseGet(() -> {
            Variable created = new Variable(name, value.schema(), true, false, null);
            node.addVariable(created);
            return created;
        });
    }

    public Variable setDriverTelemetryValueDirect(String path, String name, DataRecord value) {
        return applyDriverTelemetryInMemory(path, name, value);
    }

    Variable applyDriverTelemetryInMemory(String path, String name, DataRecord value) {
        // Memory only. require() re-reads the node from Postgres while the cluster is on,
        // which caps historian ingress at a few hundred samples per second.
        PlatformObject node = objectTree.require(path);
        Variable variable = node.getVariable(name).orElseGet(() -> {
            Variable created = new Variable(name, value.schema(), true, false, null);
            node.addVariable(created);
            return created;
        });
        variable.setComputedValue(value.projectedOnto(variable.schema()));
        return variable;
    }

    /**
     * Driver read projected onto the variable field list, when that variable already exists.
     * Callers that publish or store the tick should use this record so extra columns stay out.
     */
    DataRecord alignDriverTelemetry(String path, String name, DataRecord value) {
        if (value == null) {
            return null;
        }
        return objectTree.findByPath(path)
                .flatMap(node -> node.getVariable(name))
                .map(variable -> value.projectedOnto(variable.schema()))
                .orElse(value);
    }

    /** See {@link ObjectVariableService#guardWorkflowWrite}. */
    public <T> T guardWorkflowWrite(PlatformObject node, String name, DataRecord value, java.util.function.Supplier<T> write) {
        return variableService.guardWorkflowWrite(node, name, value, write);
    }

    /** In-memory variable update for high-frequency driver/runtime data (no DB flush per tick). */
    public Variable setRuntimeVariableValue(String path, String name, DataRecord value, boolean publishEvent) {
        PlatformObject node = objectTree.require(path);
        if (node.type() == ObjectType.WORKFLOW) {
            return variableService.guardWorkflowWrite(
                    node, name, value, () -> applyRuntimeVariableValue(node, name, value, publishEvent));
        }
        return applyRuntimeVariableValue(node, name, value, publishEvent);
    }

    private Variable applyRuntimeVariableValue(PlatformObject node, String name, DataRecord value, boolean publishEvent) {
        String path = node.path();
        Variable[] written = new Variable[1];
        variableService.runWithWriteLocks(path, node, name, () ->
                written[0] = applyRuntimeVariableValueUnderLock(path, name, value, publishEvent));
        return written[0];
    }

    /**
     * {@code reloadFromDatabase} replaces non-root nodes without the variable locks. A runtime
     * write that waited on those locks must update the node that is in the tree now.
     */
    private Variable applyRuntimeVariableValueUnderLock(String path, String name, DataRecord value, boolean publishEvent) {
        PlatformObject node = objectTree.require(path);
        String canonicalPath = node.path();
        DataRecord normalized = value == null ? null : variableService.normalizeExternalValue(node, name, value);
        Variable variable = node.getVariable(name).orElseGet(() -> {
            Variable created = new Variable(name, normalized != null ? normalized.schema() : value.schema(), true, false, null);
            node.addVariable(created);
            return created;
        });
        DataRecord stored = normalized == null ? null : normalized.projectedOnto(variable.schema());
        variable.setComputedValue(stored);
        if (publishEvent) {
            publish(ObjectChangeEvent.variableUpdated(canonicalPath, name, false, true, null, stored, null));
        }
        return variable;
    }

    @Transactional
    public Variable setVariableValue(String path, String name, DataRecord value) {
        return variableService.setVariableValue(path, name, value);
    }

    @Transactional
    public Variable setVariableValue(String path, String name, DataRecord value, Instant observedAt) {
        return variableService.setVariableValue(path, name, value, observedAt);
    }

    @Transactional
    public void deleteVariable(String path, String name) {
        variableService.deleteVariable(path, name);
    }

    /** Deletes DB row for a variable already removed from the in-memory tree (ADR-0058 detach). */
    @Transactional
    public void purgeVariablePersistence(String path, String name) {
        variableRepository.deleteByObjectPathAndName(path, name);
        VariableHistoryService history = variableHistoryService.getIfAvailable();
        if (history != null) {
            history.forgetVariable(path, name);
        }
    }

    @Transactional
    public Variable createVariable(
            String path,
            String name,
            DataSchema schema,
            boolean readable,
            boolean writable,
            DataRecord initialValue,
            boolean historyEnabled,
            Integer historyRetentionDays
    ) {
        return variableService.createVariable(
                path,
                name,
                schema,
                readable,
                writable,
                initialValue,
                historyEnabled,
                historyRetentionDays
        );
    }

    @Transactional
    public Variable createVariable(
            String path,
            String name,
            DataSchema schema,
            boolean readable,
            boolean writable,
            DataRecord initialValue,
            boolean historyEnabled,
            Integer historyRetentionDays,
            List<String> readRoles,
            List<String> writeRoles
    ) {
        return variableService.createVariable(
                path,
                name,
                schema,
                readable,
                writable,
                initialValue,
                historyEnabled,
                historyRetentionDays,
                readRoles,
                writeRoles
        );
    }

    @Transactional
    public Variable updateVariableDefinition(
            String path,
            String name,
            Boolean readable,
            Boolean writable
    ) {
        return variableService.updateVariableDefinition(path, name, readable, writable);
    }

    @Transactional
    public Variable updateVariableDefinition(
            String path,
            String name,
            Boolean readable,
            Boolean writable,
            List<String> readRoles,
            List<String> writeRoles
    ) {
        return variableService.updateVariableDefinition(path, name, readable, writable, readRoles, writeRoles);
    }

    @Transactional
    public Variable updateVariableDefinition(
            String path,
            String name,
            Boolean readable,
            Boolean writable,
            List<String> readRoles,
            List<String> writeRoles,
            DataSchema schema
    ) {
        return variableService.updateVariableDefinition(
                path,
                name,
                readable,
                writable,
                readRoles,
                writeRoles,
                schema
        );
    }

    @Transactional
    public FunctionDescriptor upsertFunction(String path, FunctionDescriptor function) {
        return variableService.upsertFunction(path, function);
    }

    @Transactional
    public void deleteFunction(String path, String name) {
        variableService.deleteFunction(path, name);
    }

    @Transactional
    public EventDescriptor upsertEvent(String path, EventDescriptor event) {
        return variableService.upsertEvent(path, event);
    }

    @Transactional
    public void deleteEvent(String path, String name) {
        variableService.deleteEvent(path, name);
    }

    @Transactional
    public Variable updateVariableHistory(
            String path,
            String name,
            boolean historyEnabled,
            Integer historyRetentionDays,
            String telemetryPublishMode
    ) {
        return variableService.updateVariableHistory(
                path,
                name,
                historyEnabled,
                historyRetentionDays,
                telemetryPublishMode
        );
    }

    @Transactional
    public Variable updateVariableHistory(
            String path,
            String name,
            boolean historyEnabled,
            Integer historyRetentionDays,
            String telemetryPublishMode,
            HistorySampleMode historySampleMode,
            Boolean includePreviousValueInEvent,
            VariableStorageMode storageMode
    ) {
        return variableService.updateVariableHistory(
                path,
                name,
                historyEnabled,
                historyRetentionDays,
                telemetryPublishMode,
                historySampleMode,
                includePreviousValueInEvent,
                storageMode
        );
    }

    @Transactional
    public Variable setSystemVariableValue(String path, String name, DataRecord value) {
        return variableService.setSystemVariableValue(path, name, value);
    }

    /**
     * Schedule action pair only ({@code actionType} and {@code actionJson}). Not a general variable write.
     * The rows are flushed before the live node, including {@code owner} and the revision, changes.
     * {@code stampOwner} records the caller as {@code owner} in that same write.
     */
    @Transactional
    public void applyPreparedVariableValues(String path, Map<String, DataRecord> values, boolean stampOwner) {
        variableService.applyPreparedVariableValues(path, values, stampOwner);
    }

    /**
     * Holds both schedule action locks, in the same order as a single-field write of either field.
     * The pair consistency check belongs inside {@code body}.
     */
    public void runWithScheduleActionLocks(String path, Runnable body) {
        variableService.runWithScheduleActionLocks(path, body);
    }

    public boolean hasStoredVariable(String path, String name) {
        return variableRepository.findByObjectPathAndName(path, name).isPresent();
    }

    public boolean canRestoreVariableRoles(List<String> readRoles, List<String> writeRoles) {
        return variableService.canRestoreRoles(readRoles, writeRoles);
    }

    @Transactional
    public Variable upsertSystemVariable(
            String path,
            String name,
            DataSchema schema,
            DataRecord value
    ) {
        return variableService.upsertSystemVariable(path, name, schema, value);
    }

    @Transactional
    public void persistNodeTree(String path) {
        treeCrudService.persistNodeTree(path);
    }

    private void ensureBootstrapNodes() {
        ensureBootstrapNode("root.platform.operator-apps", ObjectType.OPERATOR_APPS, "app-folder-v1");
        ensureBootstrapNode("root.platform.alert-rules", ObjectType.ALERT_RULES, null);
        ensureBootstrapNode("root.platform.correlators", ObjectType.CORRELATORS, null);
        ensureBootstrapNode("root.platform.queries", ObjectType.QUERIES, null);
        ensureBootstrapNode("root.platform.event-filters", ObjectType.EVENT_FILTERS, null);
        // Fresh installs get this folder from PlatformBootstrap. An upgraded database already
        // has root.platform, so that seed does not run and the folder was missing until created by hand.
        ensureBootstrapNode("root.platform.sim-models", ObjectType.SIM_MODELS, null);
        if (bootstrapProperties.isMesCatalogEnabled()) {
            ensureBootstrapNode("root.platform.mes", ObjectType.CUSTOM, null);
        }
        ensureBootstrapNode(FederationPaths.FEDERATION_ROOT, ObjectType.AGENT, null);
        ensureBootstrapNode("root.tenant", ObjectType.TENANT, null);
    }

    private void ensureBootstrapNode(String path, ObjectType type, String templateId) {
        SystemObjectDescriptions.Entry entry = SystemObjectDescriptions.resolve(path)
                .orElseThrow(() -> new IllegalStateException("Missing system description: " + path));
        if (objectTree.findByPath(path).isPresent()) {
            updateInfo(path, entry.displayName(), entry.description());
            reconcileType(path, type);
            return;
        }
        Optional<ObjectNodeEntity> persisted = nodeRepository.findByPath(path);
        if (persisted.isPresent()) {
            loadSyncService.registerNodeFromEntity(
                    persisted.get(),
                    loadSyncService.loadVariablesByPath(List.of(path)).getOrDefault(path, List.of())
            );
            updateInfo(path, entry.displayName(), entry.description());
            reconcileType(path, type);
            return;
        }
        int lastDot = path.lastIndexOf('.');
        String parentPath = path.substring(0, lastDot);
        String name = path.substring(lastDot + 1);
        create(parentPath, name, type, entry.displayName(), entry.description(), templateId);
    }

    private void seedPlatformStructure() {
        platformBootstrap.initialize(objectTree);
        persistAll();
    }

    private void persistAll() {
        for (PlatformObject node : objectTree.all()) {
            persistNode(node);
            for (Variable variable : node.variables().values()) {
                persistVariable(node.path(), variable);
            }
        }
    }

    public void reloadFromDatabase() {
        ObjectTreeTenantContext.runUnscoped(() -> {
            treeSyncLock.writeLock().lock();
            try {
                loadSyncService.reloadFromDatabase(this::ensureBootstrapNodes);
            } finally {
                treeSyncLock.writeLock().unlock();
            }
            loadSyncService.afterFullReload();
        });
    }

    public void syncPathFromDatabase(String path) {
        String canonical = canonicalSyncPath(path);
        if (canonical == null) {
            return;
        }
        ObjectTreeTenantContext.runUnscoped(() -> {
            withPathSyncLock(canonical, () -> loadSyncService.syncPathFromDatabase(canonical));
            loadSyncService.afterPathReloaded(canonical);
        });
    }

    /**
     * Resolves a caller-supplied path to the canonical form in the caller's active scope before the
     * sync runs unscoped; returns {@code null} when the path is not visible to that scope.
     */
    private static String canonicalSyncPath(String path) {
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        if (scope.isUnscoped()) {
            return path;
        }
        if (path == null || !ObjectTreeTenantContext.isValidPath(path)) {
            return null;
        }
        String canonical = ObjectTreeTenantContext.canonicalizeInputPath(path, scope);
        return ObjectTreeTenantContext.isCanonicalVisible(canonical, scope) ? canonical : null;
    }

    /**
     * Reloads node metadata and all persisted variables from PostgreSQL (cluster follower sync).
     * Removes RAM variables absent in PG; drops the path from RAM when the node no longer exists.
     */
    public void reloadPathFromDatabase(String path) {
        String canonical = canonicalSyncPath(path);
        if (canonical == null) {
            return;
        }
        ObjectTreeTenantContext.runUnscoped(() -> {
            withPathSyncLock(canonical, () -> loadSyncService.reloadPathFromDatabase(canonical));
            loadSyncService.afterPathReloaded(canonical);
        });
    }

    /** Reloads a persisted config variable from PostgreSQL (cluster follower sync). */
    public void syncVariableFromDatabase(String path, String name) {
        String canonical = canonicalSyncPath(path);
        if (canonical == null) {
            return;
        }
        ObjectTreeTenantContext.runUnscoped(() -> {
            boolean[] loadedWholePath = {false};
            withPathSyncLock(canonical, () -> loadedWholePath[0] = loadSyncService.syncVariableFromDatabase(canonical, name));
            if (loadedWholePath[0]) {
                loadSyncService.afterPathReloaded(canonical);
            } else {
                loadSyncService.afterVariableSynced(canonical, name);
            }
        });
    }

    public void removePathFromMemoryIfPresent(String path) {
        if (path == null || path.isBlank() || "root".equals(path)) {
            return;
        }
        String canonical = objectTree.resolveVisiblePath(path).orElse(null);
        if (canonical == null || "root".equals(canonical)) {
            return;
        }
        withPathSyncLock(canonical, () -> {
            if (objectTree.findByPath(canonical).isPresent()
                    || !objectTree.findByPathPrefix(canonical + ".").isEmpty()) {
                objectTree.delete(canonical);
            }
            VariableHistoryService history = variableHistoryService.getIfAvailable();
            if (history != null) {
                history.forgetPath(canonical);
            }
        });
        if (loadSyncService != null) {
            loadSyncService.evictSubtreeCaches(canonical);
        }
    }

    /**
     * Shared tree lock + per-path monitor. Re-entrant on both levels, and a thread that holds
     * the write lock (bootstrap / full reload) may still call these helpers for individual paths.
     */
    private void withPathSyncLock(String path, Runnable action) {
        treeSyncLock.readLock().lock();
        try {
            synchronized (lockForNode(path == null ? "" : path)) {
                action.run();
            }
        } finally {
            treeSyncLock.readLock().unlock();
        }
    }

    void persistNode(PlatformObject node) {
        if (node.id() == null || node.id().isBlank()) {
            throw new IllegalStateException("Cannot persist node without id: " + node.path());
        }
        synchronized (lockForNode(node.path())) {
            Optional<ObjectNodeEntity> existing = nodeRepository.findByPath(node.path());
            if (existing.isPresent()) {
                ObjectNodeEntity entity = existing.get();
                mapper.copyNodeFields(entity, node);
                nodeRepository.save(entity);
                return;
            }
            // Inserts run in REQUIRES_NEW so a duplicate-key race rolls back only the short TX
            // and does not mark the outer ApplicationReady transaction rollback-only / poison
            // the Hibernate session (AssertionFailure on later flush).
            try {
                self.getObject().insertNodeInNewTx(node);
            } catch (DataIntegrityViolationException duplicate) {
                ObjectNodeEntity raced = nodeRepository.findByPath(node.path()).orElseThrow(() -> duplicate);
                mapper.copyNodeFields(raced, node);
                nodeRepository.save(raced);
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void insertNodeInNewTx(PlatformObject node) {
        if (nodeRepository.findByPath(node.path()).isPresent()) {
            return;
        }
        ObjectNodeEntity created = new ObjectNodeEntity();
        created.setId(node.id());
        mapper.copyNodeFields(created, node);
        nodeRepository.saveAndFlush(created);
    }

    Object lockForVariable(String path, String name) {
        return variablePersistLocks.computeIfAbsent(path + '\0' + name, ignored -> new Object());
    }

    private Object lockForNode(String path) {
        return nodePersistLocks.computeIfAbsent(path, ignored -> new Object());
    }

    void persistVariable(String path, Variable variable) {
        synchronized (lockForVariable(path, variable.name())) {
            Optional<ObjectVariableEntity> existing =
                    variableRepository.findByObjectPathAndName(path, variable.name());
            if (existing.isPresent()) {
                ObjectVariableEntity entity = existing.get();
                mapper.copyVariableFields(entity, path, variable);
                variableRepository.save(entity);
                return;
            }
            try {
                self.getObject().insertVariableInNewTx(path, variable);
            } catch (DataIntegrityViolationException duplicate) {
                ObjectVariableEntity raced = variableRepository
                        .findByObjectPathAndName(path, variable.name())
                        .orElseThrow(() -> duplicate);
                mapper.copyVariableFields(raced, path, variable);
                variableRepository.save(raced);
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void insertVariableInNewTx(String path, Variable variable) {
        if (variableRepository.findByObjectPathAndName(path, variable.name()).isPresent()) {
            return;
        }
        ObjectVariableEntity created = new ObjectVariableEntity();
        mapper.copyVariableFields(created, path, variable);
        variableRepository.saveAndFlush(created);
    }

    @Transactional
    public void persistBindingRuleTarget(String path, Variable variable) {
        // TRANSIENT targets stay RAM-only after setComputedValue — skip DB churn on hot ticks.
        if (variable != null && variable.storageMode() == VariableStorageMode.TRANSIENT) {
            return;
        }
        persistVariable(path, variable);
    }

    void publish(ObjectChangeEvent event) {
        switch (event.type()) {
            case VARIABLE_UPDATED -> {
                if (event.revision() != null || event.changedBy() != null) {
                    publicationService.publishConfigVariableChangeAfterCommit(event);
                } else {
                    publicationService.publishVariableChange(
                            event.path(),
                            event.variableName(),
                            event.observedAt(),
                            event.value(),
                            event.previousValue()
                    );
                }
            }
            case EVENT_FIRED -> publicationService.publishEventFired(event.path(), event.variableName());
            case CREATED, UPDATED, DELETED -> publicationService.publishStructureChangeAfterCommit(event);
            case FUNCTION_SUCCEEDED -> {
                // Not a tree change: only ever submitted to the object-change bus.
            }
        }
    }

    /** Publishes an UPDATED event so tree clients refresh lazy children (e.g. visual group members). */
    public void publishStructureChange(String path) {
        PlatformObject node = objectTree.findByPath(path).orElse(null);
        if (node != null) {
            publish(ObjectChangeEvent.of(ObjectChangeType.UPDATED, node.path(), node.revision(), node.lastChangedBy()));
        } else {
            objectTree.resolveVisiblePath(path).ifPresent(canonical ->
                    publish(ObjectChangeEvent.of(ObjectChangeType.UPDATED, canonical)));
        }
    }

    void assertExpectedRevision(String path) {
        ObjectRevisionContext.RevisionExpectation expectation = ObjectRevisionContext.expectation();
        if (expectation == null || expectation.forceOverwrite()) {
            return;
        }
        Long expected = expectation.expectedRevision();
        if (expected == null) {
            return;
        }
        PlatformObject node = objectTree.require(path);
        if (node.revision() != expected) {
            throw new ObjectRevisionConflictException(
                    node.path(),
                    expected,
                    node.revision(),
                    node.lastChangedBy(),
                    node.lastChangedAt()
            );
        }
    }

    void bumpRevision(PlatformObject node) {
        node.setRevision(node.revision() + 1);
        node.setLastChangedBy(ObjectRevisionContext.actor());
        node.setLastChangedAt(Instant.now());
        persistNode(node);
    }

    void persistNodeConfig(PlatformObject node, String changeType, String field, String summaryJson) {
        long revisionBefore = node.revision();
        bumpRevision(node);
        recordAudit(node.path(), changeType, field, revisionBefore, node.revision(), summaryJson);
    }

    void recordAudit(
            String path,
            String changeType,
            String field,
            long revisionBefore,
            long revisionAfter,
            String summaryJson
    ) {
        configAuditService.record(
                path,
                changeType,
                field,
                ObjectRevisionContext.actor(),
                revisionBefore,
                revisionAfter,
                summaryJson
        );
    }

    void publishConfigChange(ObjectChangeType type, String path, long revisionBefore) {
        PlatformObject node = objectTree.require(path);
        publish(ObjectChangeEvent.of(type, node.path(), node.revision(), node.lastChangedBy()));
    }

    void publishConfigChange(ObjectChangeEvent template, PlatformObject node) {
        publish(new ObjectChangeEvent(
                template.type(),
                template.path(),
                template.variableName(),
                Instant.now(),
                node.revision(),
                node.lastChangedBy(),
                template.telemetry(),
                template.automationEligible(),
                template.observedAt(),
                false,
                template.value(),
                template.previousValue()
        ));
    }

    /** Notifies WebSocket clients that driver runtime hints changed (status or live connection). */
    public void publishDriverRuntimeChanged(String path) {
        publish(ObjectChangeEvent.variableUpdated(path, "driverStatus"));
    }

    public List<ObjectConfigAuditService.AuditEntry> configAudit(String path, int limit) {
        String canonical = objectTree.requireVisiblePath(path);
        return configAuditService.list(canonical, limit);
    }
}
