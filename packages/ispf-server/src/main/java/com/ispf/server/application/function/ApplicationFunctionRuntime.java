package com.ispf.server.application.function;

import tools.jackson.databind.ObjectMapper;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.server.application.budget.ApplicationExecutionBudgets;
import com.ispf.server.application.data.ApplicationDataStore;
import com.ispf.server.application.data.ApplicationSchemaSession;
import com.ispf.server.application.data.ApplicationSchemaSupport;
import com.ispf.server.application.data.ApplicationSqlSandbox;
import com.ispf.server.application.script.FunctionScriptEngine;
import com.ispf.server.application.script.FunctionScriptJdbcScope;
import com.ispf.server.application.script.FunctionSignatureVerifier;
import com.ispf.server.application.script.ScriptExecutionContext;
import com.ispf.server.application.script.SignaturePolicy;
import com.ispf.server.binding.BindingRefreshAfterCommit;
import com.ispf.server.function.FunctionInvocationScope;
import com.ispf.server.function.FunctionService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

@Service
public class ApplicationFunctionRuntime {

    private final ApplicationFunctionStore store;
    private final FunctionScriptEngine scriptEngine;
    private final ApplicationDataStore dataStore;
    private final ApplicationSchemaSession schemaSession;
    private final ObjectManager objectManager;
    private final ObjectMapper objectMapper;
    private final BindingRefreshAfterCommit bindingRefreshAfterCommit;
    private final TenantLocalDataAccessGuard tenantLocalDataAccessGuard;
    private final FunctionSignatureVerifier signatureVerifier;
    private final ApplicationSqlSandbox sqlSandbox;
    private final ApplicationExecutionBudgets executionBudgets;
    private final ObjectProvider<FunctionService> functionServiceProvider;

    public ApplicationFunctionRuntime(
            ApplicationFunctionStore store,
            FunctionScriptEngine scriptEngine,
            ApplicationDataStore dataStore,
            ApplicationSchemaSession schemaSession,
            ObjectManager objectManager,
            ObjectMapper objectMapper,
            BindingRefreshAfterCommit bindingRefreshAfterCommit,
            TenantLocalDataAccessGuard tenantLocalDataAccessGuard,
            FunctionSignatureVerifier signatureVerifier,
            ApplicationSqlSandbox sqlSandbox,
            ApplicationExecutionBudgets executionBudgets
    ) {
        this(
                store,
                scriptEngine,
                dataStore,
                schemaSession,
                objectManager,
                objectMapper,
                bindingRefreshAfterCommit,
                tenantLocalDataAccessGuard,
                signatureVerifier,
                sqlSandbox,
                executionBudgets,
                null
        );
    }

    @Autowired
    public ApplicationFunctionRuntime(
            ApplicationFunctionStore store,
            FunctionScriptEngine scriptEngine,
            ApplicationDataStore dataStore,
            ApplicationSchemaSession schemaSession,
            ObjectManager objectManager,
            ObjectMapper objectMapper,
            BindingRefreshAfterCommit bindingRefreshAfterCommit,
            TenantLocalDataAccessGuard tenantLocalDataAccessGuard,
            FunctionSignatureVerifier signatureVerifier,
            ApplicationSqlSandbox sqlSandbox,
            ApplicationExecutionBudgets executionBudgets,
            @Lazy ObjectProvider<FunctionService> functionServiceProvider
    ) {
        this.executionBudgets = executionBudgets;
        this.store = store;
        this.scriptEngine = scriptEngine;
        this.dataStore = dataStore;
        this.schemaSession = schemaSession;
        this.objectManager = objectManager;
        this.objectMapper = objectMapper;
        this.bindingRefreshAfterCommit = bindingRefreshAfterCommit;
        this.tenantLocalDataAccessGuard = tenantLocalDataAccessGuard;
        this.signatureVerifier = signatureVerifier;
        this.sqlSandbox = sqlSandbox;
        this.functionServiceProvider = functionServiceProvider;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public DataRecord invoke(String objectPath, String functionName, DataRecord input) {
        return invokeInternal(objectPath, functionName, input);
    }

    /**
     * Same as {@link #invoke} but joins the caller's transaction (solution tests with outer rollback).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public DataRecord invokeInCurrentTransaction(String objectPath, String functionName, DataRecord input) {
        return invokeInternal(objectPath, functionName, input);
    }

    private DataRecord invokeInternal(String objectPath, String functionName, DataRecord input) {
        ScriptExecutionContext.requireCallDepthWithinLimit(FunctionInvocationScope.currentCallDepth());

        // selectMany/exec always run against an internal app schema on the platform DB.
        tenantLocalDataAccessGuard.requireExternalDataAccess();

        ApplicationFunctionHandler.DeployedFunction deployed = store.findLatest(objectPath, functionName)
                .orElseThrow(() -> new IllegalStateException("Deployed function missing: " + functionName));
        SignaturePolicy.require(deployed.sourceBody(), input, signatureVerifier);

        ensureDescriptor(objectPath, functionName, deployed);

        DataSchema outputSchema = readSchema(deployed.outputSchemaJson());
        String schemaName = resolveSchemaName(deployed.appId());
        String callerAppId = deployed.appId() == null ? "" : deployed.appId();
        ScriptExecutionContext context = new ScriptExecutionContext() {
            @Override
            public String callerObjectPath() {
                return objectPath;
            }

            @Override
            public String appId() {
                return callerAppId;
            }

            @Override
            public DataRecord invokeFunction(String nestedPath, String nestedName, Map<String, Object> nestedInput) {
                FunctionService functions = functionServiceProvider != null
                        ? functionServiceProvider.getIfAvailable()
                        : null;
                if (functions != null) {
                    var payload = new com.ispf.server.api.dto.DataRecordPayloadRequest(
                            null,
                            nestedInput != null ? java.util.List.of(nestedInput) : java.util.List.of()
                    );
                    boolean inTx = TransactionSynchronizationManager.isActualTransactionActive();
                    return FunctionInvocationScope.callNested(nestedPath, nestedName, () -> inTx
                            ? functions.invokeInCurrentTransaction(nestedPath, nestedName, payload)
                            : functions.invoke(nestedPath, nestedName, payload));
                }
                ApplicationFunctionHandler.DeployedFunction nested = store.findLatest(nestedPath, nestedName)
                        .orElseThrow(() -> new IllegalStateException("Deployed function missing: " + nestedName));
                DataSchema nestedInputSchema = readSchema(nested.inputSchemaJson());
                DataRecord nestedRecord = DataRecord.single(
                        nestedInputSchema,
                        nestedInput != null ? nestedInput : Map.of()
                );
                return FunctionInvocationScope.callNested(nestedPath, nestedName,
                        () -> invokeInternal(nestedPath, nestedName, nestedRecord));
            }
        };

        DataRecord output = executionBudgets.callFunction(callerAppId.isEmpty() ? objectPath : callerAppId, () -> {
            DataRecord[] outputHolder = new DataRecord[1];
            sqlSandbox.run(schemaName, jdbc -> FunctionScriptJdbcScope.runOnPlatformDatabase(
                    jdbc,
                    () -> outputHolder[0] = switch (deployed.sourceType()) {
                        case "script" -> scriptEngine.execute(
                                deployed.sourceBody(),
                                input,
                                outputSchema,
                                context
                        );
                        default -> throw new IllegalStateException(
                                "Unsupported source type: " + deployed.sourceType());
                    }
            ));
            return outputHolder[0];
        });
        bindingRefreshAfterCommit.scheduleRefreshAfterFunction(objectPath, functionName);
        return output;
    }

    private String resolveSchemaName(String appId) {
        return dataStore.findApp(appId)
                .map(app -> String.valueOf(app.get("schema_name")))
                .filter(name -> name != null && !name.isBlank() && !"null".equals(name))
                .orElse(ApplicationSchemaSupport.defaultSchemaName(appId));
    }

    private void ensureDescriptor(String objectPath, String functionName, ApplicationFunctionHandler.DeployedFunction deployed) {
        schemaSession.runWithPlatformCatalog(() -> {
            var node = objectManager.require(objectPath);
            DataSchema inputSchema = readSchema(deployed.inputSchemaJson());
            DataSchema outputSchema = readSchema(deployed.outputSchemaJson());
            FunctionDescriptor existing = node.functions().get(functionName);
            // A tree descriptor with its own body is what FunctionService executes, so the deployed row's
            // elevation must never be copied onto it; a body-less mirror takes the deployed row's authz exactly.
            boolean treeBodyExecutes = existing != null
                    && (existing.hasExpressionBody() || existing.hasScriptBody() || existing.hasJavaBody()
                    || existing.hasObjectQueryBody() || existing.hasPulseBody());
            String desiredOwner = treeBodyExecutes ? existing.owner() : deployed.owner();
            boolean desiredRunAs = treeBodyExecutes ? existing.runAs() : deployed.runAs();
            // Preserve ACL and script metadata from the tree. Replacing with the 4-arg
            // constructor wiped invokeRoles (and source*) whenever store/tree schemas diverged.
            FunctionDescriptor desired = existing == null
                    ? new FunctionDescriptor(
                            functionName,
                            "Application function " + functionName,
                            inputSchema,
                            outputSchema,
                            null,
                            null,
                            null,
                            null,
                            java.util.List.of(),
                            deployed.owner(),
                            deployed.runAs()
                    )
                    : new FunctionDescriptor(
                            functionName,
                            existing.description() != null && !existing.description().isBlank()
                                    ? existing.description()
                                    : "Application function " + functionName,
                            inputSchema,
                            outputSchema,
                            existing.sourceType(),
                            existing.sourceBody(),
                            existing.dataSourcePath(),
                            existing.version(),
                            existing.invokeRoles(),
                            desiredOwner,
                            desiredRunAs
                    );
            if (existing == null || !schemasEqual(existing.inputSchema(), inputSchema)
                    || !schemasEqual(existing.outputSchema(), outputSchema)
                    || !Objects.equals(existing.owner(), desiredOwner)
                    || existing.runAs() != desiredRunAs) {
                node.addFunction(desired);
                objectManager.persistNodeTree(objectPath);
            }
        });
    }

    private static boolean schemasEqual(DataSchema left, DataSchema right) {
        if (left == right) {
            return true;
        }
        if (left == null || right == null) {
            return false;
        }
        // DataSchema is not a value-equals type; compare name + field definitions.
        return Objects.equals(left.name(), right.name())
                && left.fields().equals(right.fields());
    }

    private DataSchema readSchema(String json) {
        try {
            return objectMapper.readValue(json, DataSchema.class);
        } catch (Exception ex) {
            throw new IllegalStateException("Invalid function schema JSON", ex);
        }
    }

    public static Map<String, Object> rowAsMap(DataRecord record) {
        if (record == null || record.rowCount() == 0) {
            return new LinkedHashMap<>();
        }
        return new LinkedHashMap<>(record.firstRow());
    }

    public static String errorCode(Map<String, Object> row) {
        Object value = row.get("error_code");
        return value == null ? "OK" : String.valueOf(value);
    }
}
