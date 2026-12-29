package com.ispf.server.binding;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldDefinition;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.datasource.DataSourceSqlSession;
import com.ispf.server.application.data.ApplicationSchemaSupport;
import com.ispf.server.bootstrap.SystemObjectCatalogSupport;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.AutomationMetricsRecorder;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class SqlBindingObjectService {

    private static final Logger log = LoggerFactory.getLogger(SqlBindingObjectService.class);

    public static final String BINDINGS_ROOT = "root.platform.bindings";

    /**
     * Exact tokens save accepts, in a stable order. {@code interval} is the legacy alias of
     * {@code on_schedule}. Null and blank are accepted too and are not in this list.
     * {@link #REFRESH_MODES} is copied from this list, so a hint printed from
     * {@link #acceptedRefreshModes()} cannot name a token the check does not accept.
     */
    private static final List<String> ACCEPTED_REFRESH_MODES = List.of(
            "manual", "on_schedule", "on_event", "on_function_success", "interval"
    );

    private static final Set<String> REFRESH_MODES = Set.copyOf(ACCEPTED_REFRESH_MODES);

    /** Binding paths already soft-disabled after a missing target; skip refresh for JVM lifetime. */
    private final Set<String> disabledOrphanBindingPaths = ConcurrentHashMap.newKeySet();

    private static final DataSchema STRING_SCHEMA = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();

    private static final DataSchema INTEGER_SCHEMA = DataSchema.builder("integerValue")
            .field("value", FieldType.INTEGER)
            .build();

    private static final DataSchema BOOLEAN_SCHEMA = DataSchema.builder("booleanValue")
            .field("value", FieldType.BOOLEAN)
            .build();

    private static final DataSchema DOUBLE_SCHEMA = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();

    private final ObjectManager objectManager;
    private final SystemObjectStructureService structureService;
    private final DataSourceSqlSession dataSourceSqlSession;
    private final TenantLocalDataAccessGuard tenantLocalDataAccessGuard;
    private final AutomationMetricsRecorder metricsRecorder;

    /**
     * Binding path and variable name {@link #upsert} is about to store. The target write on this
     * thread validates against that name. Other threads, and writes of a different binding, still
     * read the name already stored on the binding.
     */
    private final ThreadLocal<UpsertVariable> upsertVariableName = new ThreadLocal<>();

    public SqlBindingObjectService(
            ObjectManager objectManager,
            SystemObjectStructureService structureService,
            DataSourceSqlSession dataSourceSqlSession,
            TenantLocalDataAccessGuard tenantLocalDataAccessGuard,
            AutomationMetricsRecorder metricsRecorder
    ) {
        this.objectManager = objectManager;
        this.structureService = structureService;
        this.dataSourceSqlSession = dataSourceSqlSession;
        this.tenantLocalDataAccessGuard = tenantLocalDataAccessGuard;
        this.metricsRecorder = metricsRecorder;
    }

    @Transactional
    public void ensureCatalog() {
        ensureCatalogInternal();
    }

    private void ensureCatalogInternal() {
        SystemObjectCatalogSupport.ensureFolder(objectManager, BINDINGS_ROOT, ObjectType.BINDINGS, null);
    }

    @Transactional
    public void upsert(BindingDefinition definition) {
        requireRefreshMode(definition.refresh());
        requirePositiveRefreshInterval(definition.refreshIntervalMs());
        String dataSourcePath = requireDataSource(definition.dataSourcePath());
        String targetObjectPath = requireExistingTarget(definition.targetObjectPath());
        rejectNonNumericTarget(targetObjectPath, definition.variable());
        String triggerObjectPath = resolveTriggerObjectPath(definition.triggerObjectPath());
        ensureCatalogInternal();
        ApplicationSchemaSupport.validateSelectQuery(definition.query(), "Binding query");
        String nodeName = sanitizeNodeName(definition.bindingId());
        String path = BINDINGS_ROOT + "." + nodeName;
        PlatformObject node = objectManager.tree().findByPath(path).orElse(null);
        if (node == null) {
            node = objectManager.create(
                    BINDINGS_ROOT,
                    nodeName,
                    ObjectType.BINDING,
                    definition.bindingId(),
                    "SQL binding " + definition.bindingId(),
                    null
            );
        }
        String canonicalPath = node != null && node.path() != null ? node.path() : path;
        ensureStructure(canonicalPath);
        PlatformObject stored = objectManager.tree().findByPath(canonicalPath).orElse(node);
        if (stored != null && stored.path() != null) {
            canonicalPath = stored.path();
        }
        // A direct target write reads the variable name already stored on the binding and
        // rejects a missing or non-numeric variable. Create that variable first, and let
        // this thread's target write validate against the name upsert is about to store,
        // so create and update can still introduce it without publishing an uncommitted name.
        ensureVariable(targetObjectPath, definition.variable());
        DataRecord previousTarget = bindingFieldValue(canonicalPath, "targetObjectPath");
        try {
            writeTargetObjectPath(canonicalPath, targetObjectPath, definition.variable());
        } catch (RuntimeException ex) {
            keepVariableNameIfTargetWasApplied(
                    canonicalPath, previousTarget, targetObjectPath, definition.variable());
            throw ex;
        }
        setString(canonicalPath, "variable", definition.variable());
        setString(canonicalPath, "dataSourcePath", dataSourcePath);
        setString(canonicalPath, "query", definition.query());
        setString(canonicalPath, "valueField", storedValueField(definition.valueField()));
        setString(canonicalPath, "refresh", normalizeRefreshMode(definition.refresh()));
        setInteger(canonicalPath, "refreshIntervalMs", definition.refreshIntervalMs());
        setString(canonicalPath, "triggerObjectPath", triggerObjectPath);
        setString(canonicalPath, "triggerFunctionName", definition.triggerFunctionName());
        setBoolean(canonicalPath, "enabled", definition.enabled());
    }

    /**
     * Direct write of one binding variable. The stored value and the error text match create and update.
     * A missing target variable is not created here. {@link #upsert} creates it, and validates the
     * target against that name, before the target path is saved. {@code triggerObjectPath} uses the same lookup as upsert.
     */
    public DataRecord validateExternalBindingField(PlatformObject node, String name, DataRecord value) {
        if (node == null || node.type() != ObjectType.BINDING || !isExternalBindingField(name)
                || value == null || value.rowCount() == 0) {
            return value;
        }
        Object raw = value.firstRow().get("value");
        return switch (name) {
            case "query" -> {
                ApplicationSchemaSupport.validateSelectQuery(textOrNull(raw), "Binding query");
                yield value;
            }
            case "refreshIntervalMs" -> {
                requirePositiveRefreshInterval(readExternalInterval(raw));
                yield value;
            }
            case "dataSourcePath" -> withText(value, requireDataSource(textOrNull(raw)));
            case "targetObjectPath" -> {
                String canonical = requireTargetForWrite(textOrNull(raw));
                requireCurrentVariableOnTarget(node, canonical);
                yield withText(value, canonical);
            }
            case "triggerObjectPath" -> withText(value, resolveTriggerObjectPath(textOrNull(raw)));
            case "refresh" -> {
                String token = textOrNull(raw);
                requireRefreshMode(token);
                yield withText(value, normalizeRefreshMode(token));
            }
            case "variable" -> {
                requireExistingTargetVariable(node, textOrNull(raw));
                yield value;
            }
            case "valueField" -> {
                String field = textOrNull(raw);
                if (field == null || field.isBlank()) {
                    throw new IllegalArgumentException("valueField must not be blank");
                }
                yield value;
            }
            default -> value;
        };
    }

    public static boolean isExternalBindingField(String name) {
        return name != null && EXTERNAL_BINDING_FIELDS.contains(name);
    }

    private static final Set<String> EXTERNAL_BINDING_FIELDS = Set.of(
            "query",
            "refreshIntervalMs",
            "dataSourcePath",
            "targetObjectPath",
            "triggerObjectPath",
            "refresh",
            "variable",
            "valueField"
    );

    private static String storedValueField(String valueField) {
        return valueField == null || valueField.isBlank() ? "value" : valueField;
    }

    private static String textOrNull(Object raw) {
        return raw == null ? null : String.valueOf(raw);
    }

    private static long readExternalInterval(Object raw) {
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw instanceof String text) {
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("refreshIntervalMs must be a number", ex);
            }
        }
        throw new IllegalArgumentException("refreshIntervalMs must be a number");
    }

    private String requireTargetForWrite(String objectPath) {
        if (objectPath == null || objectPath.isBlank()) {
            return "";
        }
        try {
            return requireExistingTarget(objectPath);
        } catch (ObjectNotFoundException ex) {
            throw new IllegalArgumentException("Unknown object: " + objectPath.trim(), ex);
        }
    }

    private void requireExistingTargetVariable(PlatformObject binding, String variableName) {
        if (variableName == null || variableName.isBlank()) {
            throw new IllegalArgumentException("variable is required");
        }
        String targetPath = readString(binding, "targetObjectPath").orElse("");
        if (targetPath.isBlank()) {
            throw new IllegalArgumentException("Unknown object: " + targetPath);
        }
        requireNumericVariable(targetPath, variableName);
    }

    /**
     * A direct target change keeps the binding's current variable. That variable must already
     * exist on the new target and be numeric, because this write does not create it.
     * A blank name has nothing to check. {@link #upsert} validates the name it is about to
     * store, and leaves the live name unchanged until that name is written.
     */
    private void requireCurrentVariableOnTarget(PlatformObject binding, String targetPath) {
        if (targetPath == null || targetPath.isBlank()) {
            return;
        }
        String variableName = candidateVariableName(binding);
        if (variableName == null) {
            variableName = readString(binding, "variable").orElse("");
        }
        if (variableName.isBlank()) {
            return;
        }
        requireNumericVariable(targetPath, variableName);
    }

    private String candidateVariableName(PlatformObject binding) {
        UpsertVariable candidate = upsertVariableName.get();
        if (candidate == null || binding == null || binding.path() == null) {
            return null;
        }
        // Tenant callers pass the virtual root.platform.* alias; the live node stores the
        // canonical root.tenant.<id>.platform.* path. Compare the canonical forms.
        return sameBindingPath(candidate.bindingPath(), binding.path()) ? candidate.variableName() : null;
    }

    private static boolean sameBindingPath(String left, String right) {
        if (left == null || right == null) {
            return false;
        }
        return ObjectTreeTenantContext.canonicalizeInputPath(left)
                .equals(ObjectTreeTenantContext.canonicalizeInputPath(right));
    }

    private void writeTargetObjectPath(String bindingPath, String targetObjectPath, String variableName) {
        UpsertVariable previous = upsertVariableName.get();
        if (variableName != null) {
            upsertVariableName.set(new UpsertVariable(bindingPath, variableName));
        }
        try {
            setString(bindingPath, "targetObjectPath", targetObjectPath);
        } finally {
            if (previous != null) {
                upsertVariableName.set(previous);
            } else {
                upsertVariableName.remove();
            }
        }
    }

    /**
     * {@code setVariableValue} stores the new target in memory before persist, audit, and
     * event publishing. If one of those later steps fails, keep the variable name that
     * belongs with the target already applied. A failure before that apply leaves both
     * fields as they were.
     */
    private void keepVariableNameIfTargetWasApplied(
            String bindingPath,
            DataRecord previousTarget,
            String targetObjectPath,
            String variableName
    ) {
        if (variableName == null || !targetPathWasApplied(bindingPath, previousTarget, targetObjectPath)) {
            return;
        }
        try {
            setString(bindingPath, "variable", variableName);
        } catch (RuntimeException keepFailed) {
            log.warn(
                    "SQL binding {} kept target {} after a failed target write, but could not store variable {}",
                    bindingPath,
                    targetObjectPath,
                    variableName,
                    keepFailed
            );
        }
    }

    private boolean targetPathWasApplied(String bindingPath, DataRecord previousTarget, String targetObjectPath) {
        DataRecord current = bindingFieldValue(bindingPath, "targetObjectPath");
        // setVariableValue replaces the stored record only after validation succeeds. The same
        // path written again keeps the same text, so identity is what shows the apply happened.
        if (current == previousTarget) {
            return false;
        }
        String stored = current == null || current.rowCount() == 0
                ? ""
                : String.valueOf(current.firstRow().get("value"));
        return targetObjectPath.equals(stored);
    }

    private void requireNumericVariable(String targetPath, String variableName) {
        PlatformObject target;
        try {
            target = objectManager.require(targetPath);
        } catch (ObjectNotFoundException ex) {
            throw new IllegalArgumentException("Unknown object: " + targetPath, ex);
        }
        if (target.getVariable(variableName).isEmpty()) {
            throw new IllegalArgumentException("Unknown variable: " + variableName);
        }
        rejectNonNumericTarget(targetPath, variableName);
    }

    private DataRecord bindingFieldValue(String bindingPath, String fieldName) {
        PlatformObject binding = objectManager.tree().findByPath(bindingPath).orElse(null);
        if (binding == null) {
            return null;
        }
        return binding.getVariable(fieldName).flatMap(Variable::value).orElse(null);
    }

    private static DataRecord withText(DataRecord value, String text) {
        Object raw = value.firstRow().get("value");
        if (text.equals(raw)) {
            return value;
        }
        DataSchema schema = value.schema();
        if (schema == null) {
            schema = STRING_SCHEMA;
        }
        return DataRecord.single(schema, Map.of("value", text));
    }

    @Transactional(readOnly = true)
    public List<BindingDefinition> listEnabledForSchedule() {
        return listAll().stream()
                .filter(BindingDefinition::enabled)
                .filter(b -> "on_schedule".equals(normalizeRefreshMode(b.refresh())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<BindingDefinition> listForFunctionSuccess(String objectPath, String functionName) {
        String canonicalObjectPath = ObjectTreeTenantContext.canonicalizeInputPath(objectPath);
        return listAll().stream()
                .filter(BindingDefinition::enabled)
                .filter(b -> "on_function_success".equals(b.refresh()))
                .filter(b -> canonicalObjectPath.equals(b.triggerObjectPath())
                        || objectPath.equals(b.triggerObjectPath()))
                .filter(b -> matchesTriggerFunction(b.triggerFunctionName(), functionName))
                .toList();
    }

    private static boolean matchesTriggerFunction(String configured, String functionName) {
        if (configured == null || configured.isBlank() || functionName == null || functionName.isBlank()) {
            return false;
        }
        for (String part : configured.split(",")) {
            if (functionName.equals(part.trim())) {
                return true;
            }
        }
        return false;
    }

    @Transactional(readOnly = true)
    public BindingDefinition getByPath(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.BINDING) {
            throw new IllegalArgumentException("Not a SQL binding object: " + path);
        }
        String canonicalPath = node.path() != null ? node.path() : path;
        return toDefinition(canonicalPath, node)
                .orElseThrow(() -> new IllegalArgumentException("Invalid binding: " + path));
    }

    @Transactional
    public BindingDefinition create(BindingDefinition definition) {
        if (definition.bindingId() == null || definition.bindingId().isBlank()) {
            throw new IllegalArgumentException("bindingId is required");
        }
        upsert(definition);
        return getByPath(pathForBindingId(definition.bindingId()));
    }

    @Transactional
    public BindingDefinition update(String path, BindingDefinition definition) {
        requirePositiveRefreshInterval(definition.refreshIntervalMs());
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.BINDING) {
            throw new IllegalArgumentException("Not a SQL binding object: " + path);
        }
        String canonicalPath = node.path() != null ? node.path() : path;
        String bindingId = canonicalPath.substring(canonicalPath.lastIndexOf('.') + 1);
        upsert(new BindingDefinition(
                canonicalPath,
                bindingId,
                definition.targetObjectPath(),
                definition.variable(),
                definition.dataSourcePath(),
                definition.query(),
                definition.valueField(),
                definition.refresh(),
                definition.refreshIntervalMs(),
                definition.triggerObjectPath(),
                definition.triggerFunctionName(),
                definition.enabled(),
                definition.lastRefreshedAt()
        ));
        return getByPath(canonicalPath);
    }

    @Transactional
    public void refresh(String path) {
        BindingDefinition binding = getByPath(path);
        executeRefresh(binding);
    }

    private static void requirePositiveRefreshInterval(long refreshIntervalMs) {
        if (refreshIntervalMs <= 0) {
            throw new IllegalArgumentException("refreshIntervalMs must be positive");
        }
        if (refreshIntervalMs > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("refreshIntervalMs must not exceed " + Integer.MAX_VALUE);
        }
    }

    /**
     * Blank check, then the tenant allow check, then the object lookup.
     * Returns the trimmed client path to store.
     */
    String requireDataSource(String dataSourcePath) {
        if (dataSourcePath == null || dataSourcePath.isBlank()) {
            throw new IllegalArgumentException(
                    "dataSourcePath is required — set root.platform.data-sources.* on the object"
            );
        }
        String trimmed = dataSourcePath.trim();
        tenantLocalDataAccessGuard.requireAllowedDataSourcePath(trimmed);
        PlatformObject source = objectManager.tree().findByPath(trimmed)
                .orElseThrow(() -> new IllegalArgumentException("Unknown data source: " + trimmed));
        if (source.type() != ObjectType.DATA_SOURCE) {
            throw new IllegalArgumentException("Not a data source object: " + trimmed);
        }
        return source.path() != null ? source.path() : trimmed;
    }

    /**
     * A binding always writes a DOUBLE {@code value}. An existing non-numeric variable is rejected
     * before any binding node is created. A missing variable is still created as DOUBLE.
     */
    private void rejectNonNumericTarget(String objectPath, String variableName) {
        if (objectPath == null || objectPath.isBlank() || variableName == null || variableName.isBlank()) {
            return;
        }
        PlatformObject target = objectManager.require(objectPath);
        Optional<Variable> existing = target.getVariable(variableName);
        if (existing.isEmpty()) {
            return;
        }
        FieldType type = valueFieldType(existing.get());
        if (type == FieldType.DOUBLE || type == FieldType.INTEGER || type == FieldType.LONG) {
            return;
        }
        throw new IllegalArgumentException(
                "SQL binding writes numbers only; variable " + objectPath + "." + variableName
                        + " has type " + (type == null ? "UNKNOWN" : type.name())
                        + ". Use a numeric status code, or write it from a function."
        );
    }

    private static FieldType valueFieldType(Variable variable) {
        DataSchema schema = variable.schema();
        if (schema == null) {
            return null;
        }
        return schema.field("value").map(FieldDefinition::type).orElse(null);
    }

    private String requireExistingTarget(String objectPath) {
        if (objectPath == null || objectPath.isBlank()) {
            return "";
        }
        PlatformObject target = objectManager.require(objectPath);
        return target != null && target.path() != null ? target.path() : objectPath;
    }

    private String resolveTriggerObjectPath(String triggerObjectPath) {
        if (triggerObjectPath == null || triggerObjectPath.isBlank()) {
            return "";
        }
        PlatformObject trigger = objectManager.require(triggerObjectPath);
        return trigger != null && trigger.path() != null ? trigger.path() : triggerObjectPath;
    }

    public String pathForBindingId(String bindingId) {
        return BINDINGS_ROOT + "." + sanitizeNodeName(bindingId);
    }

    /**
     * Joins the caller's transaction (a workflow step), so the queries see the function's uncommitted writes; a
     * failing query fails the caller.
     */
    @Transactional
    public void refreshAfterFunction(String objectPath, String functionName) {
        for (BindingDefinition binding : listForFunctionSuccess(objectPath, functionName)) {
            executeRefresh(binding);
        }
    }

    /**
     * The bindings of {@link #refreshAfterFunction} once the function's transaction has committed. On a bus worker
     * there is no transaction, so each binding's writes commit on their own. Not a new transaction: when the bus runs
     * this on the caller's thread, the function may have run in {@code REQUIRES_NEW} inside a caller's transaction
     * that is suspended there, and a new transaction would wait for that caller's locks.
     */
    @Transactional(propagation = Propagation.SUPPORTS)
    public void refreshAfterFunctionCommit(String objectPath, String functionName) {
        for (BindingDefinition binding : listForFunctionSuccess(objectPath, functionName)) {
            refreshIsolated(binding);
        }
    }

    /**
     * Outside a transaction, so each binding's query and writes commit on their own: a failed statement, which aborts
     * the whole transaction on PostgreSQL, cannot undo or block another binding.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void refreshScheduledBindings() {
        Instant now = Instant.now();
        for (BindingDefinition binding : listEnabledForSchedule()) {
            long intervalMs = binding.refreshIntervalMs() > 0 ? binding.refreshIntervalMs() : 30_000L;
            if (binding.lastRefreshedAt() != null
                    && binding.lastRefreshedAt().plusMillis(intervalMs).isAfter(now)) {
                continue;
            }
            refreshIsolated(binding);
        }
    }

    /**
     * Disable tree SQL bindings whose target object path is {@code path} or under it.
     */
    @Transactional
    public int disableForTargetSubtree(String path) {
        if (path == null || path.isBlank()) {
            return 0;
        }
        String canonicalPath = ObjectTreeTenantContext.canonicalizeInputPath(path);
        int disabled = 0;
        for (PlatformObject child : collectBindingNodes()) {
            Optional<BindingDefinition> definition = toDefinition(child.path(), child);
            if (definition.isEmpty() || !definition.get().enabled()) {
                continue;
            }
            String target = definition.get().targetObjectPath();
            if (target == null || target.isBlank()) {
                continue;
            }
            String canonicalTarget = ObjectTreeTenantContext.extractTenantId(child.path())
                    .map(tid -> ObjectTreeTenantContext.canonicalizeInputPath(
                            target, ObjectTreeTenantContext.Scope.tenant(tid)))
                    .orElse(target);
            if (canonicalTarget.equals(canonicalPath) || canonicalTarget.startsWith(canonicalPath + ".")) {
                setBoolean(child.path(), "enabled", false);
                disabled++;
            }
        }
        return disabled;
    }

    private List<PlatformObject> collectBindingNodes() {
        List<PlatformObject> nodes = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (objectManager.tree().findByPath(BINDINGS_ROOT).isPresent()) {
            for (PlatformObject child : objectManager.tree().childrenOf(BINDINGS_ROOT)) {
                if (child.type() == ObjectType.BINDING && seen.add(child.path())) {
                    nodes.add(child);
                }
            }
        }
        List<PlatformObject> typed = new ArrayList<>(
                objectManager.tree().findByTypes(Set.of(ObjectType.BINDING)));
        typed.sort(Comparator.comparing(PlatformObject::path));
        for (PlatformObject node : typed) {
            if (seen.add(node.path())) {
                nodes.add(node);
            }
        }
        return nodes;
    }

    /**
     * Hot path (every scheduler tick and function call) — read-only; the catalog is ensured by {@link #ensureCatalog()}
     * at bootstrap and by {@link #upsert}.
     */
    private List<BindingDefinition> listAll() {
        List<BindingDefinition> bindings = new ArrayList<>();
        for (PlatformObject node : collectBindingNodes()) {
            toDefinition(node.path(), node).ifPresent(bindings::add);
        }
        return bindings;
    }

    /** One binding of a fan-out: the bindings are independent, so no failure reaches the caller. */
    private void refreshIsolated(BindingDefinition binding) {
        try {
            executeRefresh(binding, SqlBindingValues.OnQueryFailure.MARK_BAD);
        } catch (RuntimeException ex) {
            log.error("SQL binding {} refresh failed", binding.path(), ex);
        }
    }

    /** Package-visible for unit tests (missing-target soft-fail). */
    void executeRefresh(BindingDefinition binding) {
        executeRefresh(binding, SqlBindingValues.OnQueryFailure.PROPAGATE);
    }

    private void executeRefresh(BindingDefinition binding, SqlBindingValues.OnQueryFailure onQueryFailure) {
        ObjectTreeTenantContext.runForOwnerPath(binding.path(), () -> {
            if (disabledOrphanBindingPaths.contains(binding.path())) {
                return;
            }
            try {
                tenantLocalDataAccessGuard.requireAllowedDataSourcePath(binding.dataSourcePath());
                SqlBindingValues.Extracted extracted = queryValue(binding, onQueryFailure);
                if (extracted.ok()) {
                    objectManager.setSystemVariableValue(
                            binding.targetObjectPath(),
                            binding.variable(),
                            DataRecord.single(DOUBLE_SCHEMA, Map.of("value", extracted.value()))
                    );
                } else {
                    markBadQuality(binding, extracted);
                }
                setString(binding.path(), "lastRefreshedAt", Instant.now().toString());
            } catch (ObjectNotFoundException ex) {
                // Orphan target must not abort the refresh fan-out for remaining bindings (H4 parity).
                if (disabledOrphanBindingPaths.add(binding.path())) {
                    log.warn(
                            "Disabling SQL binding {} (missing target {} / {}): {}",
                            binding.path(),
                            binding.targetObjectPath(),
                            binding.variable(),
                            ex.getMessage()
                    );
                    try {
                        setBoolean(binding.path(), "enabled", false);
                    } catch (RuntimeException disableEx) {
                        log.warn("Could not disable SQL binding {}: {}", binding.path(), disableEx.getMessage());
                    }
                }
            } catch (IllegalArgumentException ex) {
                if (isMissingVariable(ex)) {
                    log.warn(
                            "Skipping SQL binding {}: target variable missing ({} / {}): {}",
                            binding.path(),
                            binding.targetObjectPath(),
                            binding.variable(),
                            ex.getMessage()
                    );
                    return;
                }
                throw ex;
            }
        });
    }

    private SqlBindingValues.Extracted queryValue(
            BindingDefinition binding,
            SqlBindingValues.OnQueryFailure onQueryFailure
    ) {
        String field = binding.valueField() != null && !binding.valueField().isBlank()
                ? binding.valueField()
                : "value";
        SqlBindingValues.Extracted[] extracted = new SqlBindingValues.Extracted[1];
        try {
            dataSourceSqlSession.runWithDataSource(binding.dataSourcePath(), jdbc -> {
                ApplicationSchemaSupport.validateSelectQuery(binding.query(), "Binding query");
                List<Map<String, Object>> rows = jdbc.queryForList(binding.query());
                if (rows.isEmpty()) {
                    extracted[0] = SqlBindingValues.Extracted.noData("query returned no rows");
                    return;
                }
                Map<String, Object> row = rows.get(0);
                String column = findColumn(row, field);
                extracted[0] = column != null
                        ? SqlBindingValues.toDouble(field, row.get(column))
                        : SqlBindingValues.Extracted.noData("column '" + field + "' not in result");
            });
        } catch (RuntimeException ex) {
            if (onQueryFailure == SqlBindingValues.OnQueryFailure.MARK_BAD) {
                return SqlBindingValues.Extracted.queryFailed(ex);
            }
            metricsRecorder.recordSqlBindingFailure(SqlBindingValues.Failure.QUERY_FAILED);
            throw ex;
        }
        return extracted[0];
    }

    private static String findColumn(Map<String, Object> row, String field) {
        if (row.containsKey(field)) {
            return field;
        }
        for (String column : row.keySet()) {
            if (column.equalsIgnoreCase(field)) {
                return column;
            }
        }
        return null;
    }

    private void markBadQuality(BindingDefinition binding, SqlBindingValues.Extracted extracted) {
        metricsRecorder.recordSqlBindingFailure(extracted.failure());
        DataRecord previous = objectManager.require(binding.targetObjectPath())
                .getVariable(binding.variable())
                .flatMap(Variable::value)
                .orElse(null);
        if (SqlBindingValues.isBadQuality(previous)) {
            return;
        }
        log.warn(
                "SQL binding {} returned no usable value ({}); {} / {} keeps its last value with quality=BAD",
                binding.path(),
                extracted.detail(),
                binding.targetObjectPath(),
                binding.variable()
        );
        objectManager.setSystemVariableValue(
                binding.targetObjectPath(),
                binding.variable(),
                SqlBindingValues.badQuality(previous, FieldType.DOUBLE)
        );
    }

    static boolean isMissingVariable(IllegalArgumentException ex) {
        String message = ex.getMessage();
        return message != null && message.startsWith("Unknown variable:");
    }

    private void ensureStructure(String path) {
        structureService.ensureBindingStructure(path);
    }

    private void ensureVariable(String objectPath, String variableName) {
        PlatformObject target = objectManager.require(objectPath);
        if (target.getVariable(variableName).isPresent()) {
            return;
        }
        objectManager.createVariable(
                objectPath,
                variableName,
                DOUBLE_SCHEMA,
                true,
                false,
                DataRecord.single(DOUBLE_SCHEMA, Map.of("value", 0.0)),
                false,
                null
        );
    }

    private Optional<BindingDefinition> toDefinition(String path, PlatformObject node) {
        String bindingId = path.substring(path.lastIndexOf('.') + 1);
        return Optional.of(new BindingDefinition(
                path,
                bindingId,
                readString(node, "targetObjectPath").orElse(""),
                readString(node, "variable").orElse("value"),
                readString(node, "dataSourcePath").orElse(""),
                readString(node, "query").orElse(""),
                readString(node, "valueField").orElse("value"),
                normalizeRefreshMode(readString(node, "refresh").orElse("manual")),
                readLong(node, "refreshIntervalMs").orElse(30_000L),
                readString(node, "triggerObjectPath").orElse(""),
                readString(node, "triggerFunctionName").orElse(""),
                readBoolean(node, "enabled").orElse(true),
                readInstant(node, "lastRefreshedAt")
        ));
    }

    /**
     * Sentence {@link #requireRefreshMode} throws. One copy, shared with bundle validation.
     */
    static final String REFRESH_MODE_REJECTION =
            "SQL binding refresh must be manual, on_schedule, on_event, or on_function_success";

    /**
     * Exact tokens {@link #refreshModeRejection} accepts, besides null and blank.
     * Same list as the save check, stable order, for a validation hint.
     */
    public static List<String> acceptedRefreshModes() {
        return ACCEPTED_REFRESH_MODES;
    }

    /**
     * Reason {@link #requireRefreshMode} rejects {@code refresh}, or {@code null} when save accepts it.
     * Null and blank (including whitespace) are accepted and stored as {@code on_schedule}.
     * Any other token must be an exact member of {@link #acceptedRefreshModes()}.
     * The check does not trim and is case-sensitive.
     * {@link #normalizeRefreshMode} is a different step: it maps an accepted token (and a value
     * already stored) onto a mode, and it does not decide whether save accepts the token.
     * The rejection sentence does not name {@code interval}; the hint from {@link #acceptedRefreshModes()} does.
     */
    public static String refreshModeRejection(String refresh) {
        if (refresh == null || refresh.isBlank() || REFRESH_MODES.contains(refresh)) {
            return null;
        }
        return REFRESH_MODE_REJECTION;
    }

    /** Rejects a refresh token that save cannot store. Blank stays allowed and means on_schedule. */
    static void requireRefreshMode(String refresh) {
        String rejection = refreshModeRejection(refresh);
        if (rejection != null) {
            throw new IllegalArgumentException(rejection);
        }
    }

    /**
     * Token passed to {@link #upsert} for a bundle {@code bindings[].refresh}.
     * An omitted field is {@code manual}. A present token is unchanged, including blank.
     */
    public static String bundleRefreshArgument(String refresh) {
        return refresh != null ? refresh : "manual";
    }

    /**
     * Mode {@link #upsert} stores for a bundle {@code bindings[]} entry when save accepts the token.
     * {@link #bundleRefreshArgument} supplies the omitted-field default, then {@link #normalizeRefreshMode}
     * maps the token: blank and whitespace are {@code on_schedule}, and only the exact token
     * {@code manual} is manual. An unknown token is {@code on_schedule} here; {@link #requireRefreshMode}
     * still rejects it on save and nothing is stored.
     */
    public static String bundleBindingRefreshMode(String refresh) {
        return normalizeRefreshMode(bundleRefreshArgument(refresh));
    }

    /**
     * Tree deploy historically accepted refresh=interval; scheduler only polls on_schedule.
     * The {@code interval} alias, {@code on_schedule}, and an unknown token already stored all
     * read as on_schedule (the default branch) so KPI SQL bindings actually refresh; save
     * rejects an unknown token in {@link #requireRefreshMode}.
     * Null and blank (including whitespace) are {@code on_schedule}. Only the exact token
     * {@code manual} is manual. A bundle field that was omitted is not passed as null:
     * {@link #bundleRefreshArgument} substitutes {@code manual} first.
     */
    static String normalizeRefreshMode(String refresh) {
        if (refresh == null || refresh.isBlank()) {
            return "on_schedule";
        }
        return switch (refresh) {
            case "on_function_success" -> "on_function_success";
            case "on_event" -> "on_event";
            case "manual" -> "manual";
            default -> "on_schedule";
        };
    }

    public static String sanitizeNodeName(String name) {
        if (name == null || name.isBlank()) {
            return "binding";
        }
        String sanitized = name.replaceAll("[^a-zA-Z0-9_-]", "_");
        return sanitized.isEmpty() ? "binding" : sanitized;
    }

    private void setString(String path, String variable, String value) {
        objectManager.setVariableValue(path, variable, DataRecord.single(STRING_SCHEMA, Map.of("value", value != null ? value : "")));
    }

    private void setInteger(String path, String variable, long value) {
        if (value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(variable + " must not exceed " + Integer.MAX_VALUE);
        }
        objectManager.setVariableValue(path, variable, DataRecord.single(INTEGER_SCHEMA, Map.of("value", (int) value)));
    }

    private void setBoolean(String path, String variable, boolean value) {
        objectManager.setVariableValue(path, variable, DataRecord.single(BOOLEAN_SCHEMA, Map.of("value", value)));
    }

    private static Optional<String> readString(PlatformObject node, String name) {
        return node.getVariable(name).flatMap(Variable::value).map(r -> String.valueOf(r.firstRow().get("value")));
    }

    private static Optional<Boolean> readBoolean(PlatformObject node, String name) {
        return node.getVariable(name).flatMap(Variable::value).map(r -> {
            Object v = r.firstRow().get("value");
            return v instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(v));
        });
    }

    private static Optional<Long> readLong(PlatformObject node, String name) {
        return node.getVariable(name).flatMap(Variable::value).map(r -> {
            Object v = r.firstRow().get("value");
            if (v instanceof Number n) {
                return n.longValue();
            }
            return Long.parseLong(String.valueOf(v));
        });
    }

    private static Instant readInstant(PlatformObject node, String name) {
        return readString(node, name).filter(s -> !s.isBlank()).map(Instant::parse).orElse(null);
    }

    private record UpsertVariable(String bindingPath, String variableName) {
    }

    public record BindingDefinition(
            String path,
            String bindingId,
            String targetObjectPath,
            String variable,
            String dataSourcePath,
            String query,
            String valueField,
            String refresh,
            long refreshIntervalMs,
            String triggerObjectPath,
            String triggerFunctionName,
            boolean enabled,
            Instant lastRefreshedAt
    ) {
    }
}
