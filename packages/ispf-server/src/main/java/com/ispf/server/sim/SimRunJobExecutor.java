package com.ispf.server.sim;

import com.ispf.plugin.sim.engine.RunControl;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.server.platform.PlatformJobService;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class SimRunJobExecutor {

    private final SimExperimentService experimentService;
    private final PlatformJobService jobService;
    private final SimRunSessionRegistry sessionRegistry;

    public SimRunJobExecutor(
            SimExperimentService experimentService,
            PlatformJobService jobService,
            SimRunSessionRegistry sessionRegistry
    ) {
        this.experimentService = experimentService;
        this.jobService = jobService;
        this.sessionRegistry = sessionRegistry;
    }

    public Map<String, Object> execute(PlatformJobService.ClaimedJob job) {
        String modelPath = String.valueOf(job.payload().get("modelPath"));
        UUID runId = UUID.fromString(String.valueOf(job.payload().get("runId")));
        long seed = ((Number) job.payload().getOrDefault("seed", 1L)).longValue();
        Map<String, Double> params = SimExperimentService.toDoubleMap(job.payload().get("params"));
        AtomicBoolean cancel = new AtomicBoolean(false);
        RunControl runControl = new RunControl();

        // Honour cancel requested before the engine starts (QUEUED → cancel without running).
        if (jobService.isCancelRequested(job.jobId())) {
            jobService.cancelJob(job.jobId(), "cancelled by request");
            experimentService.completeRun(runId, job.jobId(), null, "cancelled");
            experimentService.publishHubProgress(modelPath, 0, "cancelled");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "CANCELLED");
            out.put("runId", runId.toString());
            return out;
        }

        experimentService.markRunRunning(runId, job.jobId());
        experimentService.publishHubProgress(modelPath, 1, "running");
        jobService.updateProgress(job.jobId(), 1, "running");
        jobService.heartbeat(job.jobId());
        sessionRegistry.register(runId, runControl);

        Thread watchdog = new Thread(() -> {
            while (!cancel.get()) {
                try {
                    Thread.sleep(5_000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
                try {
                    if (jobService.isCancelRequested(job.jobId())) {
                        cancel.set(true);
                        runControl.setPaused(false);
                        return;
                    }
                    jobService.heartbeat(job.jobId());
                } catch (Exception ignored) {
                    // Do not kill the replication if heartbeat/cancel check fails transiently.
                }
            }
        }, "sim-job-watchdog-" + job.jobId());
        watchdog.setDaemon(true);
        watchdog.start();

        try {
            SimResults results = experimentService.runInline(modelPath, params, seed, cancel, runControl);
            if (cancel.get() || jobService.isCancelRequested(job.jobId())) {
                jobService.cancelJob(job.jobId(), "cancelled by request");
                experimentService.completeRun(runId, job.jobId(), null, "cancelled");
                experimentService.publishHubProgress(modelPath, 0, "cancelled");
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("status", "CANCELLED");
                out.put("runId", runId.toString());
                return out;
            }
            experimentService.completeRun(runId, job.jobId(), results, null);
            experimentService.publishHubProgress(modelPath, 100, "completed");
            jobService.updateProgress(job.jobId(), 100, "completed");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "COMPLETED");
            out.put("runId", runId.toString());
            out.put("resultsHash", results.resultsHash());
            out.put("kpi", results.kpi());
            return out;
        } catch (Exception ex) {
            experimentService.completeRun(runId, job.jobId(), null, ex.getMessage());
            experimentService.publishHubProgress(modelPath, 0, "failed: " + ex.getMessage());
            throw ex;
        } finally {
            cancel.set(true);
            runControl.setPaused(false);
            sessionRegistry.unregister(runId);
            watchdog.interrupt();
        }
    }
}
