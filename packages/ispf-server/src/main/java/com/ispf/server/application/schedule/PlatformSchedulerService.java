package com.ispf.server.application.schedule;

import com.ispf.server.report.ScheduledReportAction;
import com.ispf.server.report.ScheduledReportJobs;
import tools.jackson.databind.ObjectMapper;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.server.api.dto.DataRecordPayloadRequest;
import com.ispf.server.config.ClusterProperties;
import com.ispf.server.driver.DriverRuntimeService;
import com.ispf.server.function.FunctionService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.schedule.ScheduleDueChecker;
import com.ispf.server.schedule.ScheduleObjectService;
import com.ispf.server.platform.PlatformLeaderLockService;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.tenant.TenantOwnedRows;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class PlatformSchedulerService {

    private static final Logger log = LoggerFactory.getLogger(PlatformSchedulerService.class);

    private static final String SCHEDULER_LOCK = "platform_scheduler";

    /**
     * Default due-poll period. Schedule {@code intervalMs} below this value cannot fire more often
     * than the poll (configure {@code ispf.scheduler.poll-delay-ms}).
     */
    public static final long DEFAULT_POLL_DELAY_MS = 1_000L;

    private final JdbcTemplate jdbcTemplate;
    private final FunctionService functionService;
    private final DriverRuntimeService driverRuntimeService;
    private final ObjectMapper objectMapper;
    private final PlatformLeaderLockService leaderLockService;
    private final ScheduleObjectService scheduleObjectService;
    private final ClusterProperties clusterProperties;
    private final ObjectManager objectManager;
    private ObjectProvider<ScheduledReportJobs> scheduledReports;
    private ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver;
    private ObjectProvider<ObjectAccessService> objectAccessService;

    @Autowired
    void setScheduledReports(ObjectProvider<ScheduledReportJobs> scheduledReports) {
        this.scheduledReports = scheduledReports;
    }

    public PlatformSchedulerService(
            JdbcTemplate jdbcTemplate,
            FunctionService functionService,
            DriverRuntimeService driverRuntimeService,
            ObjectMapper objectMapper,
            PlatformLeaderLockService leaderLockService,
            ScheduleObjectService scheduleObjectService,
            ClusterProperties clusterProperties,
            ObjectManager objectManager
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.functionService = functionService;
        this.driverRuntimeService = driverRuntimeService;
        this.objectMapper = objectMapper;
        this.leaderLockService = leaderLockService;
        this.scheduleObjectService = scheduleObjectService;
        this.clusterProperties = clusterProperties;
        this.objectManager = objectManager;
    }

    @Autowired(required = false)
    void setSecurityServices(
            ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver,
            ObjectProvider<ObjectAccessService> objectAccessService
    ) {
        this.authorPrincipalResolver = authorPrincipalResolver;
        this.objectAccessService = objectAccessService;
    }

    /**
     * Stops a leftover {@code platform_schedules} row when the tree schedule is removed.
     * Only a row visible in the caller's tenant scope is changed. {@link #tickLegacySchedules}
     * runs that row only while the tree no longer owns the id.
     */
    public void disable(String scheduleId) {
        if (scheduleId == null || scheduleId.isBlank()) {
            return;
        }
        TenantOwnedRows.Filter owner = TenantOwnedRows.filter("tenant_id");
        jdbcTemplate.update(
                "UPDATE platform_schedules SET enabled = ? WHERE schedule_id = ? AND " + owner.sql(),
                owner.args(false, scheduleId)
        );
    }

    /**
     * Rows belong to the tenant of the caller's scope ({@code tenant_id}, {@code NULL} = platform). An existing
     * {@code schedule_id} owned by someone the caller cannot see is refused; an update keeps the row's owner.
     */
    public void upsert(PlatformSchedule schedule) {
        if (ScheduleObjectService.ACTION_REPORT.equals(schedule.actionType())) {
            try {
                ScheduledReportAction.parse(objectMapper.readValue(schedule.actionJson(), Map.class));
            } catch (tools.jackson.core.JacksonException ex) {
                throw new IllegalArgumentException("Invalid archive_report action", ex);
            }
        }
        AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                ? authorPrincipalResolver.getIfAvailable()
                : null;
        List<Map<String, Object>> existing = jdbcTemplate.queryForList(
                "SELECT tenant_id, owner FROM platform_schedules WHERE schedule_id = ?",
                schedule.scheduleId()
        );
        if (!existing.isEmpty()) {
            Object tenantOwner = existing.get(0).get("tenant_id");
            if (!TenantOwnedRows.isVisible(tenantOwner != null ? String.valueOf(tenantOwner) : null)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "scheduleId is already in use");
            }
            Object rawRowOwner = existing.get(0).get("owner");
            String existingOwner = rawRowOwner != null ? String.valueOf(rawRowOwner) : null;
            if (resolver != null) {
                resolver.requireCanModifyOwned(existingOwner, "schedule", schedule.scheduleId());
            }
            String effectiveOwner = resolver != null ? resolver.ownerForWrite(existingOwner) : existingOwner;
            jdbcTemplate.update("""
                    UPDATE platform_schedules
                    SET app_id = ?, enabled = ?, interval_ms = ?, action_type = ?, action_json = ?, owner = ?
                    WHERE schedule_id = ?
                    """,
                    schedule.appId(),
                    schedule.enabled(),
                    schedule.intervalMs(),
                    schedule.actionType(),
                    schedule.actionJson(),
                    effectiveOwner,
                    schedule.scheduleId()
            );
            return;
        }
        String effectiveOwner = resolver != null ? resolver.ownerForWrite(null) : null;
        jdbcTemplate.update("""
                INSERT INTO platform_schedules (
                    schedule_id, app_id, enabled, interval_ms, action_type, action_json, owner, created_at, tenant_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                schedule.scheduleId(),
                schedule.appId(),
                schedule.enabled(),
                schedule.intervalMs(),
                schedule.actionType(),
                schedule.actionJson(),
                effectiveOwner,
                Timestamp.from(Instant.now()),
                TenantOwnedRows.ownerTenantId()
        );
    }

    public List<Map<String, Object>> list() {
        TenantOwnedRows.Filter owner = TenantOwnedRows.filter("tenant_id");
        return jdbcTemplate.queryForList("""
                SELECT schedule_id, app_id, enabled, interval_ms, action_type, action_json,
                       owner, last_tick_at, last_error
                FROM platform_schedules
                WHERE %s
                ORDER BY schedule_id
                """.formatted(owner.sql()), owner.args());
    }

    @Scheduled(fixedDelayString = "${ispf.scheduler.poll-delay-ms:1000}")
    public void tick() {
        if (!clusterProperties.isSchedulerActive()) {
            return;
        }
        if (!objectManager.isInitialized()) {
            return;
        }
        leaderLockService.runIfLeader(SCHEDULER_LOCK, Duration.ofSeconds(30), this::tickSchedules);
    }

    void tickSchedules() {
        try {
            tickTreeSchedules();
        } catch (RuntimeException ex) {
            // One bad tree pass must not skip legacy rows. The stack stays at debug: a warn
            // with a stack on every poll flooded the server log.
            log.warn("Platform tree schedule pass failed: {}", exceptionText(ex));
            log.debug("Platform tree schedule pass failed", ex);
        }
        tickLegacySchedules();
    }

    private void tickTreeSchedules() {
        Instant now = Instant.now();
        for (com.ispf.server.schedule.ScheduleObjectService.ScheduleDefinition schedule : scheduleObjectService.listEnabled()) {
            if (!ScheduleDueChecker.isDue(
                    now,
                    schedule.lastTickAt(),
                    schedule.intervalMs(),
                    schedule.cronExpression(),
                    schedule.timeZone()
            )) {
                continue;
            }
            ObjectTreeTenantContext.runForOwnerPath(schedule.path(), () -> {
                try {
                    runAsAuthor(schedule.owner(), schedule.path(), () ->
                            executeAction(schedule.actionType(), schedule.actionJson(), schedule.path(), now, schedule.lastTickAt(), schedule.owner(), schedule.generation()));
                    scheduleObjectService.recordTick(schedule.path(), now, null);
                } catch (Exception ex) {
                    log.warn("Platform tree schedule {} failed: {}", schedule.path(), ex.getMessage());
                    try {
                        scheduleObjectService.recordError(schedule.path(), ex.getMessage());
                    } catch (RuntimeException recordFailure) {
                        // A catalog copy has no lastError variable. Recording that must not
                        // escape the poll and skip every later schedule, including legacy rows.
                        log.warn(
                                "Platform tree schedule {} could not store lastError: {}",
                                schedule.path(),
                                exceptionText(recordFailure)
                        );
                        log.debug("Platform tree schedule {} could not store lastError", schedule.path(), recordFailure);
                    }
                }
            });
        }
    }

    private void tickLegacySchedules() {
        List<Map<String, Object>> schedules = jdbcTemplate.queryForList(
                "SELECT * FROM platform_schedules WHERE enabled = ?",
                true
        );
        Instant now = Instant.now();
        for (Map<String, Object> schedule : schedules) {
            long intervalMs = ((Number) schedule.get("interval_ms")).longValue();
            Instant lastTick = toInstant(schedule.get("last_tick_at"));
            if (lastTick != null && lastTick.plusMillis(intervalMs).isAfter(now)) {
                continue;
            }
            String scheduleId = String.valueOf(schedule.get("schedule_id"));
            if (treeOwnsSchedule(scheduleId)) {
                continue;
            }
            Object tenantOwnerValue = schedule.get("tenant_id");
            String tenantOwner = tenantOwnerValue != null ? String.valueOf(tenantOwnerValue) : null;
            Object rowOwnerValue = schedule.get("owner");
            String rowOwner = rowOwnerValue != null ? String.valueOf(rowOwnerValue) : null;
            try {
                // Legacy schedules always execute with their stored author's rights (never systemTrusted).
                TenantOwnedRows.runAsOwner(tenantOwner, () -> runLegacyAction(schedule, scheduleId, rowOwner, now));
            } catch (RuntimeException ex) {
                recordLegacyError(scheduleId, ex);
            }
        }
    }

    private void runLegacyAction(Map<String, Object> schedule, String scheduleId, String rowOwner, Instant now) {
        try {
            runAsAuthor(rowOwner, null, () -> executeAction(
                    String.valueOf(schedule.get("action_type")),
                    String.valueOf(schedule.get("action_json")),
                    scheduleId,
                    now, toInstant(schedule.get("last_tick_at")), rowOwner, "legacy:" + schedule.get("created_at")
            ));
            jdbcTemplate.update(
                    "UPDATE platform_schedules SET last_tick_at = ?, last_error = NULL WHERE schedule_id = ?",
                    Timestamp.from(now),
                    scheduleId
            );
        } catch (Exception ex) {
            recordLegacyError(scheduleId, ex);
        }
    }

    private void recordLegacyError(String scheduleId, Exception ex) {
        log.warn("Platform legacy schedule {} failed: {}", scheduleId, ex.getMessage());
        jdbcTemplate.update(
                "UPDATE platform_schedules SET last_error = ? WHERE schedule_id = ?",
                ex.getMessage(),
                scheduleId
        );
    }

    @FunctionalInterface
    private interface ThrowingAction {
        void run() throws Exception;
    }

    private void runAsAuthor(String author, String contextObjectPath, ThrowingAction action) throws Exception {
        AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                ? authorPrincipalResolver.getIfAvailable()
                : null;
        if (resolver == null) {
            action.run();
            return;
        }
        resolver.callAsAuthor(author, contextObjectPath, () -> {
            action.run();
            return null;
        });
    }

    private void executeAction(String actionType, String actionJson, String scheduleRef, Instant tickAt,
                               Instant previousTick, String owner, String generation)
            throws Exception {
        if (hasNoScheduleAction(objectMapper, actionJson)) return;
        if (ScheduleObjectService.ACTION_REPORT.equals(actionType)) {
            scheduledReports.getObject().enqueue(scheduleRef, generation, previousTick, tickAt, owner, objectMapper.readValue(actionJson, Map.class));
            return;
        }
        if (ScheduleObjectService.ACTION_INVOKE_FUNCTION.equals(actionType)) {
            executeInvokeFunction(actionJson, scheduleRef, tickAt);
            return;
        }
        if (ScheduleObjectService.ACTION_WRITE_POINT.equals(actionType)) {
            executeWritePoint(actionJson);
        }
    }

    /**
     * A blank payload, {@code {}}, or an action with no object, function, or point is not a tick.
     * Unreadable JSON is left for the action runner so the schedule records {@code lastError}.
     */
    static boolean hasNoScheduleAction(ObjectMapper objectMapper, String actionJson) {
        if (actionJson == null || actionJson.isBlank()) {
            return true;
        }
        try {
            Object parsed = objectMapper.readValue(actionJson, Map.class);
            if (!(parsed instanceof Map<?, ?> action) || action.isEmpty()) {
                return true;
            }
            String objectPath = action.get("objectPath") instanceof String path ? path.trim() : "";
            String functionName = action.get("functionName") instanceof String name ? name.trim() : "";
            String pointId = action.get("pointId") instanceof String point ? point.trim() : "";
            boolean hasFields = action.get("fields") instanceof Map<?, ?> fields && !fields.isEmpty();
            return objectPath.isEmpty() && functionName.isEmpty() && pointId.isEmpty()
                    && !hasFields && action.get("value") == null;
        } catch (Exception ex) {
            return false;
        }
    }

    private void executeInvokeFunction(String actionJson, String scheduleRef, Instant tickAt)
            throws Exception {
        Map<?, ?> action = objectMapper.readValue(actionJson, Map.class);
        String objectPath = String.valueOf(action.get("objectPath"));
        String functionName = String.valueOf(action.get("functionName"));
        Map<String, Object> row = new LinkedHashMap<>();
        if (action.get("input") instanceof Map<?, ?> inputMap) {
            for (Map.Entry<?, ?> entry : inputMap.entrySet()) {
                row.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        // Per-tick key so invoke_function schedules with required idempotencyKey advance each due.
        row.put("idempotencyKey", perTickIdempotencyKey(scheduleRef, tickAt));
        DataRecordPayloadRequest payload = new DataRecordPayloadRequest(null, List.of(row));
        functionService.invoke(objectPath, functionName, payload);
    }

    /**
     * Bundle/tree schedules are the source of truth. A leftover {@code platform_schedules}
     * row with the same id must not fire a second action.
     */
    boolean treeOwnsSchedule(String scheduleId) {
        if (scheduleId == null || scheduleId.isBlank() || "null".equals(scheduleId)) {
            return false;
        }
        String path = scheduleObjectService.pathForScheduleId(scheduleId);
        return objectManager.tree().findByPath(path).isPresent();
    }

    static String perTickIdempotencyKey(String scheduleRef, Instant tickAt) {
        String ref = scheduleRef == null || scheduleRef.isBlank() ? "schedule" : scheduleRef.trim();
        long epochMs = tickAt != null ? tickAt.toEpochMilli() : Instant.now().toEpochMilli();
        return "schedule:" + ref + ":" + epochMs;
    }

    private void executeWritePoint(String actionJson) throws Exception {
        Map<?, ?> action = objectMapper.readValue(actionJson, Map.class);
        String objectPath = String.valueOf(action.get("objectPath"));
        String pointId = String.valueOf(action.get("pointId"));
        if (objectPath == null || objectPath.isBlank() || "null".equals(objectPath)) {
            throw new IllegalArgumentException("write_point requires objectPath");
        }
        if (pointId == null || pointId.isBlank() || "null".equals(pointId)) {
            throw new IllegalArgumentException("write_point requires pointId");
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        Object fieldsRaw = action.get("fields");
        if (fieldsRaw instanceof Map<?, ?> fieldsMap) {
            for (Map.Entry<?, ?> entry : fieldsMap.entrySet()) {
                fields.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        } else if (action.get("value") != null) {
            fields.put("value", action.get("value"));
        }
        if (fields.isEmpty()) {
            throw new IllegalArgumentException("write_point requires fields or value");
        }
        DataSchema.Builder schemaBuilder = DataSchema.builder("scheduleWrite");
        Map<String, Object> row = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            schemaBuilder.field(entry.getKey(), FieldType.STRING);
            row.put(entry.getKey(), entry.getValue() == null ? "" : String.valueOf(entry.getValue()));
        }
        if (VariableAclRequestContext.isMemberEnforced() && objectAccessService != null) {
            ObjectAccessService accessService = objectAccessService.getIfAvailable();
            if (accessService != null) {
                accessService.requireWrite(objectPath, VariableAclRequestContext.requireAuthentication());
            }
        }
        driverRuntimeService.writePoint(objectPath, pointId, DataRecord.single(schemaBuilder.build(), row));
    }

    static String exceptionText(Throwable failure) {
        String type = failure.getClass().getSimpleName();
        String message = failure.getMessage();
        if (message == null || message.isBlank()) {
            return type;
        }
        return type + ": " + message;
    }

    private static Instant toInstant(Object value) {
        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant();
        }
        return null;
    }

    public int countSchedules() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM platform_schedules",
                Integer.class
        );
        return count != null ? count : 0;
    }

    public int countEnabledSchedules() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM platform_schedules WHERE enabled = ?",
                Integer.class,
                true
        );
        return count != null ? count : 0;
    }

    public record PlatformSchedule(
            String scheduleId,
            String appId,
            boolean enabled,
            long intervalMs,
            String actionType,
            String actionJson,
            String owner
    ) {
        public PlatformSchedule(
                String scheduleId,
                String appId,
                boolean enabled,
                long intervalMs,
                String actionType,
                String actionJson
        ) {
            this(scheduleId, appId, enabled, intervalMs, actionType, actionJson, null);
        }
    }
}
