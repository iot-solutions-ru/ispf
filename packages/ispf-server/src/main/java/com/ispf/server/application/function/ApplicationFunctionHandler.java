package com.ispf.server.application.function;

import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.model.DataRecord;
import com.ispf.server.function.FunctionHandler;
import com.ispf.server.object.ObjectManager;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(0)
public class ApplicationFunctionHandler implements FunctionHandler {

    private final ApplicationFunctionStore store;
    private final ApplicationFunctionRuntime runtime;
    private final ObjectManager objectManager;

    public ApplicationFunctionHandler(
            ApplicationFunctionStore store,
            ApplicationFunctionRuntime runtime,
            ObjectManager objectManager
    ) {
        this.store = store;
        this.runtime = runtime;
        this.objectManager = objectManager;
    }

    @Override
    public boolean supports(String objectPath, String functionName) {
        FunctionDescriptor treeFn = objectManager.tree().findByPath(objectPath)
                .map(node -> node.functions().get(functionName))
                .orElse(null);
        if (treeFn != null && treeFn.hasJavaBody()) {
            return false;
        }
        return store.findLatest(objectPath, functionName).isPresent();
    }

    @Override
    public DataRecord invoke(String objectPath, String functionName, DataRecord input) {
        return invoke(objectPath, functionName, input, false);
    }

    public DataRecord invoke(String objectPath, String functionName, DataRecord input, boolean joinTransaction) {
        return store.findLatestByTreeFunctionPath(objectPath)
                .map(fn -> joinTransaction
                        ? runtime.invokeInCurrentTransaction(fn.objectPath(), fn.functionName(), input)
                        : runtime.invoke(fn.objectPath(), fn.functionName(), input))
                .orElseGet(() -> joinTransaction
                        ? runtime.invokeInCurrentTransaction(objectPath, functionName, input)
                        : runtime.invoke(objectPath, functionName, input));
    }

    public record DeployedFunction(
            java.util.UUID id,
            String appId,
            String objectPath,
            String functionName,
            String version,
            String sourceType,
            String sourceBody,
            String inputSchemaJson,
            String outputSchemaJson,
            String owner,
            boolean runAs
    ) {
        public DeployedFunction(
                java.util.UUID id,
                String appId,
                String objectPath,
                String functionName,
                String version,
                String sourceType,
                String sourceBody,
                String inputSchemaJson,
                String outputSchemaJson
        ) {
            this(
                    id,
                    appId,
                    objectPath,
                    functionName,
                    version,
                    sourceType,
                    sourceBody,
                    inputSchemaJson,
                    outputSchemaJson,
                    null,
                    false
            );
        }

        public DeployedFunction withAuthz(String nextOwner, boolean nextRunAs) {
            return new DeployedFunction(
                    id,
                    appId,
                    objectPath,
                    functionName,
                    version,
                    sourceType,
                    sourceBody,
                    inputSchemaJson,
                    outputSchemaJson,
                    nextOwner,
                    nextRunAs
            );
        }
    }
}
