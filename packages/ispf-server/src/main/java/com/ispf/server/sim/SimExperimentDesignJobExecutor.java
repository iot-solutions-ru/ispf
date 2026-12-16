package com.ispf.server.sim;

import com.ispf.server.platform.PlatformJobService;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Component
public class SimExperimentDesignJobExecutor {

    private final SimExperimentDesignService designService;
    private final PlatformJobService jobService;

    public SimExperimentDesignJobExecutor(
            SimExperimentDesignService designService,
            PlatformJobService jobService
    ) {
        this.designService = designService;
        this.jobService = jobService;
    }

    public Map<String, Object> execute(PlatformJobService.ClaimedJob job) {
        String modelPath = String.valueOf(job.payload().get("modelPath"));
        UUID experimentId = UUID.fromString(String.valueOf(job.payload().get("experimentId")));
        String design = String.valueOf(job.payload().getOrDefault("design", "monte_carlo"));
        Map<String, Double> params = SimExperimentService.toDoubleMap(job.payload().get("params"));

        jobService.updateProgress(job.jobId(), 1, "running");
        jobService.heartbeat(job.jobId());

        Map<String, Object> result = designService.executeDesignJob(
                experimentId,
                modelPath,
                design,
                params,
                job.jobId(),
                jobService
        );
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "COMPLETED");
        out.put("experimentId", experimentId.toString());
        out.put("result", result);
        return out;
    }
}