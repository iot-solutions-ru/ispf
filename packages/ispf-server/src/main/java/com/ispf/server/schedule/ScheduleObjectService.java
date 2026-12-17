package com.ispf.server.schedule;

import com.ispf.server.report.ScheduledReportAction;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.application.function.ApplicationFunctionStore;
import com.ispf.server.bootstrap.SystemObjectCatalogSupport;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.security.AuthorPrincipalResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class ScheduleObjectService {

    public static final String SCHEDULES_ROOT = "root.platform.schedules";

    /** Scheduler action that calls a function. Shared with {@code PlatformSchedulerService}. */
    public static final String ACTION_INVOKE_FUNCTION = "invoke_function";

    /** Scheduler action that writes a driver point. */
    public static final String ACTION_REPORT = "archive_report";
    public static final String ACTION_WRITE_POINT = "write_point";

    private static final TypeReference<LinkedHashMap<String, Object>> ACTION_MAP =
            new TypeReference<>() {
            };

    private static final DataSchema STRING_SCHEMA = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();

    private static final DataSchema INTEGER_SCHEMA = DataSchema.builder("integerValue")
            .field("value", FieldType.INTEGER)
            .build();

    private static final DataSchema BOOLEAN_SCHEMA = DataSchema.builder("booleanValue")
            .field("value", FieldType.BOOLEAN)
            .build();

    private final ObjectManager objectManager;
    private final SystemObjectStructureService structureService;
    private final ObjectMapper objectMapper;
    private ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver;
    private ObjectProvider<ApplicationFunctionStore> applicationFunctionStore;
    /** Set while create/update writes fields it has already normalized, so the registry does not check them again. */
    private final ThreadLocal<Boolean> normalizedWrite = ThreadLocal.withInitial(() -> Boolean.FALSE);

    public ScheduleObjectService(
            ObjectManager objectManager,
            SystemObjectStructureService structureService,
            ObjectMapper objectMapper
    ) {
        this.objectManager = objectManager;
        this.structureService = structureService;
        this.objectMapper = objectMapper;
    }

    @Autowired(required = false)
    void setAuthorPrincipalResolver(ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver) {
        this.authorPrincipalResolver = authorPrincipalResolver;
    }

    /**
     * Deployed application functions are known targets even before the tree descriptor is written.
     * Optional so a context without the function store keeps the tree-only check.
     */
    @Autowired(required = false)
    void setApplicationFunctionStore(ObjectProvider<ApplicationFunctionStore> applicationFunctionStore) {
        this.applicationFunctionStore = applicationFunctionStore;
    }

    public static boolean isExternalScheduleField(String name) {
        return "intervalMs".equals(name)
                || "cronExpression".equals(name)
                || "timeZone".equals(name)
                || "actionType".equals(name)
                || "actionJson".equals(name);
    }

    @Transactional
    public void ensureCatalog() {
        ensureCatalogInternal();
    }

    private void ensureCatalogInternal() {
        SystemObjectCatalogSupport.ensureFolder(objectManager, SCHEDULES_ROOT, ObjectType.SCHEDULES, null);
    }

    /** Template of the catalog mirror created by {@code ApplicationObjectTreeService.syncSchedules}. */
    static final String APPLICATION_SCHEDULE_TEMPLATE = "application-schedule-v1";

    /** Hot path from platform scheduler tick — read-only; catalog ensured by {@link #ensureCatalog()} at bootstrap. */
    @Transactional(readOnly = true)
    public List<ScheduleDefinition> listEnabled() {
        List<ScheduleDefinition> schedules = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (objectManager.tree().findByPath(SCHEDULES_ROOT).isPresent()) {
            for (PlatformObject child : objectManager.tree().childrenOf(SCHEDULES_ROOT)) {
                if (isExecutableSchedule(child) && seen.add(child.path())) {
                    toDefinition(child.path(), child).filter(ScheduleDefinition::enabled).ifPresent(schedules::add);
                }
            }
        }
        List<PlatformObject> typed = new ArrayList<>(
                objectManager.tree().findByTypes(Set.of(ObjectType.SCHEDULE)));
        typed.sort(Comparator.comparing(PlatformObject::path));
        for (PlatformObject node : typed) {
            if (isExecutableSchedule(node) && seen.add(node.path())) {
                toDefinition(node.path(), node).filter(ScheduleDefinition::enabled).ifPresent(schedules::add);
            }
        }
        return schedules;
    }

    /**
     * True for a schedule-v1 node the scheduler can tick.
     * <p>
     * {@code ApplicationObjectTreeService} mirrors each legacy {@code platform_schedules} row as a
     * {@code SCHEDULE} under {@code root.platform.applications.<app>.schedules} (template
     * {@code application-schedule-v1}) so the object browser can show it. Those copies have no
     * schedule variables. Ticking them writes {@code lastTickAt} / {@code lastError}, which are
     * missing, and that exception used to abort the pass before legacy rows ran. The legacy table
     * remains the source of truth for those copies. A node that actually has schedule variables
     * still ticks, including a tenant partition schedule and a real schedule stored under an
     * application path.
     */
    static boolean isExecutableSchedule(PlatformObject node) {
        if (node == null || node.type() != ObjectType.SCHEDULE) {
            return false;
        }
        // Catalog copies are SCHEDULE nodes for the object browser. A stray variable must not
        // make the scheduler tick them: they are not schedule-v1 and have no lastTickAt.
        if (node.templateId().filter(APPLICATION_SCHEDULE_TEMPLATE::equals).isPresent()) {
            return false;
        }
        // schedule-v1 adds scheduleId and lastTickAt together. One field such as enabled is not
        // enough: recordTick would fail on every poll.
        return node.getVariable("scheduleId").isPresent() && node.getVariable("lastTickAt").isPresent();
    }

    @Transactional
    public void upsert(ScheduleDefinition definition) {
        upsert(definition, true);
    }

    /**
     * Bundle apply. The action format is checked in one call, and the invoke names are stored
     * trimmed. When the object is already in the tree its canonical path is stored. Existence of
     * the target is checked by {@link #requireStoredActionTarget(String)} after the bundle tree
     * is installed.
     */
    @Transactional
    public void upsertFromBundle(ScheduleDefinition definition) {
        upsert(definition, false);
    }

    private void upsert(ScheduleDefinition definition, boolean requireInvokeTarget) {
        ensureCatalogInternal();
        String nodeName = sanitizeNodeName(definition.scheduleId());
        String path = SCHEDULES_ROOT + "." + nodeName;
        PlatformObject node = objectManager.tree().findByPath(path).orElse(null);
        if (node == null) {
            node = objectManager.create(
                    SCHEDULES_ROOT,
                    nodeName,
                    ObjectType.SCHEDULE,
                    definition.scheduleId(),
                    "Schedule " + definition.scheduleId(),
                    null
            );
        } else {
            objectManager.reconcileType(node.path() != null ? node.path() : path, ObjectType.SCHEDULE);
        }
        String canonicalPath = node != null && node.path() != null ? node.path() : path;
        ensureStructure(canonicalPath);
        PlatformObject ensured = objectManager.require(canonicalPath);
        String existingOwner = readString(ensured, "owner").filter(s -> !s.isBlank()).orElse(null);
        AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                ? authorPrincipalResolver.getIfAvailable()
                : null;
        if (resolver != null && existingOwner != null) {
            resolver.requireCanModifyOwned(existingOwner, "schedule", canonicalPath);
        }
        String effectiveOwner = resolver != null ? resolver.ownerForWrite(existingOwner) : existingOwner;
        setString(canonicalPath, "scheduleId", definition.scheduleId());
        setBoolean(canonicalPath, "enabled", definition.enabled());
        setInteger(canonicalPath, "intervalMs", definition.intervalMs());
        setString(canonicalPath, "cronExpression",
                definition.cronExpression() != null ? definition.cronExpression() : "");
        setString(canonicalPath, "timeZone", definition.timeZone() != null && !definition.timeZone().isBlank()
                ? definition.timeZone() : "UTC");
        if (requireInvokeTarget) {
            storeActionPair(canonicalPath, definition.actionType(), definition.actionJson());
        } else {
            objectManager.runWithScheduleActionLocks(canonicalPath, () ->
                    storePreparedAction(
                            canonicalPath,
                            normalizeIncomingActionPair(definition.actionType(), definition.actionJson(), false),
                            false));
        }
        if (effectiveOwner != null) {
            setSystemString(canonicalPath, "owner", effectiveOwner);
        }
    }

    /** The action pair and schedule fields stored on the node, after normalization. */
    @Transactional(readOnly = true)
    public ScheduleDefinition storedSchedule(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.SCHEDULE) {
            throw new IllegalArgumentException("Not a schedule object: " + path);
        }
        String canonicalPath = node.path() != null ? node.path() : path;
        return toDefinition(canonicalPath, node).orElseThrow();
    }

    @Transactional(readOnly = true)
    public ScheduleView getByPath(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.SCHEDULE) {
            throw new IllegalArgumentException("Not a schedule object: " + path);
        }
        String canonicalPath = node.path() != null ? node.path() : path;
        ensureStructure(canonicalPath);
        ScheduleDefinition definition = toDefinition(canonicalPath, node).orElseThrow();
        ActionTarget target = parseActionTarget(definition.actionType(), definition.actionJson());
        return new ScheduleView(
                canonicalPath,
                definition.scheduleId(),
                node.displayName(),
                node.description(),
                definition.enabled(),
                definition.intervalMs(),
                definition.cronExpression(),
                definition.timeZone(),
                definition.actionType(),
                target.objectPath(),
                target.functionName(),
                definition.actionJson(),
                definition.lastTickAt(),
                definition.lastError()
        );
    }

    @Transactional
    public ScheduleView create(
            String scheduleId,
            String displayName,
            String description,
            Boolean enabled,
            Long intervalMs,
            String objectPath,
            String functionName
    ) {
        return create(scheduleId, displayName, description, enabled, intervalMs, null, null, objectPath, functionName);
    }

    @Transactional
    public ScheduleView create(
            String scheduleId,
            String displayName,
            String description,
            Boolean enabled,
            Long intervalMs,
            String cronExpression,
            String timeZone,
            String objectPath,
            String functionName
    ) {
        if (scheduleId == null || scheduleId.isBlank()) {
            throw new IllegalArgumentException("scheduleId is required");
        }
        String path = pathForScheduleId(scheduleId);
        if (objectManager.tree().findByPath(path).isPresent()) {
            throw new IllegalArgumentException("Schedule already exists: " + scheduleId);
        }
        requireValidScheduleInputs(cronExpression, timeZone);
        requirePositiveInterval(intervalMs);
        ActionTarget preparedAction = null;
        if (objectPath != null || functionName != null) {
            preparedAction = requireActionTarget(objectPath, functionName);
        }
        String nodeName = sanitizeNodeName(scheduleId);
        PlatformObject created = objectManager.create(
                SCHEDULES_ROOT,
                nodeName,
                ObjectType.SCHEDULE,
                displayName != null && !displayName.isBlank() ? displayName : scheduleId,
                description != null ? description : "",
                null
        );
        String canonicalPath = created != null && created.path() != null ? created.path() : path;
        applyScheduleFields(canonicalPath, scheduleId, enabled, intervalMs, cronExpression, timeZone,
                preparedAction);
        AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                ? authorPrincipalResolver.getIfAvailable()
                : null;
        String callerName = resolver != null ? resolver.currentAuthorName() : null;
        if (callerName != null) {
            setSystemString(canonicalPath, "owner", callerName);
        }
        if (displayName != null && !displayName.isBlank()) {
            objectManager.updateInfo(canonicalPath, displayName, description != null ? description : "");
        }
        return getByPath(canonicalPath);
    }

    @Transactional
    public ScheduleView update(
            String path,
            String displayName,
            String description,
            Boolean enabled,
            Long intervalMs,
            String objectPath,
            String functionName
    ) {
        return update(path, displayName, description, enabled, intervalMs, null, null, objectPath, functionName);
    }

    @Transactional
    public ScheduleView update(
            String path,
            String displayName,
            String description,
            Boolean enabled,
            Long intervalMs,
            String cronExpression,
            String timeZone,
            String objectPath,
            String functionName
    ) {
        requirePositiveInterval(intervalMs);
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.SCHEDULE) {
            throw new IllegalArgumentException("Not a schedule object: " + path);
        }
        String canonicalPath = node.path() != null ? node.path() : path;
        ensureStructure(canonicalPath);
        node = objectManager.require(canonicalPath);
        String existingOwner = readString(node, "owner").filter(s -> !s.isBlank()).orElse(null);
        AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                ? authorPrincipalResolver.getIfAvailable()
                : null;
        if (resolver != null) {
            resolver.requireCanModifyOwned(existingOwner, "schedule", canonicalPath);
        }
        String scheduleId = readString(node, "scheduleId").orElse(canonicalPath.substring(canonicalPath.lastIndexOf('.') + 1));
        requireValidScheduleInputs(cronExpression, timeZone);
        ActionTarget preparedAction = null;
        if (objectPath != null || functionName != null) {
            ScheduleDefinition current = toDefinition(canonicalPath, node).orElseThrow();
            ActionTarget stored = parseActionTarget(current.actionType(), current.actionJson());
            preparedAction = requireActionTarget(
                    objectPath != null ? objectPath : stored.objectPath(),
                    functionName != null ? functionName : stored.functionName()
            );
        }
        String nextDisplayName = displayName != null && !displayName.isBlank() ? displayName : node.displayName();
        String nextDescription = description != null ? description : node.description();
        objectManager.updateInfo(canonicalPath, nextDisplayName, nextDescription);
        applyScheduleFields(canonicalPath, scheduleId, enabled, intervalMs, cronExpression, timeZone,
                preparedAction);
        String callerName = resolver != null ? resolver.currentAuthorName() : null;
        if (callerName != null) {
            setSystemString(canonicalPath, "owner", callerName);
        }
        return getByPath(canonicalPath);
    }

    public String pathForScheduleId(String scheduleId) {
        return SCHEDULES_ROOT + "." + sanitizeNodeName(scheduleId);
    }

    private static void requireValidScheduleInputs(String cronExpression, String timeZone) {
        if (cronExpression != null) {
            ScheduleDueChecker.normalizeCronOrBlank(cronExpression);
        }
        if (timeZone != null) {
            ScheduleDueChecker.resolveZone(timeZone.isBlank() ? "UTC" : timeZone);
        }
    }

    private static void requirePositiveInterval(Long intervalMs) {
        if (intervalMs != null && intervalMs <= 0) {
            throw new IllegalArgumentException("intervalMs must be positive");
        }
        if (intervalMs != null && intervalMs > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("intervalMs must not exceed " + Integer.MAX_VALUE);
        }
    }

    /**
     * Direct write of one schedule variable. The stored value and the error text match create/update.
     * A non-schedule node and any other variable name are returned unchanged.
     */
    public DataRecord validateAndNormalizeExternalScheduleField(PlatformObject node, String name, DataRecord value) {
        if (Boolean.TRUE.equals(normalizedWrite.get())
                || node == null || node.type() != ObjectType.SCHEDULE || !isExternalScheduleField(name)
                || value == null || value.rowCount() == 0) {
            return value;
        }
        Object raw = value.firstRow().get("value");
        return switch (name) {
            case "intervalMs" -> textRecord(value, requireInterval(raw));
            case "cronExpression" -> textRecord(value, requireCron(raw));
            case "timeZone" -> textRecord(value, requireScheduleTimeZone(raw));
            case "actionType" -> textRecord(value, requireActionType(node, raw));
            case "actionJson" -> textRecord(value, requireActionJson(node, raw));
            default -> value;
        };
    }

    private static int requireInterval(Object raw) {
        long interval = readInterval(raw);
        requirePositiveInterval(interval);
        return Math.toIntExact(interval);
    }

    private static long readInterval(Object raw) {
        if (raw instanceof Integer || raw instanceof Long || raw instanceof Short || raw instanceof Byte) {
            return ((Number) raw).longValue();
        }
        if (raw instanceof Number number) {
            return integralInterval(number.doubleValue());
        }
        if (raw instanceof String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                throw new IllegalArgumentException("intervalMs must be an integer");
            }
            try {
                return Long.parseLong(trimmed);
            } catch (NumberFormatException ex) {
                try {
                    return integralInterval(Double.parseDouble(trimmed));
                } catch (NumberFormatException ignored) {
                    throw new IllegalArgumentException("intervalMs must be an integer");
                }
            }
        }
        throw new IllegalArgumentException("intervalMs must be an integer");
    }

    /**
     * An integral fraction such as {@code 1.0} is that integer. A truncated fraction is rejected
     * so {@code 1.9} cannot be stored as {@code 1}.
     */
    private static long integralInterval(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value) || value != Math.rint(value)) {
            throw new IllegalArgumentException("intervalMs must be an integer");
        }
        if (value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("intervalMs must not exceed " + Integer.MAX_VALUE);
        }
        if (value < Integer.MIN_VALUE) {
            throw new IllegalArgumentException("intervalMs must be positive");
        }
        return (long) value;
    }

    private static String requireCron(Object raw) {
        if (!(raw instanceof String text)) {
            throw new IllegalArgumentException("cronExpression must be a string");
        }
        return ScheduleDueChecker.normalizeCronOrBlank(text);
    }

    private static String requireScheduleTimeZone(Object raw) {
        if (!(raw instanceof String text)) {
            throw new IllegalArgumentException("timeZone must be a string");
        }
        if (text.isBlank()) {
            return "UTC";
        }
        ScheduleDueChecker.resolveZone(text);
        return text.trim();
    }

    /**
     * Stores {@code actionType} and {@code actionJson} as one pair. A blank action stays blank
     * so a tick does not invoke it. A non-blank action with a blank type is {@code invoke_function}.
     * The values already on the node are not consulted. An invoke target is stored as the
     * canonical path and the trimmed function name. One optimistic-revision check covers both fields.
     */
    @Transactional
    public void storeActionPair(String path, String actionType, String actionJson) {
        requireSchedule(path);
        objectManager.runWithScheduleActionLocks(path, () ->
                storePreparedAction(path, normalizeIncomingActionPair(actionType, actionJson, true), false));
    }

    /**
     * Same format checks as {@link #storeActionPair}, without requiring the invoke target to exist yet.
     * Backup import uses this while nodes are still being created, then
     * {@link #requireStoredActionTarget(String)} after the tree is complete.
     */
    @Transactional
    public void storeActionPairDeferringTarget(String path, String actionType, String actionJson) {
        requireSchedule(path);
        objectManager.runWithScheduleActionLocks(path, () ->
                storePreparedAction(path, normalizeIncomingActionPair(actionType, actionJson, false), true));
    }

    /**
     * After every imported node exists, require an invoke target and store its canonical path.
     * A blank action and {@code write_point} do not require the device to exist.
     */
    public void requireStoredActionTarget(String path) {
        objectManager.runWithScheduleActionLocks(path, () -> requireStoredActionTargetUnderLock(path));
    }

    private void requireStoredActionTargetUnderLock(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.SCHEDULE) {
            return;
        }
        String type = readString(node, "actionType").orElse("").trim();
        String json = readString(node, "actionJson").orElse("");
        if (ACTION_REPORT.equals(type) && !json.isBlank()) {
            var action = readActionObject(json);
            if (!isBlankAction(action)) requireReport(action, true);
            return;
        }
        if (!ACTION_INVOKE_FUNCTION.equals(type) || json.isBlank()) {
            return;
        }
        Map<String, Object> action = readActionObject(json);
        if (isBlankAction(action)) {
            return;
        }
        String canonical = storeInvokeAction(action, json);
        if (!canonical.equals(json)) {
            storePreparedAction(path, new StoredAction(type, canonical), true);
        }
    }

    private void requireSchedule(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.SCHEDULE) {
            throw new IllegalArgumentException("Not a schedule object: " + path);
        }
    }

    /**
     * {@code systemWrite} is the backup-import path. It does not stamp {@code owner}, so the
     * imported principal stays the one in the snapshot and the scheduler does not run as the importer.
     * Both values are already checked. They are stored in one write, and the live node changes
     * only after that write returns, so a failure leaves {@code owner}, both action fields, and
     * the revision as they were.
     */
    private void storePreparedAction(String path, StoredAction action, boolean systemWrite) {
        boolean previous = normalizedWrite.get();
        normalizedWrite.set(Boolean.TRUE);
        try {
            Map<String, DataRecord> values = new LinkedHashMap<>();
            values.put("actionType", stringRecord(action.type()));
            values.put("actionJson", stringRecord(action.json()));
            objectManager.applyPreparedVariableValues(path, values, !systemWrite);
        } finally {
            normalizedWrite.set(previous);
        }
    }

    private static DataRecord stringRecord(String value) {
        return DataRecord.single(STRING_SCHEMA, Map.of("value", value != null ? value : ""));
    }

    /**
     * A blank action is stored blank, not as {@code invoke_function}, so a tick does not try to
     * run it. A non-blank payload with a blank type is checked as {@code invoke_function}.
     * When {@code requireTargets} is false, a missing object or function is not rejected yet.
     * The names are still trimmed, and an object already in the tree is stored at its canonical path.
     */
    private StoredAction normalizeIncomingActionPair(String actionType, String actionJson, boolean requireTargets) {
        String requested = actionType == null ? "" : actionType.trim();
        String type = requested.isEmpty() ? ACTION_INVOKE_FUNCTION : requested;
        if (!ACTION_INVOKE_FUNCTION.equals(type) && !ACTION_WRITE_POINT.equals(type) && !ACTION_REPORT.equals(type)) {
            throw new IllegalArgumentException("Unknown actionType: " + type);
        }
        if (actionJson == null || actionJson.isBlank()) {
            return new StoredAction(blankTypeStaysBlank(requested, type), "");
        }
        Map<String, Object> action = readActionObject(actionJson);
        if (isBlankAction(action)) {
            return new StoredAction(blankTypeStaysBlank(requested, type), actionJson);
        }
        if (ACTION_REPORT.equals(type)) {
            requireReport(action, requireTargets);
            return new StoredAction(type, actionJson);
        }
        if (ACTION_WRITE_POINT.equals(type)) {
            if (!isWritePointShape(action)) {
                throw new IllegalArgumentException("actionType write_point does not match actionJson");
            }
            requireWritePointAction(action);
            return new StoredAction(type, actionJson);
        }
        if (isWritePointShape(action)) {
            throw new IllegalArgumentException("actionJson write_point does not match actionType invoke_function");
        }
        requireInvokeShape(action);
        if (!requireTargets) {
            return new StoredAction(type, canonicalizeDeferredInvokeAction(action, actionJson));
        }
        return new StoredAction(type, storeInvokeAction(action, actionJson));
    }

    /**
     * A blank requested type with a blank action stays blank. Storing {@code invoke_function}
     * would make the tick parse that empty payload and record {@code lastError} on every poll.
     */
    private static String blankTypeStaysBlank(String requested, String effective) {
        return requested.isEmpty() ? "" : effective;
    }

    /**
     * A single-field write is checked against the other field already stored. A missing or blank
     * {@code actionType} counts as {@code invoke_function}. A {@code write_point} payload is
     * rejected while that type is still {@code invoke_function}, so a tick never sees a pair it
     * cannot run. The only transitional value is a blank {@code actionJson} ({@code {}} or empty
     * object and function): write that, then the new type, then the new payload. Bundle
     * {@link #upsert} does not use this gap; it stores a checked pair in one call.
     */
    private static String effectiveActionType(String actionType) {
        String type = actionType == null ? "" : actionType.trim();
        return type.isEmpty() ? ACTION_INVOKE_FUNCTION : type;
    }

    private String requireActionType(PlatformObject node, Object raw) {
        String text = raw instanceof String value ? value.trim() : String.valueOf(raw);
        if (!ACTION_INVOKE_FUNCTION.equals(text) && !ACTION_WRITE_POINT.equals(text) && !ACTION_REPORT.equals(text)) {
            throw new IllegalArgumentException("Unknown actionType: " + text);
        }
        String storedJson = readString(node, "actionJson").orElse("");
        if (storedJson.isBlank()) {
            return text;
        }
        Map<String, Object> action = readActionObject(storedJson);
        if (isBlankAction(action)) {
            return text;
        }
        if (ACTION_REPORT.equals(text)) {
            requireReport(action, true);
            return text;
        }
        if (ACTION_WRITE_POINT.equals(text)) {
            if (isWritePointShape(action)) {
                requireWritePointAction(action);
                return text;
            }
            throw new IllegalArgumentException("actionType write_point does not match actionJson");
        }
        if (isWritePointShape(action)) {
            throw new IllegalArgumentException("actionType invoke_function does not match actionJson");
        }
        requireInvokeAction(action);
        return text;
    }

    private String requireActionJson(PlatformObject node, Object raw) {
        if (!(raw instanceof String text)) {
            throw new IllegalArgumentException("actionJson must be a string");
        }
        if (text.isBlank()) {
            return "";
        }
        Map<String, Object> action = readActionObject(text);
        if (isBlankAction(action)) {
            return text;
        }
        String actionType = effectiveActionType(readString(node, "actionType").orElse(""));
        if (ACTION_REPORT.equals(actionType)) {
            requireReport(action, true);
            return text;
        }
        if (ACTION_WRITE_POINT.equals(actionType)) {
            if (!isWritePointShape(action)) {
                throw new IllegalArgumentException("actionJson does not match actionType write_point");
            }
            requireWritePointAction(action);
            return text;
        }
        if (!ACTION_INVOKE_FUNCTION.equals(actionType)) {
            throw new IllegalArgumentException("Unknown actionType: " + actionType);
        }
        if (isWritePointShape(action)) {
            throw new IllegalArgumentException("actionJson write_point does not match actionType invoke_function");
        }
        return storeInvokeAction(action, text);
    }

    private static void requireInvokeShape(Map<String, Object> action) {
        if (!action.containsKey("objectPath") || !action.containsKey("functionName")
                || !(action.get("objectPath") instanceof String)
                || !(action.get("functionName") instanceof String)) {
            throw new IllegalArgumentException("actionJson requires string objectPath and functionName");
        }
    }

    /**
     * Trims the invoke names and, when the object is already in the tree, stores its canonical path.
     * A missing object or function is left for {@link #requireStoredActionTarget(String)}.
     */
    private String canonicalizeDeferredInvokeAction(Map<String, Object> action, String original) {
        requireInvokeShape(action);
        String objectPath = ((String) action.get("objectPath")).trim();
        String functionName = ((String) action.get("functionName")).trim();
        String canonicalPath = objectPath;
        if (!objectPath.isEmpty() && objectManager.tree() != null) {
            Optional<PlatformObject> existing = objectManager.tree().findByPath(objectPath);
            if (existing.isPresent() && existing.get().path() != null) {
                canonicalPath = existing.get().path();
            }
        }
        if (canonicalPath.equals(action.get("objectPath")) && functionName.equals(action.get("functionName"))) {
            return original;
        }
        action.put("objectPath", canonicalPath);
        action.put("functionName", functionName);
        try {
            return objectMapper.writeValueAsString(action);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid schedule actionJson", ex);
        }
    }

    private String storeInvokeAction(Map<String, Object> action, String original) {
        requireInvokeShape(action);
        String objectPath = (String) action.get("objectPath");
        String functionName = (String) action.get("functionName");
        ActionTarget checked = requireActionTarget(objectPath, functionName);
        if (checked.objectPath().equals(objectPath) && checked.functionName().equals(functionName)) {
            return original;
        }
        action.put("objectPath", checked.objectPath());
        action.put("functionName", checked.functionName());
        try {
            return objectMapper.writeValueAsString(action);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid schedule actionJson", ex);
        }
    }

    private void requireReport(Map<String, Object> action, boolean resolve) {
        var request = ScheduledReportAction.parse(action);
        if (resolve) {
            var target = resolveActionObject(request.path());
            if (target == null || target.type() != ObjectType.REPORT) {
                throw new IllegalArgumentException("Expected a report object");
            }
        }
    }

    private void requireInvokeAction(Map<String, Object> action) {
        storeInvokeAction(action, "");
    }

    private static boolean isWritePointShape(Map<String, Object> action) {
        return action.get("pointId") instanceof String pointId && !pointId.isBlank();
    }

    private static boolean isBlankAction(Map<String, Object> action) {
        if (action.isEmpty()) {
            return true;
        }
        for (Map.Entry<String, Object> entry : action.entrySet()) {
            String key = entry.getKey();
            if (!"objectPath".equals(key) && !"functionName".equals(key)) {
                return false;
            }
            Object value = entry.getValue();
            if (!(value instanceof String text) || !text.isBlank()) {
                return false;
            }
        }
        return true;
    }

    private Map<String, Object> readActionObject(String text) {
        try {
            Object parsed = objectMapper.readValue(text, ACTION_MAP);
            if (!(parsed instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("Invalid schedule actionJson");
            }
            Map<String, Object> action = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                action.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return action;
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid schedule actionJson", ex);
        }
    }

    private void requireWritePointAction(Map<String, Object> action) {
        Object objectPath = action.get("objectPath");
        if (!(objectPath instanceof String path) || path.isBlank()) {
            throw new IllegalArgumentException("write_point requires objectPath");
        }
        Object pointId = action.get("pointId");
        if (!(pointId instanceof String point) || point.isBlank()) {
            throw new IllegalArgumentException("write_point requires pointId");
        }
        boolean hasFields = action.get("fields") instanceof Map<?, ?> fields && !fields.isEmpty();
        if (!hasFields && action.get("value") == null) {
            throw new IllegalArgumentException("write_point requires fields or value");
        }
    }

    /**
     * A blank object and a blank function stay allowed: the schedule has no action.
     * A named object must exist, and a named function must be declared on it or deployed
     * for that path. Both names are stored trimmed, and the object path is the canonical one.
     * Clearing a saved action takes both fields blank; a blank object with a saved function
     * is {@code Unknown function}.
     */
    private ActionTarget requireActionTarget(String objectPath, String functionName) {
        String path = objectPath == null ? "" : objectPath.trim();
        String function = functionName == null ? "" : functionName.trim();
        if (path.isEmpty() && function.isEmpty()) {
            return new ActionTarget("", "");
        }
        PlatformObject target = path.isEmpty() ? null : resolveActionObject(path);
        if (!path.isEmpty() && (target == null || target.path() == null)) {
            throw new IllegalArgumentException("Unknown object: " + path);
        }
        if (!function.isEmpty() && (target == null || !functionIsKnown(target, function))) {
            throw new IllegalArgumentException("Unknown function: " + function);
        }
        String canonical = target != null && target.path() != null ? target.path() : "";
        return new ActionTarget(canonical, function);
    }

    /**
     * Always {@link ObjectManager#require}. On a follower that call loads a node that is already
     * in the database and not yet in memory, and it drops a memory node that the database no
     * longer has. {@link ObjectNotFoundException} becomes {@code Unknown object} rather than 404.
     */
    private PlatformObject resolveActionObject(String path) {
        try {
            return objectManager.require(path);
        } catch (ObjectNotFoundException ex) {
            throw new IllegalArgumentException("Unknown object: " + path, ex);
        }
    }

    private boolean functionIsKnown(PlatformObject node, String function) {
        if (node.functions() != null && node.functions().containsKey(function)) {
            return true;
        }
        if (applicationFunctionStore == null || node.path() == null) {
            return false;
        }
        ApplicationFunctionStore store = applicationFunctionStore.getIfAvailable();
        return store != null && store.findLatest(node.path(), function).isPresent();
    }

    private static DataRecord textRecord(DataRecord incoming, Object stored) {
        Object raw = incoming.firstRow().get("value");
        if (raw instanceof Integer && stored instanceof Integer && raw.equals(stored)) {
            return incoming;
        }
        if (raw instanceof String existing && stored instanceof String text && existing.equals(text)) {
            return incoming;
        }
        if (stored instanceof Integer number) {
            return DataRecord.single(INTEGER_SCHEMA, Map.of("value", number));
        }
        return DataRecord.single(
                incoming.schema() != null ? incoming.schema() : STRING_SCHEMA,
                Map.of("value", stored == null ? "" : stored)
        );
    }

    private void applyScheduleFields(
            String path,
            String scheduleId,
            Boolean enabled,
            Long intervalMs,
            String cronExpression,
            String timeZone,
            ActionTarget preparedAction
    ) {
        requirePositiveInterval(intervalMs);
        ensureStructure(path);
        boolean previous = normalizedWrite.get();
        normalizedWrite.set(Boolean.TRUE);
        try {
            setString(path, "scheduleId", scheduleId);
            if (enabled != null) {
                setBoolean(path, "enabled", enabled);
            }
            if (intervalMs != null) {
                setInteger(path, "intervalMs", intervalMs);
            }
            if (cronExpression != null) {
                setString(path, "cronExpression", ScheduleDueChecker.normalizeCronOrBlank(cronExpression));
            }
            if (timeZone != null) {
                setString(path, "timeZone", timeZone.isBlank() ? "UTC" : timeZone.trim());
            }
            if (preparedAction != null) {
                Map<String, DataRecord> action = new LinkedHashMap<>();
                action.put("actionType", stringRecord(ACTION_INVOKE_FUNCTION));
                action.put("actionJson", stringRecord(buildActionJson(
                        preparedAction.objectPath(),
                        preparedAction.functionName()
                )));
                // Owner is written by create/update after this call.
                objectManager.applyPreparedVariableValues(path, action, false);
            }
        } finally {
            normalizedWrite.set(previous);
        }
    }

    private String buildActionJson(String objectPath, String functionName) {
        try {
            Map<String, Object> action = new LinkedHashMap<>();
            action.put("objectPath", objectPath != null ? objectPath : "");
            action.put("functionName", functionName != null ? functionName : "");
            return objectMapper.writeValueAsString(action);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Failed to serialize schedule action", ex);
        }
    }

    private ActionTarget parseActionTarget(String actionType, String actionJson) {
        if (!ACTION_INVOKE_FUNCTION.equals(actionType) || actionJson == null || actionJson.isBlank()) {
            return new ActionTarget("", "");
        }
        try {
            Map<?, ?> action = objectMapper.readValue(actionJson, Map.class);
            return new ActionTarget(
                    stringValue(action.get("objectPath")),
                    stringValue(action.get("functionName"))
            );
        } catch (Exception ex) {
            return new ActionTarget("", "");
        }
    }

    private static String stringValue(Object value) {
        return value != null ? String.valueOf(value) : "";
    }

    private record ActionTarget(String objectPath, String functionName) {
    }

    private record StoredAction(String type, String json) {
    }

    public void recordTick(String path, Instant at, String error) {
        if (objectManager.tree().findByPath(path).isEmpty()) {
            return;
        }
        try {
            setString(path, "lastTickAt", at != null ? at.toString() : "");
            setString(path, "lastError", error != null ? error : "");
        } catch (ObjectNotFoundException ex) {
            // Tick finished after the tree node was removed. Do not fail the scheduler thread.
        }
    }

    /**
     * Records a failed tick without advancing {@code lastTickAt}: the schedule stays due
     * and the action is retried on the next scheduler poll.
     * A missing tree node is not an error of the scheduler thread: the schedule is already gone.
     * Not {@code @Transactional}: a caught {@link ObjectNotFoundException} from the inner write
     * would otherwise mark this transaction rollback-only and escape as
     * {@code UnexpectedRollbackException} from the scheduler thread.
     */
    public void recordError(String path, String error) {
        if (objectManager.tree().findByPath(path).isEmpty()) {
            return;
        }
        try {
            setString(path, "lastError", error != null ? error : "");
        } catch (ObjectNotFoundException ex) {
            // Node removed during the tick. The caller already logged the action failure.
        }
    }

    private void ensureStructure(String path) {
        structureService.ensureScheduleStructure(path);
    }

    private Optional<ScheduleDefinition> toDefinition(String path, PlatformObject node) {
        String scheduleId = readString(node, "scheduleId").orElse(path.substring(path.lastIndexOf('.') + 1));
        return Optional.of(new ScheduleDefinition(
                path,
                scheduleId,
                readBoolean(node, "enabled").orElse(true),
                readInteger(node, "intervalMs").orElse(60_000L),
                readString(node, "cronExpression").orElse(""),
                readString(node, "timeZone").orElse("UTC"),
                readString(node, "actionType").orElse(ACTION_INVOKE_FUNCTION),
                readString(node, "actionJson").orElse("{}"),
                readInstant(node, "lastTickAt"),
                readString(node, "lastError").orElse(null),
                readString(node, "owner").filter(s -> !s.isBlank()).orElse(null),
                "tree:" + node.id() + ":" + node.createdAt().toEpochMilli()
        ));
    }

    public static String sanitizeNodeName(String name) {
        if (name == null || name.isBlank()) {
            return "schedule";
        }
        String sanitized = name.replaceAll("[^a-zA-Z0-9_-]", "_");
        return sanitized.isEmpty() ? "schedule" : sanitized;
    }

    private void setString(String path, String variable, String value) {
        objectManager.setVariableValue(path, variable, DataRecord.single(STRING_SCHEMA, java.util.Map.of("value", value != null ? value : "")));
    }

    private void setSystemString(String path, String variable, String value) {
        objectManager.setSystemVariableValue(path, variable, DataRecord.single(STRING_SCHEMA, java.util.Map.of("value", value)));
    }

    private void setInteger(String path, String variable, long value) {
        if (value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(variable + " must not exceed " + Integer.MAX_VALUE);
        }
        objectManager.setVariableValue(path, variable, DataRecord.single(INTEGER_SCHEMA, java.util.Map.of("value", (int) value)));
    }

    private void setBoolean(String path, String variable, boolean value) {
        objectManager.setVariableValue(path, variable, DataRecord.single(BOOLEAN_SCHEMA, java.util.Map.of("value", value)));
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

    private static Optional<Long> readInteger(PlatformObject node, String name) {
        return node.getVariable(name).flatMap(Variable::value).map(r -> {
            Object v = r.firstRow().get("value");
            if (v instanceof Number n) {
                return n.longValue();
            }
            return Long.parseLong(String.valueOf(v));
        });
    }

    private static Instant readInstant(PlatformObject node, String name) {
        return readString(node, name)
                .filter(s -> !s.isBlank())
                .map(Instant::parse)
                .orElse(null);
    }

    public record ScheduleDefinition(
            String path,
            String scheduleId,
            boolean enabled,
            long intervalMs,
            String cronExpression,
            String timeZone,
            String actionType,
            String actionJson,
            Instant lastTickAt,
            String lastError,
            String owner,
            String generation
    ) {
        public ScheduleDefinition(
                String path, String scheduleId, boolean enabled, long intervalMs, String cronExpression,
                String timeZone, String actionType, String actionJson, Instant lastTickAt, String lastError, String owner
        ) {
            this(path, scheduleId, enabled, intervalMs, cronExpression, timeZone, actionType, actionJson,
                    lastTickAt, lastError, owner, "tree:" + path);
        }

        public ScheduleDefinition(
                String path,
                String scheduleId,
                boolean enabled,
                long intervalMs,
                String cronExpression,
                String timeZone,
                String actionType,
                String actionJson,
                Instant lastTickAt,
                String lastError
        ) {
            this(path, scheduleId, enabled, intervalMs, cronExpression, timeZone, actionType, actionJson,
                    lastTickAt, lastError, null);
        }

        public ScheduleDefinition(
                String path,
                String scheduleId,
                boolean enabled,
                long intervalMs,
                String actionType,
                String actionJson,
                Instant lastTickAt,
                String lastError
        ) {
            this(path, scheduleId, enabled, intervalMs, "", "UTC", actionType, actionJson, lastTickAt, lastError, null);
        }
    }

    public record ScheduleView(
            String path,
            String scheduleId,
            String displayName,
            String description,
            boolean enabled,
            long intervalMs,
            String cronExpression,
            String timeZone,
            String actionType,
            String objectPath,
            String functionName,
            String actionJson,
            Instant lastTickAt,
            String lastError
    ) {
    }
}
