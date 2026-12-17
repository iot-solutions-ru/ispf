package com.ispf.server.platform;

import com.ispf.server.config.ClusterProperties;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.Mockito.*;

class PlatformJobWorkerSchedulerTest {
    @Test
    void startupReadFailureLeavesClaimForLeaseRecovery() {
        for (boolean heartbeatFails : List.of(true, false)) {
            var jobs = mock(PlatformJobService.class);
            var worker = new PlatformJobWorkerScheduler(mock(ClusterProperties.class), jobs, List.of());
            var claim = new PlatformJobService.ClaimedJob(UUID.randomUUID(), "test", Map.of());
            if (heartbeatFails) {
                when(jobs.heartbeat(claim)).thenThrow(new IllegalStateException("offline"));
            } else {
                when(jobs.heartbeat(claim)).thenReturn(true);
                when(jobs.isCancelRequested(claim.jobId())).thenThrow(new IllegalStateException("offline"));
            }
            ReflectionTestUtils.invokeMethod(worker, "runJob", claim);
            verify(jobs).heartbeat(claim);
            if (!heartbeatFails) verify(jobs).isCancelRequested(claim.jobId());
            verifyNoMoreInteractions(jobs);
        }
    }
}
