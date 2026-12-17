package com.ispf.server.sim;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.server.platform.PlatformJobService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.spi.PlatformJobExecutor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class SimExperimentDesignJobExecutor implements PlatformJobExecutor {

    private final SimExperimentDesignService designService;
    private final PlatformJobService jobService;

    public SimExperimentDesignJobExecutor(
            SimExperimentDesignService designService,
            PlatformJobService jobService
    ) {
        this.designService = designService;
        this.jobService = jobService;
    }

    @Override
    public boolean supports(String jobType) {
        return PlatformJobService.TYPE_SIM_EXPERIMENT.equals(jobType);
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

    public Map<String, Object> execute(PlatformJobService.ClaimedJob job) {
        return execute(new JobRequest(job.jobId(), job.jobType(), job.payload()));
    }

    private Map<String, Object> executeOwned(JobRequest job, String modelPath) {
        UUID experimentId = UUID.fromString(String.valueOf(job.payload().get("experimentId")));
        String design = String.valueOf(job.payload().getOrDefault("design", "monte_carlo"));
        Map<String, Double> params = SimExperimentService.toDoubleMap(job.payload().get("params"));
        AtomicBoolean cancel = job.cancellation();

        if (jobService.isCancelRequested(job.jobId())) {
            designService.markExperimentCancelled(experimentId, job.jobId());
            jobService.cancelJob(job.jobId(), "cancelled by request");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "CANCELLED");
            out.put("experimentId", experimentId.toString());
            return out;
        }

        jobService.updateProgress(job.jobId(), 1, "running");

        try {
            Map<String, Object> result = designService.executeDesignJob(
                    experimentId,
                    modelPath,
                    design,
                    params,
                    job.jobId(),
                    jobService,
                    cancel
            );
            String resultStatus = String.valueOf(result.get("status"));
            // Terminal success (or partial-but-written) — ignore late cancel so status is not overwritten.
            if ("COMPLETED".equals(resultStatus) || "TRUNCATED".equals(resultStatus)) {
                jobService.updateProgress(job.jobId(), 100, resultStatus.toLowerCase(Locale.ROOT));
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("status", resultStatus);
                out.put("experimentId", experimentId.toString());
                out.put("result", result);
                return out;
            }
            if (cancel.get()
                    || jobService.isCancelRequested(job.jobId())
                    || "CANCELLED".equals(resultStatus)) {
                designService.markExperimentCancelled(experimentId, job.jobId());
                jobService.cancelJob(job.jobId(), "cancelled by request");
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("status", "CANCELLED");
                out.put("experimentId", experimentId.toString());
                return out;
            }
            jobService.updateProgress(job.jobId(), 100, "completed");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "COMPLETED");
            out.put("experimentId", experimentId.toString());
            out.put("result", result);
            return out;
        } finally {
            cancel.set(true);
        }
    }
}