package com.ispf.server.report;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.server.notification.NotificationDispatchService;
import com.ispf.server.platform.PlatformJobService;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.spi.PlatformJobExecutor;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.config.IspfRoles;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class ScheduledReportJobs implements PlatformJobExecutor {
    static final String TYPE = "report_archive";
    private final PlatformJobService jobs;
    private final ReportArchive archive;
    private final ReportExportService exports;
    private final AuthorPrincipalResolver authors;
    private final TenantScopeService tenants;
    private final NotificationDispatchService notifications;
    private final String webhook;

    public ScheduledReportJobs(PlatformJobService jobs, ReportArchive archive, ReportExportService exports,
                               AuthorPrincipalResolver authors, TenantScopeService tenants,
                               NotificationDispatchService notifications,
                               @Value("${ispf.reports.archive.notification-webhook:}") String webhook) {
        this.jobs = jobs;
        this.archive = archive;
        this.exports = exports;
        this.authors = authors;
        this.tenants = tenants;
        this.notifications = notifications;
        this.webhook = webhook;
    }

    @Override
    public boolean supports(String jobType) {
        return TYPE.equals(jobType);
    }

    private void checkOwner(String owner, Authentication principal) {
        if (principal == null || !principal.isAuthenticated() || !principal.getName().equals(owner)) {
            throw new AccessDeniedException("Scheduled report requires an active owner");
        }
        // Global administrators have no home tenant. The job still runs inside
        // the schedule's scope and the archive applies the report ACL.
        if (IspfRoles.isGlobalAdmin(principal)) return;
        var tenant = tenants.resolveTenantId(principal);
        var scope = ObjectTreeTenantContext.current();
        if (tenant.isPresent() ? !tenant.get().equals(scope.tenantId()) : scope.isTenant()) {
            throw new AccessDeniedException("Report schedule owner tenant changed");
        }
    }

    public UUID enqueue(String schedule, String generation, Instant previous, Instant now, String owner, Map<?, ?> action) {
        var request = ScheduledReportAction.parse(action);
        checkOwner(owner, authors.currentAuthentication());
        if (request.notifyOwner() && webhook.isBlank()) throw new IllegalStateException("Report webhook not configured");
        var scope = ObjectTreeTenantContext.current();
        String tenant = scope.isTenant() ? scope.tenantId() : "";
        // A retry after the queue insert sees the same cursor until recordTick succeeds.
        String slot = request.periodMinutes() > 0 ? request.periodMinutes() + ":" + request.end(now)
                : previous == null ? "initial" : previous.toString();
        String key = String.join("\u0000", TYPE, tenant, schedule, generation, owner, request.path(), slot);
        UUID id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        if (jobs.getJob(id).isPresent()) return id;
        Map<String, Object> payload = Map.of("path", request.path(), "tenant", tenant,
                "format", request.format().name(), "notify", request.notifyOwner(),
                "parameters", request.resolved(now), "schedule", schedule);
        try {
            return jobs.submitWithId(id, TYPE, payload, owner);
        } catch (DuplicateKeyException duplicate) {
            if (jobs.getJob(id).isEmpty()) throw duplicate;
            return id;
        }
    }

    @Override
    public Map<String, Object> execute(JobRequest job) {
        job.checkCancellation();
        var stored = jobs.getJob(job.jobId()).orElseThrow();
        if (!supports(stored.jobType())) throw new IllegalArgumentException("Expected scheduled report");
        String tenant = (String) job.payload().get("tenant");
        var scope = tenant.isEmpty() ? ObjectTreeTenantContext.Scope.globalPlatform()
                : ObjectTreeTenantContext.Scope.tenant(tenant);
        return ObjectTreeTenantContext.callWithScope(scope, () -> {
            String path = (String) job.payload().get("path");
            var user = authors.resolveAuthorPrincipal(stored.createdBy(), path);
            checkOwner(stored.createdBy(), user);
            return authors.supplyWithPrincipal(user, path, () -> run(job, path, user));
        });
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> run(JobRequest job, String path, Authentication user) {
        job.checkCancellation();
        var format = ReportExportFormat.parse((String) job.payload().get("format"));
        var doc = archive.scheduled(path, job.jobId(), user, (Map<String, Object>) job.payload().get("parameters"),
                format, Boolean.TRUE.equals(job.payload().get("notify")), exports);
        job.checkCancellation();
        var result = new LinkedHashMap<String, Object>();
        result.put("archiveId", job.jobId().toString());
        result.put("format", doc.format().name());
        result.put("templateFallback", doc.file().templateFallback());
        if (doc.notifyOwner()) send(path, job.jobId(), user);
        result.put("notified", doc.notifyOwner());
        return result;
    }

    public void send(String path, UUID id, Authentication user) {
        var doc = archive.readyForDelivery(path, id, user);
        if (webhook.isBlank()) throw new IllegalStateException("Report webhook not configured");
        notifications.sendWebhook(webhook, Map.of("event", "report.ready", "archiveId", id.toString(),
                "owner", user.getName(), "reportPath", path, "format", doc.format().name(),
                "tenant", ObjectTreeTenantContext.current().isTenant() ? ObjectTreeTenantContext.current().tenantId() : ""));
    }
}
