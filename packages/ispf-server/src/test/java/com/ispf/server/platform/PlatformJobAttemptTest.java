package com.ispf.server.platform;

import com.ispf.server.config.ClusterProperties;
import com.ispf.server.config.NatsProperties;
import com.ispf.server.relational.H2Dialect;
import com.ispf.server.spi.PlatformJobExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlatformJobAttemptTest {
    private final JdbcTemplate db = new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1"));
    private final ClusterProperties cluster = mock(ClusterProperties.class);
    private PlatformJobService jobs;

    @BeforeEach
    void init() {
        db.execute("""
                CREATE TABLE platform_jobs (
                    job_id UUID PRIMARY KEY, job_type VARCHAR, status VARCHAR, priority INT,
                    payload VARCHAR, result VARCHAR, error_message VARCHAR, holder_id VARCHAR,
                    attempt_id VARCHAR(36), expires_at TIMESTAMP, created_at TIMESTAMP,
                    started_at TIMESTAMP, completed_at TIMESTAMP, created_by VARCHAR,
                    progress_pct DOUBLE PRECISION, progress_message VARCHAR,
                    cancel_requested BOOLEAN NOT NULL DEFAULT FALSE)
                """);
        var node = mock(NatsProperties.class);
        when(node.replicaId()).thenReturn("node-A");
        when(cluster.jobRunningTtlSeconds()).thenReturn(30);
        when(cluster.isJobConsumerActive()).thenReturn(true);
        when(cluster.jobMaxConcurrent()).thenReturn(1);
        jobs = new PlatformJobService(db, new ObjectMapper(), cluster, node, new H2Dialect());
    }

    @Test
    void sameReplicaCannotResurrectOrMutateAnExpiredAttempt() {
        UUID id = jobs.submit("sim_run", Map.of(), "tester");
        var old = jobs.claimNextJob().orElseThrow();
        db.update("UPDATE platform_jobs SET expires_at = ?", Timestamp.from(Instant.EPOCH));
        assertThat(jobs.heartbeat(old)).isFalse();
        assertThat(jobs.completeJob(old, Map.of())).isFalse();
        assertThat(jobs.recoverExpiredRunningJobs()).isOne();
        var next = jobs.claimNextJob().orElseThrow();
        assertThat(next.jobId()).isEqualTo(id);
        assertThat(next.attemptId()).isNotEqualTo(old.attemptId());
        assertThat(jobs.heartbeat(old)).isFalse();
        assertThat(jobs.failJob(old, "late failure")).isFalse();
        assertThat(jobs.completeJob(old, Map.of("late", true))).isFalse();
        var touched = new AtomicBoolean();
        PlatformJobService.runAsAttempt(old, () -> {
            assertThat(jobs.lockOwnedRun(id, false)).isFalse();
            jobs.updateProgress(id, 99, "late progress");
            jobs.cancelJob(id, "late cancellation");
            assertThatThrownBy(() -> jobs.writeOwned(id, () -> {
                touched.set(true);
                return 1;
            })).isInstanceOf(IllegalStateException.class);
        });
        assertThat(touched).isFalse();
        assertThat(db.queryForObject("SELECT progress_pct FROM platform_jobs", Double.class)).isZero();
        assertThat(jobs.isCancelRequested(id)).isFalse();
        assertThat(jobs.heartbeat(next)).isTrue();
        PlatformJobService.runAsAttempt(next, () -> {
            assertThat(jobs.lockOwnedRun(id, false)).isTrue();
            assertThat(jobs.writeOwned(id, () -> 1)).isOne();
        });
        assertThat(jobs.completeJob(next, Map.of("winner", true))).isTrue();
        assertThat(jobs.getJob(id).orElseThrow().result()).contains("winner");
        assertThat(jobs.failJob(next, "late")).isFalse();
    }

    @Test
    void reportCancellationIsScopedAndDoesNotAllowLateResults() {
        String path = "root.reports.shift";
        var first = jobs.submitReportRun(path, Map.of(), "operator");
        assertThat(jobs.cancelReport(first, path, "other")).isFalse();
        assertThat(jobs.cancelReport(first, "root.reports.other", "operator")).isFalse();
        assertThat(jobs.cancelReport(first, path, "operator")).isTrue();
        assertThat(jobs.claimNextJob()).isEmpty();
        var second = jobs.submitReportRun(path, Map.of(), "operator");
        var claim = jobs.claimNextJob().orElseThrow();
        assertThat(jobs.cancelReport(second, path, "operator")).isTrue();
        assertThat(jobs.completeJob(claim, Map.of("late", true))).isFalse();
        assertThat(jobs.cancelReport(second, path, "operator")).isFalse();
        assertThat(jobs.getJob(second).orElseThrow().status()).isEqualTo("CANCELLED");
        assertThat(jobs.getJob(second).orElseThrow().result()).isNull();
    }

    @Test
    void schedulerRenewsLongJobAndSignalsCancellation() throws Exception {
        when(cluster.jobRunningTtlSeconds()).thenReturn(2);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch stopped = new CountDownLatch(1);
        UUID id = jobs.submit("long-test", Map.of(), "tester");
        var worker = new PlatformJobExecutor() {
            @Override
            public boolean supports(String type) { return "long-test".equals(type); }

            @Override
            public Map<String, Object> execute(JobRequest request) {
                started.countDown();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (!request.cancellation().get() && System.nanoTime() < deadline) {
                    java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
                }
                jobs.cancelJob(id, "requested");
                stopped.countDown();
                return Map.of();
            }
        };
        var scheduler = new PlatformJobWorkerScheduler(cluster, jobs, List.of(worker));
        scheduler.poll();
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        Timestamp initial = expiry();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!expiry().after(initial) && System.nanoTime() < deadline) Thread.sleep(20);
        assertThat(expiry()).isAfter(initial);
        assertThat(jobs.requestCancel(id)).isTrue();
        assertThat(stopped.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(jobs.getJob(id).orElseThrow().status()).isEqualTo("CANCELLED");
    }

    private Timestamp expiry() {
        return db.queryForObject("SELECT expires_at FROM platform_jobs", Timestamp.class);
    }
}
