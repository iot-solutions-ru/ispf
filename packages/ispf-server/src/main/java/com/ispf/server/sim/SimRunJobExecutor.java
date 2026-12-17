package com.ispf.server.sim;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.RunControl;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.server.platform.PlatformJobService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.spi.PlatformJobExecutor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class SimRunJobExecutor implements PlatformJobExecutor {

    private final SimExperimentService experimentService;
    private final SimModelService modelService;
    private final SimWriteBackService writeBackService;
    private final SimRunResultMirror resultMirror;
    private final SimRunEventPublisher eventPublisher;
    private final PlatformJobService jobService;
    private final SimRunSessionRegistry sessionRegistry;

    public SimRunJobExecutor(
            SimExperimentService experimentService,
            SimModelService modelService,
            SimWriteBackService writeBackService,
            SimRunResultMirror resultMirror,
            SimRunEventPublisher eventPublisher,
            PlatformJobService jobService,
            SimRunSessionRegistry sessionRegistry
    ) {
        this.experimentService = experimentService;
        this.modelService = modelService;
        this.writeBackService = writeBackService;
        this.resultMirror = resultMirror;
        this.eventPublisher = eventPublisher;
        this.jobService = jobService;
        this.sessionRegistry = sessionRegistry;
    }

    @Override
    public boolean supports(String jobType) {
        return PlatformJobService.TYPE_SIM_RUN.equals(jobType);
    }

    @Override
    public Map<String, Object> execute(JobRequest job) {
        String modelPath = String.valueOf(job.payload().get("modelPath"));
        if (modelPath == null || modelPath.isBlank() || "null".equals(modelPath)) {
            throw new IllegalArgumentException("Job payload missing modelPath");
        }
        return ObjectTreeTenantContext.callForOwnerPath(
                modelPath,
                () -> VariableAclRequestContext.callAsSystem(() -> executeOwned(job, modelPath))
        );
    }

    /** Retained for unit tests that pass {@link PlatformJobService.ClaimedJob}. */
    public Map<String, Object> execute(PlatformJobService.ClaimedJob job) {
        return execute(new JobRequest(job.jobId(), job.jobType(), job.payload()));
    }

    private Map<String, Object> executeOwned(JobRequest job, String modelPath) {
        UUID runId = UUID.fromString(String.valueOf(job.payload().get("runId")));
        long seed = ((Number) job.payload().getOrDefault("seed", 1L)).longValue();
        Map<String, Double> params = SimExperimentService.toDoubleMap(job.payload().get("params"));
        AtomicBoolean cancel = new AtomicBoolean(false);
        RunControl runControl = new RunControl();

        if (!experimentService.markRunRunning(runId, job.jobId())) {
            return terminalResult(job, modelPath, runId);
        }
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

        boolean committed = false;
        try {
            SimInputs inputs = experimentService.inputsForRun(runId, modelPath, params);
            var document = inputs.document();
            CompiledSimModel compiled = modelService.compileDocument(inputs.expandedDocument());
            Double horizonMinutes = optionalMinutes(job.payload().get("horizonMinutes"));
            Double timeOriginMinutes = optionalMinutes(job.payload().get("timeOriginMinutes"));
            SimResults results = compiled.run(
                    seed, inputs.params(), new LinkedHashMap<>(inputs.initState()), cancel, runControl,
                    horizonMinutes, timeOriginMinutes);
            if (cancel.get() || jobService.isCancelRequested(job.jobId())
                    || !experimentService.completeRun(runId, job.jobId(), results, null)) {
                return terminalResult(job, modelPath, runId);
            }
            committed = true;
            resultMirror.mirrorCompleted(modelPath, runId, results, document);
            SimWriteBackService.WriteBackReport writeBack;
            try {
                writeBack = writeBackService.apply(document, modelPath, runId, results);
                eventPublisher.publishCompleted(modelPath, runId, results);
            } catch (RuntimeException postEx) {
                // Run row + hub mirror already COMPLETED — do not flip mirror to FAILED.
                experimentService.publishHubProgress(
                        modelPath, 100, "completed (post-run side effects failed: " + postEx.getMessage() + ")");
                jobService.updateProgress(job.jobId(), 100, "completed");
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("status", "COMPLETED");
                out.put("runId", runId.toString());
                out.put("resultsHash", results.resultsHash());
                out.put("kpi", results.kpi());
                out.put("postRunWarning", postEx.getMessage());
                return out;
            }
            experimentService.publishHubProgress(modelPath, 100, "completed");
            jobService.updateProgress(job.jobId(), 100, "completed");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "COMPLETED");
            out.put("runId", runId.toString());
            out.put("resultsHash", results.resultsHash());
            out.put("kpi", results.kpi());
            out.put("writeBack", writeBack.toMap());
            return out;
        } catch (Exception ex) {
            if (committed) {
                return Map.of("runId", runId.toString(), "status", "COMPLETED",
                        "postRunWarning", ex.toString());
            }
            if (jobService.isCancelRequested(job.jobId())) {
                return terminalResult(job, modelPath, runId);
            }
            if (!experimentService.completeRun(runId, job.jobId(), null, ex.toString())) {
                return terminalResult(job, modelPath, runId);
            }
            resultMirror.mirrorFailed(modelPath, runId, ex.getMessage());
            eventPublisher.publishFailed(modelPath, runId, ex.getMessage());
            experimentService.publishHubProgress(modelPath, 0, "failed: " + ex.getMessage());
            throw ex;
        } finally {
            cancel.set(true);
            runControl.setPaused(false);
            sessionRegistry.unregister(runId);
            watchdog.interrupt();
        }
    }

    private static Double optionalMinutes(Object raw) {
        if (!(raw instanceof Number n)) {
            return null;
        }
        double value = n.doubleValue();
        if (!Double.isFinite(value) || value < 0) {
            return null;
        }
        return value;
    }

    private Map<String, Object> terminalResult(JobRequest job, String path, UUID id) {
        if (jobService.isCancelRequested(job.jobId())
                && experimentService.completeRun(id, job.jobId(), null, "cancelled")) {
            jobService.cancelJob(job.jobId(), "cancelled by request");
            resultMirror.mirrorCancelled(path, id);
            experimentService.publishHubProgress(path, 0, "cancelled");
            return Map.of("status", "CANCELLED", "runId", id.toString());
        }
        var run = experimentService.getRun(id);
        if ("CANCELLED".equals(run.get("status")) && run.get("completed_at") != null) {
            jobService.cancelJob(job.jobId(), "cancelled by request");
            return Map.of("status", "CANCELLED", "runId", id.toString());
        }
        if ("COMPLETED".equals(run.get("status"))) {
            return Map.of("status", "COMPLETED", "runId", id.toString(), "resultsHash", run.get("results_hash"));
        }
        throw new IllegalStateException("Run no longer owned or active: " + id);
    }
}
