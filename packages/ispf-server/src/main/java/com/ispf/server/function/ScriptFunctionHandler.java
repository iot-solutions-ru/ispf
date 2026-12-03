package com.ispf.server.function;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.api.dto.DataRecordPayloadRequest;
import com.ispf.server.application.budget.ApplicationExecutionBudgets;
import com.ispf.server.application.data.ApplicationSchemaSession;
import com.ispf.server.application.function.ApplicationFunctionStore;
import com.ispf.server.application.script.FunctionScriptEngine;
import com.ispf.server.application.script.FunctionScriptJdbcScope;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.application.script.FunctionSignatureVerifier;
import com.ispf.server.application.script.ScriptExecutionContext;
import com.ispf.server.application.script.SignaturePolicy;
import com.ispf.server.binding.BindingRefreshAfterCommit;
import com.ispf.server.datasource.DataSourceSqlSession;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;

@Component
@Order(-1)
public class ScriptFunctionHandler implements FunctionHandler {

    private final ObjectManager objectManager;
    private final ApplicationFunctionStore applicationFunctionStore;
    private final FunctionScriptEngine scriptEngine;
    private final FunctionScriptValidator scriptValidator;
    private final ApplicationSchemaSession schemaSession;
    private final DataSourceSqlSession dataSourceSqlSession;
    private final FunctionService functionService;
    private final BindingRefreshAfterCommit bindingRefreshAfterCommit;
    private final TenantLocalDataAccessGuard tenantLocalDataAccessGuard;
    private final FunctionSignatureVerifier signatureVerifier;
    private final ApplicationExecutionBudgets executionBudgets;

    public ScriptFunctionHandler(
            ObjectManager objectManager,
            ApplicationFunctionStore applicationFunctionStore,
            FunctionScriptEngine scriptEngine,
            FunctionScriptValidator scriptValidator,
            ApplicationSchemaSession schemaSession,
            DataSourceSqlSession dataSourceSqlSession,
            @Lazy FunctionService functionService,
            BindingRefreshAfterCommit bindingRefreshAfterCommit,
            TenantLocalDataAccessGuard tenantLocalDataAccessGuard,
            FunctionSignatureVerifier signatureVerifier,
            ApplicationExecutionBudgets executionBudgets
    ) {
        this.executionBudgets = executionBudgets;
        this.objectManager = objectManager;
        this.applicationFunctionStore = applicationFunctionStore;
        this.scriptEngine = scriptEngine;
        this.scriptValidator = scriptValidator;
        this.schemaSession = schemaSession;
        this.dataSourceSqlSession = dataSourceSqlSession;
        this.functionService = functionService;
        this.bindingRefreshAfterCommit = bindingRefreshAfterCommit;
        this.tenantLocalDataAccessGuard = tenantLocalDataAccessGuard;
        this.signatureVerifier = signatureVerifier;
    }

    @Override
    public boolean supports(String objectPath, String functionName) {
        PlatformObject node = objectManager.tree().findByPath(objectPath).orElse(null);
        if (node == null) {
            return false;
        }
        FunctionDescriptor descriptor = node.functions().get(functionName);
        if (descriptor == null || !descriptor.hasScriptBody()) {
            return false;
        }
        // A deployed application function replaces the object script and runs in that application's schema.
        return applicationFunctionStore.findLatest(objectPath, functionName).isEmpty();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public DataRecord invoke(String objectPath, String functionName, DataRecord input) {
        return invokeInternal(objectPath, functionName, input);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public DataRecord invokeInCurrentTransaction(String objectPath, String functionName, DataRecord input) {
        return invokeInternal(objectPath, functionName, input);
    }

    private DataRecord invokeInternal(String objectPath, String functionName, DataRecord input) {
        FunctionDescriptor descriptor = schemaSession.callWithPlatformCatalog(() -> {
            PlatformObject node = objectManager.require(objectPath);
            FunctionDescriptor fn = node.functions().get(functionName);
            if (fn == null || !fn.hasScriptBody()) {
                throw new IllegalStateException("Script function not found: " + functionName);
            }
            return fn;
        });
        String dataSourcePath = descriptor.dataSourcePath();
        DataRecord[] outputHolder = new DataRecord[1];
        SignaturePolicy.require(descriptor.sourceBody(), input, signatureVerifier);
        Runnable execute = () -> outputHolder[0] = scriptEngine.execute(
                descriptor.sourceBody(),
                input,
                descriptor.outputSchema(),
                nestedContext(objectPath, functionName, 0)
        );
        executionBudgets.callFunction(objectPath, () -> {
            // A stored path stays on the descriptor, but it selects a connection only while the script has SQL.
            if (dataSourcePath != null && !dataSourcePath.isBlank()
                    && scriptValidator.containsSqlStep(descriptor.sourceBody())) {
                tenantLocalDataAccessGuard.requireAllowedDataSourcePath(dataSourcePath);
                dataSourceSqlSession.runWithDataSource(
                        dataSourcePath,
                        jdbc -> FunctionScriptJdbcScope.run(jdbc, execute)
                );
            } else {
                tenantLocalDataAccessGuard.requireExternalDataAccess();
                schemaSession.runWithPlatformCatalog(execute);
            }
            return null;
        });
        bindingRefreshAfterCommit.scheduleRefreshAfterFunction(objectPath, functionName);
        return outputHolder[0];
    }

    private ScriptExecutionContext nestedContext(String objectPath, String functionName, int depth) {
        return new ScriptExecutionContext() {
            @Override
            public String callerObjectPath() {
                return objectPath;
            }

            @Override
            public DataRecord invokeFunction(String nestedPath, String nestedName, Map<String, Object> nestedInput) {
                if (depth >= ScriptExecutionContext.MAX_CALL_DEPTH
                        || FunctionInvocationScope.currentCallDepth() >= ScriptExecutionContext.MAX_CALL_DEPTH) {
                    throw new IllegalStateException("Script function call depth exceeded");
                }
                DataRecordPayloadRequest payload = nestedInput != null
                        ? new DataRecordPayloadRequest(null, List.of(nestedInput))
                        : null;
                boolean inTx = TransactionSynchronizationManager.isActualTransactionActive();
                return FunctionInvocationScope.callNested(nestedPath, nestedName, () -> inTx
                        ? functionService.invokeInCurrentTransaction(nestedPath, nestedName, payload)
                        : functionService.invoke(nestedPath, nestedName, payload));
            }
        };
    }
}
