package com.ispf.server.sim;

import com.ispf.server.platform.PlatformJobService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SimExperimentDesignJobExecutorTest {

    @Mock
    SimExperimentDesignService designService;

    @Mock
    PlatformJobService jobService;

    @Test
    void lateCancelDoesNotOverwriteCompletedExperiment() {
        UUID jobId = UUID.randomUUID();
        UUID experimentId = UUID.randomUUID();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("modelPath", "root.platform.sim.models.demo");
        payload.put("experimentId", experimentId.toString());
        payload.put("design", "monte_carlo");
        payload.put("params", Map.of());

        Map<String, Object> completed = new LinkedHashMap<>();
        completed.put("status", "COMPLETED");
        completed.put("design", "monte_carlo");

        when(jobService.isCancelRequested(jobId)).thenReturn(false, true);
        when(designService.executeDesignJob(
                eq(experimentId),
                eq("root.platform.sim.models.demo"),
                eq("monte_carlo"),
                any(),
                eq(jobId),
                eq(jobService),
                any(AtomicBoolean.class)
        )).thenReturn(completed);

        SimExperimentDesignJobExecutor executor = new SimExperimentDesignJobExecutor(designService, jobService);
        Map<String, Object> out = executor.execute(new PlatformJobService.ClaimedJob(jobId, "sim_experiment", payload));

        assertThat(out.get("status")).isEqualTo("COMPLETED");
        verify(designService, never()).markExperimentCancelled(any(), any());
        verify(jobService, never()).cancelJob(any(), any());
        verify(jobService).updateProgress(jobId, 100, "completed");
    }

    @Test
    void cancelledResultMarksExperimentCancelled() {
        UUID jobId = UUID.randomUUID();
        UUID experimentId = UUID.randomUUID();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("modelPath", "root.platform.sim.models.demo");
        payload.put("experimentId", experimentId.toString());
        payload.put("design", "monte_carlo");
        payload.put("params", Map.of());

        Map<String, Object> cancelled = new LinkedHashMap<>();
        cancelled.put("status", "CANCELLED");

        when(jobService.isCancelRequested(jobId)).thenReturn(false);
        when(designService.executeDesignJob(
                eq(experimentId),
                eq("root.platform.sim.models.demo"),
                eq("monte_carlo"),
                any(),
                eq(jobId),
                eq(jobService),
                any(AtomicBoolean.class)
        )).thenReturn(cancelled);

        SimExperimentDesignJobExecutor executor = new SimExperimentDesignJobExecutor(designService, jobService);
        Map<String, Object> out = executor.execute(new PlatformJobService.ClaimedJob(jobId, "sim_experiment", payload));

        assertThat(out.get("status")).isEqualTo("CANCELLED");
        verify(designService).markExperimentCancelled(experimentId, jobId);
        verify(jobService).cancelJob(eq(jobId), ArgumentMatchers.contains("cancelled"));
    }
}
