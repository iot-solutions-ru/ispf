package com.ispf.server.api;

import com.ispf.server.function.FunctionInvocationScope;
import com.ispf.server.schedule.ScheduleObjectService;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import com.ispf.server.api.support.ObjectCollaborationSupport;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/platform-schedules")
public class ScheduleObjectController {

    private final ScheduleObjectService scheduleObjectService;
    private final ObjectAccessService objectAccessService;
    private final TenantScopeService tenantScopeService;
    private final TenantVirtualRootService tenantVirtualRootService;

    public ScheduleObjectController(ScheduleObjectService scheduleObjectService) {
        this(scheduleObjectService, null, null, null);
    }

    @Autowired
    public ScheduleObjectController(
            ScheduleObjectService scheduleObjectService,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        this.scheduleObjectService = scheduleObjectService;
        this.objectAccessService = objectAccessService;
        this.tenantScopeService = tenantScopeService;
        this.tenantVirtualRootService = tenantVirtualRootService;
    }

    @GetMapping("/by-path")
    public ScheduleObjectService.ScheduleView get(@RequestParam String path, Authentication authentication) {
        String canonical = canonicalPath(path, authentication);
        if (tenantScopeService != null) {
            tenantScopeService.requirePathInScope(canonical, authentication);
        }
        if (objectAccessService != null) {
            objectAccessService.requireRead(canonical, authentication);
        }
        return scheduleObjectService.getByPath(canonical);
    }

    @PostMapping
    public ScheduleObjectService.ScheduleView create(
            @RequestBody CreateScheduleRequest request,
            Authentication authentication
    ) {
        String targetRoot = canonicalPath(ScheduleObjectService.SCHEDULES_ROOT, authentication);
        if (tenantScopeService != null) {
            tenantScopeService.requirePathInScope(targetRoot, authentication);
        }
        if (objectAccessService != null) {
            objectAccessService.requireWrite(targetRoot, authentication);
        }
        return FunctionInvocationScope.callWithPrincipal(
                authentication,
                targetRoot,
                null,
                () -> scheduleObjectService.create(
                        request.scheduleId(),
                        request.displayName(),
                        request.description(),
                        request.enabled(),
                        request.intervalMs(),
                        request.cronExpression(),
                        request.timeZone(),
                        request.objectPath(),
                        request.functionName()
                )
        );
    }

    @PutMapping("/by-path")
    public ScheduleObjectService.ScheduleView update(
            @RequestParam String path,
            @RequestBody UpdateScheduleRequest request,
            Authentication authentication
    ) {
        String canonical = canonicalPath(path, authentication);
        if (tenantScopeService != null) {
            tenantScopeService.requirePathInScope(canonical, authentication);
        }
        if (objectAccessService != null) {
            objectAccessService.requireWrite(canonical, authentication);
        }
        return FunctionInvocationScope.callWithPrincipal(
                authentication,
                canonical,
                null,
                () -> scheduleObjectService.update(
                        canonical,
                        request.displayName(),
                        request.description(),
                        request.enabled(),
                        request.intervalMs(),
                        request.cronExpression(),
                        request.timeZone(),
                        request.objectPath(),
                        request.functionName()
                )
        );
    }

    /**
     * One write of {@code actionType} and {@code actionJson}. The pair is checked and stored together.
     */
    @PutMapping("/by-path/action")
    public ScheduleObjectService.ScheduleView replaceAction(
            @RequestParam String path,
            @RequestBody ReplaceScheduleActionRequest request,
            Authentication authentication,
            @RequestHeader HttpHeaders headers
    ) {
        String canonical = canonicalPath(path, authentication);
        if (tenantScopeService != null) {
            tenantScopeService.requirePathInScope(canonical, authentication);
        }
        if (objectAccessService != null) {
            objectAccessService.requireWrite(canonical, authentication);
        }
        ObjectCollaborationSupport.bindWriteContext(authentication, headers);
        try {
            return FunctionInvocationScope.callWithPrincipal(
                    authentication,
                    canonical,
                    null,
                    () -> {
                        scheduleObjectService.storeActionPair(canonical, request.actionType(), request.actionJson());
                        return scheduleObjectService.getByPath(canonical);
                    }
            );
        } finally {
            ObjectCollaborationSupport.clearContext();
        }
    }

    private String canonicalPath(String path, Authentication authentication) {
        return tenantVirtualRootService != null
                ? tenantVirtualRootService.toCanonical(path, authentication)
                : path;
    }

    public record CreateScheduleRequest(
            @NotBlank String scheduleId,
            String displayName,
            String description,
            Boolean enabled,
            Long intervalMs,
            String cronExpression,
            String timeZone,
            String objectPath,
            String functionName
    ) {
    }

    public record ReplaceScheduleActionRequest(
            String actionType,
            String actionJson
    ) {
    }

    public record UpdateScheduleRequest(
            String displayName,
            String description,
            Boolean enabled,
            Long intervalMs,
            String cronExpression,
            String timeZone,
            String objectPath,
            String functionName
    ) {
    }
}
