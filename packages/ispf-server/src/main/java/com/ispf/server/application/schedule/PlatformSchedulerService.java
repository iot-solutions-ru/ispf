package com.ispf.server.application.schedule;

import tools.jackson.databind.ObjectMapper;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.server.api.dto.DataRecordPayloadRequest;
import com.ispf.server.config.ClusterProperties;
import com.ispf.server.driver.DriverRuntimeService;
import com.ispf.server.function.FunctionInvocationScope;
import com.ispf.server.function.FunctionService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.schedule.ScheduleDueChecker;
import com.ispf.server.schedule.ScheduleObjectService;
import com.ispf.server.platform.PlatformLeaderLockService;
import com.ispf.server.tenant.TenantOwnedRows;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    /**
     * Rows belong to the tenant of the caller's scope ({@code tenant_id}, {@code NULL} = platform). An existing
     * {@code schedule_id} owned by someone the caller cannot see is refused; an update keeps the row's owner.
     */
    public void upsert(PlatformSchedule schedule) {
        List<Map<String, Object>> existing = jdbcTemplate.queryForList(
                "SELECT tenant_id FROM platform_schedules WHERE schedule_id = ?",
                schedule.scheduleId()
        );
        if (!existing.isEmpty()) {
            Object owner = existing.get(0).get("tenant_id");
            if (!TenantOwnedRows.isVisible(owner != null ? String.valueOf(owner) : null)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "scheduleId is already in use");
            }
            jdbcTemplate.update("""
                    UPDATE platform_schedules
                    SET app_id = ?, enabled = ?, interval_ms = ?, action_type = ?, action_json = ?
                    WHERE schedule_id = ?
                    """,
                    schedule.appId(),
                    schedule.enabled(),
                    schedule.intervalMs(),
                    schedule.actionType(),
                    schedule.actionJson(),
                    schedule.scheduleId()
            );
            return;
        }
        jdbcTemplate.update("""
                INSERT INTO platform_schedules (
                    schedule_id, app_id, enabled, interval_ms, action_type, action_json, created_at, tenant_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                schedule.scheduleId(),
                schedule.appId(),
                schedule.enabled(),
                schedule.intervalMs(),
                schedule.actionType(),
                schedule.actionJson(),
                Timestamp.from(Instant.now()),
                TenantOwnedRows.ownerTenantId()
        );
    }

    public List<Map<String, Object>> list() {
        TenantOwnedRows.Filter owner = TenantOwnedRows.filter("tenant_id");
        return jdbcTemplate.queryForList("""
                SELECT schedule_id, app_id, enabled, interval_ms, action_type, action_json,
                       last_tick_at, last_error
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
        tickTreeSchedules();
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
                    executeAction(schedule.actionType(), schedule.actionJson(), schedule.path(), now);
                    scheduleObjectService.recordTick(schedule.path(), now, null);
                } catch (Exception ex) {
                    log.warn("Platform tree schedule {} failed: {}", schedule.path(), ex.getMessage());
                    scheduleObjectService.recordError(schedule.path(), ex.getMessage());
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
            Object ownerValue = schedule.get("tenant_id");
            String owner = ownerValue != null ? String.valueOf(ownerValue) : null;
            try {
                // A tenant row acts with that tenant's own rights: tenant scope, no system trust.
                TenantOwnedRows.runAsOwner(owner, () -> runLegacyAction(schedule, scheduleId, owner == null, now));
            } catch (RuntimeException ex) {
                recordLegacyError(scheduleId, ex);
            }
        }
    }

    private void runLegacyAction(Map<String, Object> schedule, String scheduleId, boolean systemTrusted, Instant now) {
        try {
            executeAction(
                    String.valueOf(schedule.get("action_type")),
                    String.valueOf(schedule.get("action_json")),
                    scheduleId,
                    now,
                    systemTrusted
            );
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

    private void executeAction(String actionType, String actionJson, String scheduleRef, Instant tickAt)
            throws Exception {
        executeAction(actionType, actionJson, scheduleRef, tickAt, true);
    }

    private void executeAction(
            String actionType,
            String actionJson,
            String scheduleRef,
            Instant tickAt,
            boolean systemTrusted
    ) throws Exception {
        if (ScheduleObjectService.ACTION_INVOKE_FUNCTION.equals(actionType)) {
            executeInvokeFunction(actionJson, scheduleRef, tickAt, systemTrusted);
            return;
        }
        if (ScheduleObjectService.ACTION_WRITE_POINT.equals(actionType)) {
            executeWritePoint(actionJson);
        }
    }

    private void executeInvokeFunction(String actionJson, String scheduleRef, Instant tickAt, boolean systemTrusted)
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
        if (systemTrusted) {
            FunctionInvocationScope.runSystemTrusted(() ->
                    functionService.invoke(objectPath, functionName, payload));
        } else {
            functionService.invoke(objectPath, functionName, payload);
        }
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
        driverRuntimeService.writePoint(objectPath, pointId, DataRecord.single(schemaBuilder.build(), row));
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
            String actionJson
    ) {
    }
}
