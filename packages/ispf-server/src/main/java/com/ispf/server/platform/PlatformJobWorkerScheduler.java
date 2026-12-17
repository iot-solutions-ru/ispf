package com.ispf.server.platform;

import com.ispf.driver.ingress.ElasticWorkerScaler;
import com.ispf.server.config.ClusterProperties;
import com.ispf.server.spi.PlatformJobExecutor;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Polls {@link PlatformJobService} and executes jobs on worker-capable replicas (ADR-0031).
 * Job types are handled by {@link PlatformJobExecutor} beans (extension point).
 */
@Component
public class PlatformJobWorkerScheduler {

    private static final Logger log = LoggerFactory.getLogger(PlatformJobWorkerScheduler.class);

    private final ClusterProperties clusterProperties;
    private final PlatformJobService jobService;
    private final List<PlatformJobExecutor> executors;
    private final AtomicInteger activeJobs = new AtomicInteger();
    private final ExecutorService executor;
    private ElasticWorkerScaler scaler;

    public PlatformJobWorkerScheduler(
            ClusterProperties clusterProperties,
            PlatformJobService jobService,
            List<PlatformJobExecutor> executors
    ) {
        this.clusterProperties = clusterProperties;
        this.jobService = jobService;
        this.executors = List.copyOf(executors);
        this.executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "platform-job-worker");
            thread.setDaemon(true);
            return thread;
        });
    }

    @PostConstruct
    void initScaler() {
        if (clusterProperties.jobElasticEnabled()) {
            scaler = new ElasticWorkerScaler(
                    clusterProperties.resolvedJobMaxConcurrentMin(),
                    clusterProperties.resolvedJobMaxConcurrentMax(),
                    clusterProperties.jobElasticScaleUpThreshold(),
                    clusterProperties.jobElasticScaleDownSteps()
            );
        }
    }

    @Scheduled(fixedDelayString = "${ispf.cluster.job-poll-ms:2000}")
    public void poll() {
        if (!clusterProperties.isJobConsumerActive()) {
            return;
        }
        jobService.recoverExpiredRunningJobs();
        int max = resolvedMaxConcurrent();
        while (activeJobs.get() < max) {
            var claimed = jobService.claimNextJob();
            if (claimed.isEmpty()) {
                break;
            }
            activeJobs.incrementAndGet();
            PlatformJobService.ClaimedJob job = claimed.get();
            var _ = executor.submit(() -> PlatformJobService.runAsAttempt(job, () -> runJob(job)));
            if (clusterProperties.jobElasticEnabled() && activeJobs.get() >= clusterProperties.jobElasticScaleUpThreshold()) {
                max = resolvedMaxConcurrent();
            }
        }
    }

    private int resolvedMaxConcurrent() {
        if (!clusterProperties.jobElasticEnabled() || scaler == null) {
            return Math.max(1, clusterProperties.jobMaxConcurrent());
        }
        scaler.adjust(activeJobs.get());
        return scaler.targetWorkers();
    }

    private void runJob(PlatformJobService.ClaimedJob job) {
        AtomicBoolean cancellation = new AtomicBoolean();
        Thread monitor = null;
        try {
            try {
                if (!jobService.heartbeat(job)) return;
                if (jobService.isCancelRequested(job.jobId())) cancellation.set(true);
            } catch (RuntimeException unavailable) {
                // No work has started. Leave the claim for lease recovery instead of failing the task.
                log.warn("Cannot confirm startup lease for job {}", job.jobId(), unavailable);
                return;
            }
            monitor = Thread.ofVirtual().name("platform-job-lease-" + job.jobId())
                    .start(() -> renew(job, cancellation));
            var request = new PlatformJobExecutor.JobRequest(job.jobId(), job.jobType(), job.payload(), cancellation);
            Map<String, Object> result = execute(request);
            if (!jobService.completeJob(job, result)) {
                log.warn("Lost lease before completing job {} attempt {}", job.jobId(), job.attemptId());
            }
        } catch (java.util.concurrent.CancellationException cancelled) {
            jobService.cancelJob(job.jobId(), cancelled.getMessage());
        } catch (Exception ex) {
            log.warn("Platform job {} ({}) failed: {}", job.jobId(), job.jobType(), ex.getMessage());
            if (!jobService.failJob(job, ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName())) {
                log.warn("Lost lease before failing job {} attempt {}", job.jobId(), job.attemptId());
            }
        } finally {
            if (monitor != null) monitor.interrupt();
            activeJobs.decrementAndGet();
        }
    }

    private void renew(PlatformJobService.ClaimedJob job, AtomicBoolean cancellation) {
        long interval = Math.clamp(clusterProperties.jobRunningTtlSeconds() * 1000L / 3, 100L, 5000L);
        while (!Thread.currentThread().isInterrupted()) {
            try {
                Thread.sleep(interval);
                if (!jobService.heartbeat(job)) {
                    cancellation.set(true);
                    return;
                }
                if (!cancellation.get() && jobService.isCancelRequested(job.jobId())) cancellation.set(true);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException failure) {
                log.warn("Could not renew platform job {}: {}", job.jobId(), failure.getMessage());
            }
        }
    }

    private Map<String, Object> execute(PlatformJobExecutor.JobRequest request) {
        for (PlatformJobExecutor candidate : executors) {
            if (candidate.supports(request.jobType())) {
                return candidate.execute(request);
            }
        }
        throw new IllegalArgumentException("Unsupported job type: " + request.jobType());
    }
}
