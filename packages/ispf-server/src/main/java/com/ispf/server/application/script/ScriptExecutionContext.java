package com.ispf.server.application.script;

import com.ispf.core.model.DataRecord;

import java.util.Map;

public interface ScriptExecutionContext {

    /**
     * Maximum number of nested function-call frames
     * ({@link com.ispf.server.function.FunctionInvocationScope#currentCallDepth()}) under one
     * top-level invocation. The top-level call has depth 0; each nested call adds one.
     */
    int MAX_CALL_DEPTH = 8;

    /** Single depth rule for every invocation path: depth {@code MAX_CALL_DEPTH} is allowed, one more is not. */
    static void requireCallDepthWithinLimit(int callDepth) {
        if (callDepth > MAX_CALL_DEPTH) {
            throw new IllegalStateException("Function call depth exceeded limit of " + MAX_CALL_DEPTH);
        }
    }

    default String callerObjectPath() {
        return "";
    }

    default String appId() {
        return "";
    }

    DataRecord invokeFunction(String objectPath, String functionName, Map<String, Object> input);
}
