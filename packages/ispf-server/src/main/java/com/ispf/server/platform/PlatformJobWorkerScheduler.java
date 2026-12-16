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
import java.util.UUID;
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
            var _ = executor.submit(() -> runJob(job));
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
        UUID jobId = job.jobId();
        try {
            Map<String, Object> result = execute(job);
            jobService.completeJob(jobId, result);
        } catch (Exception ex) {
            log.warn("Platform job {} ({}) failed: {}", jobId, job.jobType(), ex.getMessage());
            jobService.failJob(jobId, ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
        } finally {
            activeJobs.decrementAndGet();
        }
    }

    private Map<String, Object> execute(PlatformJobService.ClaimedJob job) {
        PlatformJobExecutor.JobRequest request = new PlatformJobExecutor.JobRequest(
                job.jobId(),
                job.jobType(),
                job.payload()
        );
        for (PlatformJobExecutor candidate : executors) {
            if (candidate.supports(job.jobType())) {
                return candidate.execute(request);
            }
        }
        throw new IllegalArgumentException("Unsupported job type: " + job.jobType());
    }
}
