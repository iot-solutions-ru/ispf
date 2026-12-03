package com.ispf.server.api;

import com.ispf.server.function.FunctionInvocationScope;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.workflow.WorkflowInstanceCancelService;
import com.ispf.server.workflow.WorkflowInstanceNotFoundException;
import com.ispf.server.workflow.WorkflowService;
import com.ispf.plugin.workflow.WorkflowException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/workflows/instances")
public class WorkflowInstanceController {

    private final WorkflowInstanceCancelService cancelService;
    private final WorkflowService workflowService;
    private ObjectAccessService objectAccessService;
    private TenantScopeService tenantScopeService;

    public WorkflowInstanceController(
            WorkflowInstanceCancelService cancelService,
            WorkflowService workflowService
    ) {
        this.cancelService = cancelService;
        this.workflowService = workflowService;
    }

    @Autowired(required = false)
    void setSecurityServices(
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService
    ) {
        this.objectAccessService = objectAccessService;
        this.tenantScopeService = tenantScopeService;
    }

    @PostMapping("/{instanceId}/cancel")
    public Map<String, Object> cancel(
            @PathVariable String instanceId,
            @RequestBody CancelWorkflowRequest request,
            Authentication authentication
    ) {
        String workflowPath = resolveAndRequireWrite(instanceId, authentication);
        return FunctionInvocationScope.callWithPrincipal(authentication, workflowPath, null, () ->
                cancelService.cancel(
                        instanceId,
                        request.reason(),
                        request.detailJson(),
                        request.cancelledBy()
                ));
    }

    @PostMapping("/{instanceId}/signal")
    public Map<String, Object> signal(
            @PathVariable String instanceId,
            @RequestBody SignalWorkflowRequest request,
            Authentication authentication
    ) throws WorkflowException {
        String workflowPath = resolveAndRequireInvoke(instanceId, authentication);
        return callCheckedWithPrincipal(authentication, workflowPath, () ->
                workflowService.deliverSignal(instanceId, request.signal(), request.operatorId()));
    }

    @PostMapping("/{instanceId}/timer")
    public Map<String, Object> timer(
            @PathVariable String instanceId,
            @RequestBody TimerWorkflowRequest request,
            Authentication authentication
    ) throws WorkflowException {
        String workflowPath = resolveAndRequireInvoke(instanceId, authentication);
        return callCheckedWithPrincipal(authentication, workflowPath, () ->
                workflowService.fireDueTimers(instanceId, request.operatorId()));
    }

    @PostMapping("/{instanceId}/message")
    public Map<String, Object> message(
            @PathVariable String instanceId,
            @RequestBody MessageWorkflowRequest request,
            Authentication authentication
    ) throws WorkflowException {
        String workflowPath = resolveAndRequireInvoke(instanceId, authentication);
        return callCheckedWithPrincipal(authentication, workflowPath, () ->
                workflowService.deliverMessage(instanceId, request.message(), request.operatorId()));
    }

    public List<Map<String, Object>> steps(String instanceId) {
        return steps(instanceId, null);
    }

    @GetMapping("/{instanceId}/steps")
    public List<Map<String, Object>> steps(@PathVariable String instanceId, Authentication authentication) {
        String workflowPath = workflowService.findWorkflowPathForInstance(instanceId).orElse(null);
        if (workflowPath != null) {
            if (tenantScopeService != null && !tenantScopeService.isPathVisible(workflowPath, authentication)) {
                throw new WorkflowInstanceNotFoundException(instanceId);
            }
            if (objectAccessService != null) {
                objectAccessService.requireRead(workflowPath, authentication);
            }
        }
        return workflowService.listSteps(instanceId);
    }

    private String resolveAndRequireInvoke(String instanceId, Authentication authentication) {
        String workflowPath = workflowService.findWorkflowPathForInstance(instanceId).orElse(null);
        if (workflowPath != null) {
            if (tenantScopeService != null && !tenantScopeService.isPathVisible(workflowPath, authentication)) {
                throw new WorkflowInstanceNotFoundException(instanceId);
            }
            if (objectAccessService != null) {
                objectAccessService.requireMemberInvoke(workflowPath, "workflow", workflowPath, List.of(), authentication);
            }
        }
        return workflowPath;
    }

    private String resolveAndRequireWrite(String instanceId, Authentication authentication) {
        String workflowPath = workflowService.findWorkflowPathForInstance(instanceId).orElse(null);
        if (workflowPath != null) {
            if (tenantScopeService != null && !tenantScopeService.isPathVisible(workflowPath, authentication)) {
                throw new WorkflowInstanceNotFoundException(instanceId);
            }
            if (objectAccessService != null) {
                objectAccessService.requireWrite(workflowPath, authentication);
            }
        }
        return workflowPath;
    }

    private static <T> T callCheckedWithPrincipal(
            Authentication authentication,
            String workflowPath,
            CheckedAction<T> action
    ) throws WorkflowException {
        final WorkflowException[] failure = new WorkflowException[1];
        T result = FunctionInvocationScope.callWithPrincipal(authentication, workflowPath, null, () -> {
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

    public record CancelWorkflowRequest(String reason, String detailJson, String cancelledBy) {
    }

    public record SignalWorkflowRequest(String signal, String operatorId) {
    }

    public record MessageWorkflowRequest(String message, String operatorId) {
    }

    public record TimerWorkflowRequest(String operatorId) {
    }
}
