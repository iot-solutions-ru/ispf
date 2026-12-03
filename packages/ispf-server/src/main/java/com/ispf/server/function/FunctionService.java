package com.ispf.server.function;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.api.dto.DataRecordPayloadRequest;
import com.ispf.server.api.dto.DataRecordPayloadResolver;
import com.ispf.server.application.data.ApplicationSchemaSession;
import com.ispf.server.application.function.ApplicationFunctionHandler;
import com.ispf.server.application.function.ApplicationFunctionStore;
import com.ispf.server.application.function.FunctionInvokeAuditService;
import com.ispf.server.application.script.ScriptExecutionContext;
import com.ispf.server.datasource.DataSourceFunctionSupport;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.spi.WorkflowFunctionCalls;
import com.ispf.server.tenant.TenantScopeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

@Service
public class FunctionService implements WorkflowFunctionCalls {

    private final ObjectManager objectManager;
    private final List<FunctionHandler> handlers;
    private final ApplicationFunctionStore applicationFunctionStore;
    private final FunctionInvokeAuditService auditService;
    private final ApplicationSchemaSession schemaSession;
    private final SystemObjectStructureService structureService;
    private final FunctionInvokeAccessService invokeAccessService;
    private final ObjectMapper objectMapper;
    private final AuthorPrincipalResolver authorPrincipalResolver;
    private final TenantScopeService tenantScopeService;
    private final PrivilegedPlatformFunctionPolicy privilegedPolicy;

    public FunctionService(
            ObjectManager objectManager,
            List<FunctionHandler> handlers,
            ApplicationFunctionStore applicationFunctionStore,
            FunctionInvokeAuditService auditService,
            ApplicationSchemaSession schemaSession,
            SystemObjectStructureService structureService,
            FunctionInvokeAccessService invokeAccessService,
            ObjectMapper objectMapper
    ) {
        this(
                objectManager,
                handlers,
                applicationFunctionStore,
                auditService,
                schemaSession,
                structureService,
                invokeAccessService,
                objectMapper,
                null,
                null,
                null
        );
    }

    @Autowired
    public FunctionService(
            ObjectManager objectManager,
            List<FunctionHandler> handlers,
            ApplicationFunctionStore applicationFunctionStore,
            FunctionInvokeAuditService auditService,
            ApplicationSchemaSession schemaSession,
            SystemObjectStructureService structureService,
            FunctionInvokeAccessService invokeAccessService,
            ObjectMapper objectMapper,
            AuthorPrincipalResolver authorPrincipalResolver,
            TenantScopeService tenantScopeService,
            PrivilegedPlatformFunctionPolicy privilegedPolicy
    ) {
        this.objectManager = objectManager;
        this.handlers = handlers;
        this.applicationFunctionStore = applicationFunctionStore;
        this.auditService = auditService;
        this.schemaSession = schemaSession;
        this.structureService = structureService;
        this.invokeAccessService = invokeAccessService;
        this.objectMapper = objectMapper;
        this.authorPrincipalResolver = authorPrincipalResolver;
        this.tenantScopeService = tenantScopeService;
        this.privilegedPolicy = privilegedPolicy;
    }

    @Override
    public DataRecord invoke(String objectPath, String functionName) {
        return invoke(objectPath, functionName, (DataRecordPayloadRequest) null);
    }

    @Override
    public DataRecord invoke(String objectPath, String functionName, DataRecord input) {
        return invoke(objectPath, functionName, DataRecordPayloadResolver.fromRecord(input));
    }

    public DataRecord invoke(String objectPath, String functionName, DataRecordPayloadRequest input) {
        return invokeInternal(objectPath, functionName, input, false);
    }

    public DataRecord invokeInCurrentTransaction(String objectPath, String functionName, DataRecordPayloadRequest input) {
        return invokeInternal(objectPath, functionName, input, true);
    }

    private DataRecord invokeInternal(
            String objectPath,
            String functionName,
            DataRecordPayloadRequest input,
            boolean joinTransaction
    ) {
        ScriptExecutionContext.requireCallDepthWithinLimit(FunctionInvocationScope.currentCallDepth());

        ensureBuiltinFunctionStructure(objectPath, functionName);
        ResolvedInvocation resolved = schemaSession.callWithPlatformCatalog(() -> {
            FunctionDescriptor descriptor = objectManager.tree().findByPath(objectPath)
                    .map(node -> node.functions().get(functionName))
                    .orElse(null);
            ApplicationFunctionHandler.DeployedFunction deployed = applicationFunctionStore
                    .findLatest(objectPath, functionName)
                    .orElse(null);
            DataRecord resolvedInput = resolveInput(deployed, input, descriptor);
            FunctionHandler handler = null;
            for (FunctionHandler candidate : handlers) {
                if (candidate.supports(objectPath, functionName)) {
                    handler = candidate;
                    break;
                }
            }
            String appId = deployed != null ? deployed.appId() : null;
            boolean useDeployedAuthz = handler instanceof ApplicationFunctionHandler && deployed != null;
            boolean runAs = useDeployedAuthz
                    ? deployed.runAs()
                    : (descriptor != null && descriptor.runAs());
            // A deployed row is authoritative: an owner-less row (pre-V104) never borrows the tree owner,
            // so a deployed runAs function without a recorded owner is denied by resolveRunAsPrincipal.
            String owner = useDeployedAuthz
                    ? deployed.owner()
                    : (descriptor != null ? descriptor.owner() : null);
            List<String> invokeRoles = descriptor != null ? descriptor.invokeRoles() : List.of();
            return new ResolvedInvocation(handler, descriptor, resolvedInput, appId, invokeRoles, owner, runAs);
        });

        boolean targetIsScriptOnly = privilegedPolicy != null && privilegedPolicy.isScriptOnly(objectPath, functionName);
        Authentication invoker = resolveInvokerAuthentication(targetIsScriptOnly);
        if (!FunctionInvocationScope.isSystemTrusted()) {
            if (invoker != null && tenantScopeService != null) {
                tenantScopeService.requirePathInScope(objectPath, invoker);
            }
            invokeAccessService.requireInvokeAccess(objectPath, functionName, resolved.invokeRoles(), invoker);
        }

        if (resolved.handler() == null) {
            if (resolved.descriptor() == null) {
                throw new IllegalArgumentException("Unknown function: " + functionName);
            }
            IllegalStateException ex = new IllegalStateException("No handler registered for function: " + functionName);
            auditService.record(
                    resolved.appId(),
                    objectPath,
                    functionName,
                    resolved.resolvedInput(),
                    null,
                    false,
                    ex.getMessage()
            );
            throw ex;
        }

        Supplier<DataRecord> invokeSupplier = () -> invokeHandler(resolved, objectPath, functionName, joinTransaction);
        return executeInInvocationScope(resolved, objectPath, functionName, invoker, targetIsScriptOnly, invokeSupplier);
    }

    /**
     * The principal that both passes the invoke/tenant checks and executes a non-{@code runAs} target.
     * Inside an elevated {@code runAs} frame a nested call drops back to the original caller, so the
     * original caller is also the one checked; only script-only platform primitives (e.g.
     * {@code executeQuery}) keep the elevated principal for both check and execution. For a
     * {@code runAs} target this is the invoker checked before elevation is applied.
     */
    private Authentication resolveInvokerAuthentication(boolean targetIsScriptOnly) {
        Authentication caller = resolveCallerAuthentication();
        Optional<FunctionInvocationScope.Frame> outerFrame = FunctionInvocationScope.currentFrame();
        if (outerFrame.isPresent() && outerFrame.get().runAsElevated() && !targetIsScriptOnly) {
            return outerFrame.get().originPrincipal() instanceof Authentication origin ? origin : null;
        }
        return caller;
    }

    private DataRecord executeInInvocationScope(
            ResolvedInvocation resolved,
            String objectPath,
            String functionName,
            Authentication invoker,
            boolean targetIsScriptOnly,
            Supplier<DataRecord> invokeSupplier
    ) {
        if (FunctionInvocationScope.isSystemTrusted()) {
            return invokeSupplier.get();
        }

        Optional<FunctionInvocationScope.Frame> outerFrame = FunctionInvocationScope.currentFrame();

        if (resolved.runAs() && !targetIsScriptOnly) {
            if (authorPrincipalResolver == null) {
                throw new IllegalStateException("AuthorPrincipalResolver unavailable for runAs invocation");
            }
            Authentication elevated = authorPrincipalResolver.resolveRunAsPrincipal(
                    resolved.owner(),
                    objectPath,
                    invoker
            );
            Object origin = outerFrame.map(FunctionInvocationScope.Frame::originPrincipal).orElse(invoker);
            return FunctionInvocationScope.callRunAs(
                    elevated,
                    origin,
                    resolved.owner(),
                    objectPath,
                    functionName,
                    () -> VariableAclRequestContext.callAsMember(elevated, invokeSupplier)
            );
        }

        if (outerFrame.isPresent() && outerFrame.get().runAsElevated() && targetIsScriptOnly) {
            return FunctionInvocationScope.callRunAs(
                    invoker,
                    outerFrame.get().originPrincipal(),
                    outerFrame.get().runAsOwner(),
                    objectPath,
                    functionName,
                    () -> invoker != null
                            ? VariableAclRequestContext.callAsMember(invoker, invokeSupplier)
                            : invokeSupplier.get()
            );
        }

        return runWithPrincipalAndMemberAcl(invoker, objectPath, functionName, invokeSupplier);
    }

    private DataRecord runWithPrincipalAndMemberAcl(
            Authentication principal,
            String objectPath,
            String functionName,
            Supplier<DataRecord> invokeSupplier
    ) {
        if (principal != null) {
            return FunctionInvocationScope.callWithPrincipal(
                    principal,
                    objectPath,
                    functionName,
                    () -> VariableAclRequestContext.callAsMember(principal, invokeSupplier)
            );
        }
        return FunctionInvocationScope.callWithPrincipal(null, objectPath, functionName, invokeSupplier);
    }

    private DataRecord invokeHandler(
            ResolvedInvocation resolved,
            String objectPath,
            String functionName,
            boolean joinTransaction
    ) {
        try {
            DataRecord result;
            if (joinTransaction && resolved.handler() instanceof ApplicationFunctionHandler appHandler) {
                result = appHandler.invoke(objectPath, functionName, resolved.resolvedInput(), true);
            } else if (joinTransaction && resolved.handler() instanceof ScriptFunctionHandler scriptHandler) {
                result = scriptHandler.invokeInCurrentTransaction(objectPath, functionName, resolved.resolvedInput());
            } else {
                result = resolved.handler().invoke(objectPath, functionName, resolved.resolvedInput());
            }
            auditService.record(
                    resolved.appId(),
                    objectPath,
                    functionName,
                    resolved.resolvedInput(),
                    result,
                    true,
                    null
            );
            return result;
        } catch (RuntimeException ex) {
            auditService.record(
                    resolved.appId(),
                    objectPath,
                    functionName,
                    resolved.resolvedInput(),
                    null,
                    false,
                    ex.getMessage()
            );
            throw ex;
        }
    }

    private Authentication resolveCallerAuthentication() {
        if (authorPrincipalResolver != null) {
            return authorPrincipalResolver.currentAuthentication();
        }
        return null;
    }

    private void ensureBuiltinFunctionStructure(String objectPath, String functionName) {
        if (!DataSourceFunctionSupport.EXECUTE_QUERY_FUNCTION_NAME.equals(functionName)) {
            return;
        }
        PlatformObject node = objectManager.tree().findByPath(objectPath).orElse(null);
        if (node == null) {
            return;
        }
        FunctionDescriptor descriptor = node.functions().get(functionName);
        ExecuteQueryPathResolver.tryResolve(objectManager, objectPath, descriptor)
                .ifPresent(structureService::ensureDataSourceStructure);
    }

    private record ResolvedInvocation(
            FunctionHandler handler,
            FunctionDescriptor descriptor,
            DataRecord resolvedInput,
            String appId,
            List<String> invokeRoles,
            String owner,
            boolean runAs
    ) {
    }

    /**
     * Prefer the latest deployed application-function input schema when present so a redeploy
     * that relaxes required fields takes effect without waiting for tree {@code functions_json}
     * to be rewritten (ensureDescriptor historically only inserted missing descriptors).
     */
    private DataRecord resolveInput(
            ApplicationFunctionHandler.DeployedFunction deployed,
            DataRecordPayloadRequest input,
            FunctionDescriptor descriptor
    ) {
        DataSchema schema = deployed != null
                ? readInputSchemaJson(deployed.inputSchemaJson())
                : (descriptor != null
                        ? descriptor.inputSchema()
                        : DataSchema.builder("voidInput").build());
        return FunctionInputSchema.apply(schema, input);
    }

    private DataSchema readInputSchemaJson(String json) {
        try {
            return objectMapper.readValue(json, DataSchema.class);
        } catch (Exception ex) {
            throw new IllegalStateException("Invalid deployed input schema JSON", ex);
        }
    }
}
