package com.ispf.server.sim;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.RunControl;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.plugin.sim.twin.SimPopulationExpander;
import com.ispf.server.platform.PlatformJobService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.spi.PlatformJobExecutor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class SimRunJobExecutor implements PlatformJobExecutor {

    private final SimExperimentService experimentService;
    private final SimModelService modelService;
    private final SimTwinBindingService bindingService;
    private final SimWriteBackService writeBackService;
    private final SimRunResultMirror resultMirror;
    private final SimRunEventPublisher eventPublisher;
    private final PlatformJobService jobService;
    private final SimRunSessionRegistry sessionRegistry;

    public SimRunJobExecutor(
            SimExperimentService experimentService,
            SimModelService modelService,
            SimTwinBindingService bindingService,
            SimWriteBackService writeBackService,
            SimRunResultMirror resultMirror,
            SimRunEventPublisher eventPublisher,
            PlatformJobService jobService,
            SimRunSessionRegistry sessionRegistry
    ) {
        this.experimentService = experimentService;
        this.modelService = modelService;
        this.bindingService = bindingService;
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

        // Honour cancel requested before the engine starts (QUEUED → cancel without running).
        if (jobService.isCancelRequested(job.jobId())) {
            jobService.cancelJob(job.jobId(), "cancelled by request");
            experimentService.completeRun(runId, job.jobId(), null, "cancelled");
            resultMirror.mirrorCancelled(modelPath, runId);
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
            Map<String, Object> document = modelService.getModelDocument(modelPath);
            SimTwinBindingService.ResolvedBindings resolved = bindingService.resolveBindings(document, modelPath);
            Map<String, Double> effectiveParams = new LinkedHashMap<>(resolved.params());
            if (params != null) {
                effectiveParams.putAll(params);
            }
            List<SimPopulationExpander.MatchedUnit> units = bindingService.resolvePopulationUnits(document, modelPath);
            Map<String, Object> expandedDoc = SimPopulationExpander.expand(document, units);
            Map<String, Object> snapshot = new LinkedHashMap<>();
            snapshot.put("capturedAt", java.time.Instant.now().toString());
            snapshot.put("adapterId", TreeLiveStateAdapter.ID);
            snapshot.put("modelPath", modelPath);
            snapshot.put("params", effectiveParams);
            snapshot.put("initState", resolved.initState());
            snapshot.put("bindingWarnings", resolved.warnings());
            snapshot.put("matchedUnitCount", units.size());
            snapshot.put("units", units.stream().map(u -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("objectPath", u.objectPath());
                row.put("objectType", u.objectType());
                row.put("templateId", u.templateId());
                row.put("attrs", u.attrs());
                return row;
            }).toList());
            experimentService.persistInputSnapshot(runId, snapshot);

            CompiledSimModel compiled = modelService.compileDocument(expandedDoc);
            Map<String, Object> initState = new LinkedHashMap<>(resolved.initState());
            SimResults results = compiled.run(seed, effectiveParams, initState, cancel, runControl);
            if (cancel.get() || jobService.isCancelRequested(job.jobId())) {
                jobService.cancelJob(job.jobId(), "cancelled by request");
                experimentService.completeRun(runId, job.jobId(), null, "cancelled");
                resultMirror.mirrorCancelled(modelPath, runId);
                experimentService.publishHubProgress(modelPath, 0, "cancelled");
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("status", "CANCELLED");
                out.put("runId", runId.toString());
                return out;
            }
            experimentService.completeRun(runId, job.jobId(), results, null);
            resultMirror.mirrorCompleted(modelPath, runId, results);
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
            experimentService.completeRun(runId, job.jobId(), null, ex.getMessage());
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
}
