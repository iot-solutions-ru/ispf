package com.ispf.server.spi;

import java.util.Map;
import java.util.UUID;

/**
 * Extension point for {@code platform_jobs} workers. The scheduler discovers Spring beans
 * implementing this interface instead of hardcoding every job type.
 */
public interface PlatformJobExecutor {

    /** Job type string, e.g. {@code sim_run}, {@code report_run}. */
    boolean supports(String jobType);

    /**
     * Execute a claimed job. Implementations that touch the object tree should wrap work in
     * {@code ObjectTreeTenantContext.callForOwnerPath} using the owning model/report path.
     */
    Map<String, Object> execute(JobRequest job);

    /** Minimal view of a claimed job (keeps SPI free of server module types). */
    record JobRequest(UUID jobId, String jobType, Map<String, Object> payload) {
    }
}
