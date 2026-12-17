package com.ispf.server.sim;

import com.ispf.server.platform.PlatformJobService;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SimExperimentDesignServiceCancelTest {

    @Mock
    JdbcTemplate jdbcTemplate;

    @Mock
    PlatformJobService jobService;

    @Mock
    SimModelService modelService;

    @org.junit.jupiter.api.BeforeEach
    void allowOwnedUpdates() {
        org.mockito.Mockito.lenient().when(jobService.writeOwned(any(), any()))
                .thenAnswer(call -> call.getArgument(1, java.util.function.IntSupplier.class).getAsInt());
    }

    @Test
    void markExperimentCancelledNoOpsWhenAlreadyTerminal() {
        UUID experimentId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        when(jdbcTemplate.update(anyString(), any(), any(), any(), any(), any())).thenReturn(0);

        SimExperimentDesignService service =
                new SimExperimentDesignService(jdbcTemplate, new ObjectMapper(), jobService, modelService, org.mockito.Mockito.mock(SimTwinBindingService.class));
        service.markExperimentCancelled(experimentId, jobId);

        verify(jdbcTemplate).update(
                contains("status IN"),
                eq("CANCELLED"),
                any(),
                eq(experimentId),
                eq("QUEUED"),
                eq("RUNNING")
        );
        verify(jobService, never()).updateProgress(any(), ArgumentMatchers.anyInt(), any());
    }

    @Test
    void markExperimentCancelledUpdatesWhenRunning() {
        UUID experimentId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        when(jdbcTemplate.update(anyString(), any(), any(), any(), any(), any())).thenReturn(1);

        SimExperimentDesignService service =
                new SimExperimentDesignService(jdbcTemplate, new ObjectMapper(), jobService, modelService, org.mockito.Mockito.mock(SimTwinBindingService.class));
        service.markExperimentCancelled(experimentId, jobId);

        verify(jobService).updateProgress(jobId, 0, "cancelled");
    }
}
