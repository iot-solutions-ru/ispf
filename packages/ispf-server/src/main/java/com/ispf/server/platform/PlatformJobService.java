package com.ispf.server.platform;

import com.ispf.server.config.ClusterProperties;
import com.ispf.server.config.NatsProperties;
import com.ispf.server.relational.RelationalDialect;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC-backed distributed job queue (ADR-0031).
 */
@Service
public class PlatformJobService {

    public static final String TYPE_REPORT_RUN = "report_run";
    public static final String TYPE_SIM_RUN = "sim_run";
    public static final String TYPE_SIM_EXPERIMENT = "sim_experiment";

    public enum JobStatus {
        QUEUED,
        RUNNING,
        COMPLETED,
        FAILED,
        CANCELLED
    }

    // The scheduler binds the claim for synchronous, nested executor writes.
    private static final ScopedValue<ClaimedJob> ACTIVE = ScopedValue.newInstance();

    static void runAsAttempt(ClaimedJob job, Runnable work) {
        ScopedValue.where(ACTIVE, job).run(work);
    }

    private static String attemptId(UUID jobId) {
        if (!ACTIVE.isBound() || !ACTIVE.get().jobId().equals(jobId)) {
            throw new IllegalStateException("Missing platform job attempt for " + jobId);
        }
        return ACTIVE.get().attemptId();
    }

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final ClusterProperties clusterProperties;
    private final RelationalDialect relationalDialect;
    private final String instanceId;

    public PlatformJobService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            ClusterProperties clusterProperties,
            NatsProperties natsProperties,
            RelationalDialect relationalDialect
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.clusterProperties = clusterProperties;
        this.relationalDialect = relationalDialect;
        this.instanceId = natsProperties.replicaId();
    }

    @Transactional
    public UUID submitReportRun(String reportPath, Map<String, Object> parameters, String createdBy) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("path", reportPath);
        payload.put("parameters", parameters == null ? Map.of() : parameters);
        return submit(TYPE_REPORT_RUN, payload, createdBy);
    }

    @Transactional
    public UUID submit(String jobType, Map<String, Object> payload, String createdBy) {
        return submitWithId(UUID.randomUUID(), jobType, payload, createdBy);
    }

    /** The job primary key arbitrates concurrent submissions of the same scheduled occurrence. */
    @Transactional
    public UUID submitWithId(UUID jobId, String jobType, Map<String, Object> payload, String createdBy) {
        Instant now = Instant.now();
        jdbcTemplate.update(
                """
                        INSERT INTO platform_jobs
                            (job_id, job_type, status, priority, payload, created_at, created_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """,
                jobId,
                jobType,
                JobStatus.QUEUED.name(),
                0,
                writeJson(payload),
                Timestamp.from(now),
                createdBy
        );
        return jobId;
    }

    public Optional<JobView> getJob(UUID jobId) {
        List<JobView> rows = jdbcTemplate.query(
                """
                        SELECT job_id, job_type, status, payload, result, error_message,
                               holder_id, created_at, started_at, completed_at, created_by,
                               progress_pct, progress_message, cancel_requested
                        FROM platform_jobs
                        WHERE job_id = ?
                        """,
                (rs, rowNum) -> mapRow(rs),
                jobId
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public int recoverExpiredRunningJobs() {
        Instant now = Instant.now();
        return jdbcTemplate.update(
                """
                        UPDATE platform_jobs
                        SET status = ?, holder_id = NULL, attempt_id = NULL, expires_at = NULL,
                            started_at = NULL, error_message = NULL
                        WHERE status = ? AND expires_at IS NOT NULL AND expires_at <= ?
                        """,
                JobStatus.QUEUED.name(),
                JobStatus.RUNNING.name(),
                Timestamp.from(now)
        );
    }

    @Transactional
    public Optional<ClaimedJob> claimNextJob() {
        Instant now = Instant.now();
        Duration runningTtl = Duration.ofSeconds(clusterProperties.jobRunningTtlSeconds());
        Instant expiresAt = now.plus(runningTtl);

        List<UUID> candidates = jdbcTemplate.query(
                relationalDialect.queuedPlatformJobSelectSql(),
                select -> {
                    // Oracle's claim has no row limit, and SKIP LOCKED locks each row it fetches.
                    select.setMaxRows(1);
                    select.setFetchSize(1);
                    select.setString(1, JobStatus.QUEUED.name());
                },
                (rs, rowNum) -> jobId(rs)
        );
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        UUID jobId = candidates.getFirst();
        String attempt = UUID.randomUUID().toString();
        int updated = jdbcTemplate.update(
                """
                        UPDATE platform_jobs
                        SET status = ?, holder_id = ?, started_at = ?, expires_at = ?, attempt_id = ?,
                            progress_pct = 0, progress_message = NULL
                        WHERE job_id = ? AND status = ?
                        """,
                JobStatus.RUNNING.name(),
                instanceId,
                Timestamp.from(now),
                Timestamp.from(expiresAt),
                attempt,
                jobId,
                JobStatus.QUEUED.name()
        );
        if (updated == 0) {
            return Optional.empty();
        }
        return getJob(jobId).map(job -> new ClaimedJob(
                job.jobId(),
                job.jobType(),
                readJsonMap(job.payload()),
                attempt
        ));
    }

    @Transactional
    public boolean completeJob(ClaimedJob claim, Map<String, Object> result) {
        Instant now = Instant.now();
        return jdbcTemplate.update(
                """
                        UPDATE platform_jobs
                        SET status = ?, result = ?, error_message = NULL, progress_pct = 100,
                            completed_at = ?, expires_at = NULL
                        WHERE job_id = ? AND holder_id = ? AND status = ?
                          AND attempt_id = ? AND expires_at > ?
                        """,
                JobStatus.COMPLETED.name(),
                writeJson(result),
                Timestamp.from(now),
                claim.jobId(),
                instanceId,
                JobStatus.RUNNING.name(), claim.attemptId(), Timestamp.from(now)
        ) == 1;
    }

    @Transactional
    public boolean failJob(ClaimedJob claim, String errorMessage) {
        Instant now = Instant.now();
        String message = truncate(errorMessage, 4000);
        return jdbcTemplate.update(
                """
                        UPDATE platform_jobs
                        SET status = ?, error_message = ?, completed_at = ?, expires_at = NULL
                        WHERE job_id = ? AND holder_id = ? AND status = ?
                          AND attempt_id = ? AND expires_at > ?
                        """,
                JobStatus.FAILED.name(),
                message,
                Timestamp.from(now),
                claim.jobId(),
                instanceId,
                JobStatus.RUNNING.name(), claim.attemptId(), Timestamp.from(now)
        ) == 1;
    }

    public String instanceId() {
        return instanceId;
    }

    /** Stop report delivery even if the underlying database call is already in flight. */
    @Transactional
    public boolean cancelReport(UUID jobId, String canonicalPath, String requester) {
        if (requester == null || requester.isBlank()) return false;
        JobView job = getJob(jobId).orElse(null);
        if (job == null || !TYPE_REPORT_RUN.equals(job.jobType()) || !requester.equals(job.createdBy())
                || !canonicalPath.equals(readPayloadMap(job).get("path"))) return false;
        return jdbcTemplate.update("""
                UPDATE platform_jobs SET status = ?, cancel_requested = %s,
                    progress_message = 'cancelled', completed_at = ?, expires_at = NULL
                WHERE job_id = ? AND job_type = ? AND created_by = ? AND status IN (?, ?)
                """.formatted(relationalDialect.booleanLiteral(true)), JobStatus.CANCELLED.name(),
                Timestamp.from(Instant.now()), jobId, TYPE_REPORT_RUN, requester,
                JobStatus.QUEUED.name(), JobStatus.RUNNING.name()) == 1;
    }

    /** Cooperative cancel for long-running jobs (ISPF Sim). */
    @Transactional
    public boolean requestCancel(UUID jobId) {
        int updated = jdbcTemplate.update(
                """
                        UPDATE platform_jobs
                        SET cancel_requested = %s,
                            progress_message = COALESCE(progress_message, 'cancel requested')
                        WHERE job_id = ? AND status IN (?, ?)
                        """.formatted(relationalDialect.booleanLiteral(true)),
                jobId,
                JobStatus.QUEUED.name(),
                JobStatus.RUNNING.name()
        );
        return updated > 0;
    }

    /** Hold the job row until the surrounding run transaction commits. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public boolean lockOwnedRun(UUID jobId, boolean cancellationRequested) {
        return jdbcTemplate.update("""
                UPDATE platform_jobs SET progress_pct = COALESCE(progress_pct, 0)
                WHERE job_id = ? AND holder_id = ? AND status = ? AND cancel_requested = %s
                  AND attempt_id = ? AND expires_at > ?
                """.formatted(relationalDialect.booleanLiteral(cancellationRequested)),
                jobId, instanceId, JobStatus.RUNNING.name(), attemptId(jobId), Timestamp.from(Instant.now())) == 1;
    }

    /** Hold the attempt row only for the short domain write, never during computation. */
    @Transactional
    public int writeOwned(UUID jobId, java.util.function.IntSupplier write) {
        int owned = jdbcTemplate.update("""
                UPDATE platform_jobs SET progress_pct = COALESCE(progress_pct, 0)
                WHERE job_id = ? AND holder_id = ? AND status = ? AND attempt_id = ? AND expires_at > ?
                """, jobId, instanceId, JobStatus.RUNNING.name(), attemptId(jobId), Timestamp.from(Instant.now()));
        if (owned != 1) throw new IllegalStateException("Lost platform job attempt for " + jobId);
        return write.getAsInt();
    }

    public boolean isCancelRequested(UUID jobId) {
        List<Boolean> rows = jdbcTemplate.query(
                "SELECT cancel_requested FROM platform_jobs WHERE job_id = ?",
                (rs, rowNum) -> rs.getBoolean(1),
                jobId
        );
        return !rows.isEmpty() && Boolean.TRUE.equals(rows.getFirst());
    }

    @Transactional
    public void updateProgress(UUID jobId, double progressPct, String message) {
        jdbcTemplate.update(
                """
                        UPDATE platform_jobs
                        SET progress_pct = ?, progress_message = ?
                        WHERE job_id = ? AND status = ? AND holder_id = ? AND attempt_id = ? AND expires_at > ?
                        """,
                progressPct,
                truncate(message, 500),
                jobId,
                JobStatus.RUNNING.name(),
                instanceId, attemptId(jobId), Timestamp.from(Instant.now())
        );
    }

    /** Refresh RUNNING reclaim lease (default TTL 1800s is too short for long sim horizons). */
    @Transactional
    public boolean heartbeat(ClaimedJob claim) {
        Instant now = Instant.now();
        Duration runningTtl = Duration.ofSeconds(clusterProperties.jobRunningTtlSeconds());
        return jdbcTemplate.update(
                """
                        UPDATE platform_jobs
                        SET expires_at = ?
                        WHERE job_id = ? AND status = ? AND holder_id = ? AND attempt_id = ? AND expires_at > ?
                        """,
                Timestamp.from(now.plus(runningTtl)),
                claim.jobId(),
                JobStatus.RUNNING.name(),
                instanceId, claim.attemptId(), Timestamp.from(now)
        ) == 1;
    }

    @Transactional
    public void cancelJob(UUID jobId, String message) {
        Instant now = Instant.now();
        jdbcTemplate.update(
                """
                        UPDATE platform_jobs
                        SET status = ?, error_message = ?, completed_at = ?, expires_at = NULL,
                            cancel_requested = %s
                        WHERE job_id = ? AND status = ? AND holder_id = ? AND attempt_id = ? AND expires_at > ?
                        """.formatted(relationalDialect.booleanLiteral(true)),
                JobStatus.CANCELLED.name(),
                truncate(message != null ? message : "cancelled", 4000),
                Timestamp.from(now),
                jobId,
                JobStatus.RUNNING.name(), instanceId, attemptId(jobId), Timestamp.from(now)
        );
    }


    public List<JobView> listRunningByHolder(String holderId) {
        return jdbcTemplate.query(
                """
                        SELECT job_id, job_type, status, payload, result, error_message,
                               holder_id, created_at, started_at, completed_at, created_by,
                               progress_pct, progress_message, cancel_requested
                        FROM platform_jobs
                        WHERE status = ? AND holder_id = ?
                        ORDER BY %s, created_at
                        """.formatted(relationalDialect.orderByNullsLast("started_at")),
                (rs, rowNum) -> mapRow(rs),
                JobStatus.RUNNING.name(),
                holderId
        );
    }

    public Map<String, Object> readPayloadMap(JobView job) {
        return readJsonMap(job.payload());
    }

    /**
     * {@code getObject} is a {@link UUID} only on PG/H2; MySQL {@code CHAR(36)}, Oracle
     * {@code VARCHAR2(36)} and MSSQL {@code UNIQUEIDENTIFIER} come back as strings.
     */
    private static UUID jobId(java.sql.ResultSet rs) throws java.sql.SQLException {
        return UUID.fromString(rs.getString("job_id"));
    }

    private JobView mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new JobView(
                jobId(rs),
                rs.getString("job_type"),
                rs.getString("status"),
                rs.getString("payload"),
                rs.getString("result"),
                rs.getString("error_message"),
                rs.getString("holder_id"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("started_at") != null ? rs.getTimestamp("started_at").toInstant() : null,
                rs.getTimestamp("completed_at") != null ? rs.getTimestamp("completed_at").toInstant() : null,
                rs.getString("created_by"),
                rs.getDouble("progress_pct"), rs.getString("progress_message"), rs.getBoolean("cancel_requested")
        );
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize job JSON", ex);
        }
    }

    private Map<String, Object> readJsonMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse job payload JSON", ex);
        }
    }

    private static String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        if (value.length() <= maxLen) {
            return value;
        }
        return value.substring(0, maxLen);
    }

    public record JobView(
            UUID jobId,
            String jobType,
            String status,
            String payload,
            String result,
            String errorMessage,
            String holderId,
            Instant createdAt,
            Instant startedAt,
            Instant completedAt,
            String createdBy,
            double progressPct,
            String progressMessage,
            boolean cancelRequested
    ) {
        public Map<String, Object> toApiMap(ObjectMapper objectMapper) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("jobId", jobId.toString());
            map.put("jobType", jobType);
            map.put("status", status);
            map.put("holderId", holderId);
            map.put("progressPct", progressPct);
            map.put("cancelRequested", cancelRequested);
            if (progressMessage != null) map.put("progressMessage", progressMessage);
            map.put("createdAt", createdAt.toString());
            if (startedAt != null) {
                map.put("startedAt", startedAt.toString());
            }
            if (completedAt != null) {
                map.put("completedAt", completedAt.toString());
            }
            if (createdBy != null) {
                map.put("createdBy", createdBy);
            }
            if (errorMessage != null) {
                map.put("errorMessage", errorMessage);
            }
            if (result != null && !result.isBlank()) {
                try {
                    map.put("result", objectMapper.readValue(result, new TypeReference<Map<String, Object>>() {
                    }));
                } catch (Exception ex) {
                    map.put("resultRaw", result);
                }
            }
            return map;
        }
    }

    public record ClaimedJob(UUID jobId, String jobType, Map<String, Object> payload, String attemptId) {
        public ClaimedJob(UUID jobId, String jobType, Map<String, Object> payload) {
            this(jobId, jobType, payload, UUID.randomUUID().toString());
        }
    }
}
