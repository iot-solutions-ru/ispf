package com.ispf.server.schedule;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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
    private ApplicationFunctionStore applicationFunctionStore;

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
    void setApplicationFunctionStore(ApplicationFunctionStore applicationFunctionStore) {
        this.applicationFunctionStore = applicationFunctionStore;
    }

    @Transactional
    public void ensureCatalog() {
        ensureCatalogInternal();
    }

    private void ensureCatalogInternal() {
        SystemObjectCatalogSupport.ensureFolder(objectManager, SCHEDULES_ROOT, ObjectType.SCHEDULES, null);
    }

    /** Hot path from platform scheduler tick — read-only; catalog ensured by {@link #ensureCatalog()} at bootstrap. */
    @Transactional(readOnly = true)
    public List<ScheduleDefinition> listEnabled() {
        List<ScheduleDefinition> schedules = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (objectManager.tree().findByPath(SCHEDULES_ROOT).isPresent()) {
            for (PlatformObject child : objectManager.tree().childrenOf(SCHEDULES_ROOT)) {
                if (child.type() == ObjectType.SCHEDULE && seen.add(child.path())) {
                    toDefinition(child.path(), child).filter(ScheduleDefinition::enabled).ifPresent(schedules::add);
                }
            }
        }
        List<PlatformObject> typed = new ArrayList<>(
                objectManager.tree().findByTypes(Set.of(ObjectType.SCHEDULE)));
        typed.sort(Comparator.comparing(PlatformObject::path));
        for (PlatformObject node : typed) {
            if (seen.add(node.path())) {
                toDefinition(node.path(), node).filter(ScheduleDefinition::enabled).ifPresent(schedules::add);
            }
        }
        return schedules;
    }

    @Transactional
    public void upsert(ScheduleDefinition definition) {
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
        setString(canonicalPath, "scheduleId", definition.scheduleId());
        setBoolean(canonicalPath, "enabled", definition.enabled());
        setInteger(canonicalPath, "intervalMs", definition.intervalMs());
        setString(canonicalPath, "cronExpression",
                definition.cronExpression() != null ? definition.cronExpression() : "");
        setString(canonicalPath, "timeZone", definition.timeZone() != null && !definition.timeZone().isBlank()
                ? definition.timeZone() : "UTC");
        setString(canonicalPath, "actionType", definition.actionType());
        setString(canonicalPath, "actionJson", definition.actionJson());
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
        requireActionTarget(objectPath, functionName);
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
                objectPath, functionName);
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
        String scheduleId = readString(node, "scheduleId").orElse(canonicalPath.substring(canonicalPath.lastIndexOf('.') + 1));
        requireValidScheduleInputs(cronExpression, timeZone);
        String nextDisplayName = displayName != null && !displayName.isBlank() ? displayName : node.displayName();
        String nextDescription = description != null ? description : node.description();
        objectManager.updateInfo(canonicalPath, nextDisplayName, nextDescription);
        applyScheduleFields(canonicalPath, scheduleId, enabled, intervalMs, cronExpression, timeZone,
                objectPath, functionName);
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

    /**
     * A blank object and a blank function stay allowed: the schedule has no action.
     * A named object or function must already exist, for a disabled schedule as well.
     */
    private PlatformObject requireActionTarget(String objectPath, String functionName) {
        String path = objectPath == null ? "" : objectPath.trim();
        String function = functionName == null ? "" : functionName.trim();
        if (path.isEmpty() && function.isEmpty()) {
            return null;
        }
        PlatformObject node = resolveActionObject(path);
        if (!path.isEmpty() && (node == null || node.path() == null)) {
            throw new IllegalArgumentException("Unknown object: " + path);
        }
        if (!function.isEmpty() && !functionIsKnown(node, path, function)) {
            throw new IllegalArgumentException("Unknown function: " + function);
        }
        return node;
    }

    /**
     * Memory first. A follower may not have the node yet, so a miss loads it the same way as {@code require}.
     * A missing object stays {@code Unknown object}, not a 404.
     */
    private PlatformObject resolveActionObject(String path) {
        if (path.isEmpty()) {
            return null;
        }
        if (objectManager.tree() != null) {
            PlatformObject cached = objectManager.tree().findByPath(path).orElse(null);
            if (cached != null) {
                return cached;
            }
        }
        try {
            return objectManager.require(path);
        } catch (ObjectNotFoundException ex) {
            return null;
        }
    }

    /**
     * A tree descriptor is enough. A deployed application function is also enough:
     * the tick can run it before the first call writes the descriptor.
     */
    private boolean functionIsKnown(PlatformObject node, String path, String function) {
        if (node != null && node.functions().containsKey(function)) {
            return true;
        }
        if (applicationFunctionStore == null) {
            return false;
        }
        String lookupPath = node != null && node.path() != null ? node.path() : path;
        return !lookupPath.isEmpty()
                && applicationFunctionStore.findLatest(lookupPath, function).isPresent();
    }

    private static void requirePositiveInterval(Long intervalMs) {
        if (intervalMs != null && intervalMs <= 0) {
            throw new IllegalArgumentException("intervalMs must be positive");
        }
        if (intervalMs != null && intervalMs > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("intervalMs must not exceed " + Integer.MAX_VALUE);
        }
    }

    private void applyScheduleFields(
            String path,
            String scheduleId,
            Boolean enabled,
            Long intervalMs,
            String cronExpression,
            String timeZone,
            String objectPath,
            String functionName
    ) {
        requirePositiveInterval(intervalMs);
        ensureStructure(path);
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
            ScheduleDueChecker.resolveZone(timeZone.isBlank() ? "UTC" : timeZone);
            setString(path, "timeZone", timeZone.isBlank() ? "UTC" : timeZone.trim());
        }
        if (objectPath != null || functionName != null) {
            ScheduleDefinition current = toDefinition(path, objectManager.require(path)).orElseThrow();
            ActionTarget target = parseActionTarget(current.actionType(), current.actionJson());
            String nextObjectPath = objectPath != null ? objectPath.trim() : target.objectPath();
            String nextFunctionName = functionName != null ? functionName.trim() : target.functionName();
            PlatformObject targetNode = requireActionTarget(nextObjectPath, nextFunctionName);
            if (targetNode != null && targetNode.path() != null) {
                nextObjectPath = targetNode.path();
            }
            setString(path, "actionType", "invoke_function");
            setString(path, "actionJson", buildActionJson(nextObjectPath, nextFunctionName));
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
        if (!"invoke_function".equals(actionType) || actionJson == null || actionJson.isBlank()) {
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
                readString(node, "actionType").orElse("invoke_function"),
                readString(node, "actionJson").orElse("{}"),
                readInstant(node, "lastTickAt"),
                readString(node, "lastError").orElse(null)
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
            String lastError
    ) {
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
            this(path, scheduleId, enabled, intervalMs, "", "UTC", actionType, actionJson, lastTickAt, lastError);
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
