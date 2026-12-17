package com.ispf.server.platform;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.server.report.ReportService;
import com.ispf.server.spi.PlatformJobExecutor;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Built-in {@code report_run} job via the {@link PlatformJobExecutor} extension point. */
@Component
public class ReportRunJobExecutor implements PlatformJobExecutor {

    private final ReportService reportService;

    public ReportRunJobExecutor(ReportService reportService) {
        this.reportService = reportService;
    }

    @Override
    public boolean supports(String jobType) {
        return PlatformJobService.TYPE_REPORT_RUN.equals(jobType);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> execute(JobRequest job) {
        Object pathRaw = job.payload().get("path");
        if (pathRaw == null || String.valueOf(pathRaw).isBlank()) {
            throw new IllegalArgumentException("Job payload missing path");
        }
        String path = String.valueOf(pathRaw);
        Map<String, Object> parameters = job.payload().get("parameters") instanceof Map<?, ?> m
                ? (Map<String, Object>) m
                : Map.of();
        job.checkCancellation();
        var result = ObjectTreeTenantContext.callForOwnerPath(path, () -> reportService.run(path, parameters));
        job.checkCancellation();
        return result;
    }
}
