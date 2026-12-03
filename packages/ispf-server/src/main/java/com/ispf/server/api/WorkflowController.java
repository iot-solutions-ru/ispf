package com.ispf.server.api;

import com.ispf.plugin.workflow.WorkflowException;
import com.ispf.plugin.workflow.WorkflowLifecycleStatus;
import com.ispf.server.function.FunctionInvocationScope;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import com.ispf.server.workflow.WorkflowService;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/workflows")
public class WorkflowController {

    private final WorkflowService workflowService;
    private final ObjectAccessService objectAccessService;
    private TenantScopeService tenantScopeService;
    private TenantVirtualRootService tenantVirtualRootService;

    public WorkflowController(WorkflowService workflowService, ObjectAccessService objectAccessService) {
        this.workflowService = workflowService;
        this.objectAccessService = objectAccessService;
    }

    @Autowired(required = false)
    void setTenantServices(
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        this.tenantScopeService = tenantScopeService;
        this.tenantVirtualRootService = tenantVirtualRootService;
    }

    @GetMapping("/by-path")
    public WorkflowService.WorkflowView get(@RequestParam String path, Authentication authentication) {
        String canonical = canonicalPath(path, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireRead(canonical, authentication);
        return workflowService.getWorkflow(canonical);
    }

    @PutMapping("/by-path/bpmn")
    public WorkflowService.WorkflowView saveBpmn(
            @RequestParam String path,
            @RequestBody SaveBpmnRequest request,
            Authentication authentication
    ) throws WorkflowException {
        String canonical = canonicalPath(path, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireWrite(canonical, authentication);
        return callCheckedWithPrincipal(authentication, canonical, () ->
                workflowService.saveBpmn(canonical, request.bpmnXml()));
    }

    @PutMapping("/by-path/status")
    public WorkflowService.WorkflowView updateStatus(
            @RequestParam String path,
            @RequestBody UpdateStatusRequest request,
            Authentication authentication
    ) {
        String canonical = canonicalPath(path, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireWrite(canonical, authentication);
        return FunctionInvocationScope.callWithPrincipal(authentication, canonical, null, () ->
                workflowService.updateStatus(canonical, request.status()));
    }

    @PutMapping("/by-path/operator-app")
    public WorkflowService.WorkflowView updateOperatorApp(
            @RequestParam String path,
            @RequestBody UpdateOperatorAppRequest request,
            Authentication authentication
    ) {
        String canonical = canonicalPath(path, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireWrite(canonical, authentication);
        return FunctionInvocationScope.callWithPrincipal(authentication, canonical, null, () ->
                workflowService.updateOperatorAppId(canonical, request.operatorAppId()));
    }

    @PostMapping("/by-path/run")
    public WorkflowService.WorkflowView run(
            @RequestParam String path,
            @RequestParam(required = false) String triggerObjectPath,
            @RequestBody(required = false) RunWorkflowRequest request,
            Authentication authentication
    ) throws WorkflowException {
        String canonical = canonicalPath(path, authentication);
        String canonicalTrigger = triggerObjectPath != null && !triggerObjectPath.isBlank()
                ? canonicalPath(triggerObjectPath.trim(), authentication)
                : null;
        requireScope(canonical, authentication);
        // Gate before BPMN: object INVOKE ACL + ACTIVE lifecycle (same bar as invoke-tool).
        // Nested INVOKE_FUNCTION steps run under the caller's rights (no systemTrusted bypass).
        objectAccessService.requireMemberInvoke(canonical, "workflow", canonical, List.of(), authentication);
        if (canonicalTrigger != null) {
            requireScope(canonicalTrigger, authentication);
            objectAccessService.requireMemberInvoke(
                    canonicalTrigger,
                    "workflow-trigger",
                    canonicalTrigger,
                    List.of(),
                    authentication
            );
        }
        WorkflowService.WorkflowView current = workflowService.getWorkflow(canonical);
        if (current.status() != WorkflowLifecycleStatus.ACTIVE) {
            throw new WorkflowException("Manual workflow run requires ACTIVE status: " + canonical);
        }
        Map<String, String> input = request == null || request.input() == null ? Map.of() : request.input();
        return callCheckedWithPrincipal(authentication, canonical, () -> workflowService.runWorkflow(
                canonical,
                canonicalTrigger,
                com.ispf.server.spi.WorkflowStartTrigger.MANUAL,
                input
        ));
    }

    @PostMapping("/by-path/invoke-tool")
    public Map<String, Object> invokeTool(
            @RequestParam String path,
            @RequestBody(required = false) RunWorkflowRequest request,
            Authentication authentication
    ) throws WorkflowException {
        String canonical = canonicalPath(path, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireMemberInvoke(canonical, "workflow", canonical, List.of(), authentication);
        Map<String, String> input = request == null || request.input() == null ? Map.of() : request.input();
        return callCheckedWithPrincipal(authentication, canonical, () ->
                workflowService.invokeWorkflowTool(canonical, input));
    }

    public List<Map<String, Object>> runs(String path) {
        return runs(path, null);
    }

    @GetMapping("/by-path/runs")
    public List<Map<String, Object>> runs(@RequestParam String path, Authentication authentication) {
        String canonical = canonicalPath(path, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireRead(canonical, authentication);
        workflowService.getWorkflow(canonical);
        return workflowService.listRuns(canonical);
    }

    public List<Map<String, Object>> deadLetters(String path, boolean unresolvedOnly) {
        return deadLetters(path, unresolvedOnly, null);
    }

    @GetMapping("/by-path/dead-letters")
    public List<Map<String, Object>> deadLetters(
            @RequestParam String path,
            @RequestParam(defaultValue = "true") boolean unresolvedOnly,
            Authentication authentication
    ) {
        String canonical = canonicalPath(path, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireRead(canonical, authentication);
        workflowService.getWorkflow(canonical);
        return workflowService.listDeadLetters(canonical, unresolvedOnly);
    }

    @PostMapping("/dead-letters/{id}/resolve")
    public Map<String, Object> resolveDeadLetter(@PathVariable String id, Authentication authentication) {
        String workflowPath = workflowService.findDeadLetterWorkflowPath(id).orElse(null);
        if (workflowPath != null) {
            if (tenantScopeService != null && !tenantScopeService.isPathVisible(workflowPath, authentication)) {
                throw new IllegalArgumentException("Dead letter not found: " + id);
            }
            objectAccessService.requireWrite(workflowPath, authentication);
        }
        return FunctionInvocationScope.callWithPrincipal(authentication, workflowPath, null, () ->
                workflowService.resolveDeadLetter(id));
    }

    @PostMapping("/signal")
    public Map<String, Object> signal(
            @RequestBody SignalBroadcastRequest request,
            Authentication authentication
    ) throws WorkflowException {
        String canonical = canonicalPath(request.workflowPath(), authentication);
        if (canonical != null && !canonical.isBlank()) {
            requireScope(canonical, authentication);
            objectAccessService.requireMemberInvoke(canonical, "workflow", canonical, List.of(), authentication);
        }
        return callCheckedWithPrincipal(authentication, canonical, () ->
                workflowService.deliverSignalByWorkflowPath(
                        canonical,
                        request.signal(),
                        request.operatorId()
                ));
    }

    private String canonicalPath(String path, Authentication authentication) {
        if (path == null || tenantVirtualRootService == null) {
            return path;
        }
        return tenantVirtualRootService.toCanonical(path, authentication);
    }

    private void requireScope(String path, Authentication authentication) {
        if (tenantScopeService != null && path != null && !path.isBlank()) {
            tenantScopeService.requirePathInScope(path, authentication);
        }
    }

    private static <T> T callCheckedWithPrincipal(
            Authentication authentication,
            String objectPath,
            CheckedAction<T> action
    ) throws WorkflowException {
        final WorkflowException[] failure = new WorkflowException[1];
        T result = FunctionInvocationScope.callWithPrincipal(authentication, objectPath, null, () -> {
            try {
                return action.call();
            } catch (WorkflowException ex) {
                failure[0] = ex;
                return null;
            }
        });
        if (failure[0] != null) {
            throw failure[0];
        }
        return result;
    }

    @FunctionalInterface
    private interface CheckedAction<T> {
        T call() throws WorkflowException;
    }

    public record SaveBpmnRequest(@NotBlank String bpmnXml) {
    }

    public record UpdateStatusRequest(WorkflowLifecycleStatus status) {
    }

    public record UpdateOperatorAppRequest(String operatorAppId) {
    }

    public record SignalBroadcastRequest(String workflowPath, String signal, String operatorId) {
    }

    public record RunWorkflowRequest(Map<String, String> input) {
    }
}
