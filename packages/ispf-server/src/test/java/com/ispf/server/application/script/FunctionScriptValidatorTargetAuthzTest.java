package com.ispf.server.application.script;

import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FunctionScriptValidatorTargetAuthzTest {

    private final FunctionScriptValidator validator = new FunctionScriptValidator(new ObjectMapper());
    private final ObjectManager objectManager = Mockito.mock(ObjectManager.class);

    @Test
    void rejectsStaticInvokeFunctionWhenCheckerDeniesTarget() {
        String body = """
                {
                  "steps": [
                    {
                      "type": "invoke_function",
                      "var": "res",
                      "objectPath": "root.platform.data-sources.demo",
                      "functionName": "execute_query",
                      "input": {}
                    }
                  ]
                }
                """;
        FunctionScriptValidator.InvokeTargetAccessChecker deny = (targetPath, fnName) -> {
            throw new SecurityException("denied: " + targetPath + "." + fnName);
        };

        assertThatThrownBy(() -> validator.validateResolvedTargets(
                body,
                "root.platform.devices.dev1",
                objectManager,
                deny
        ))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("root.platform.data-sources.demo.execute_query");
    }

    @Test
    void rejectsNestedInvokeInsideBranchWhenCheckerDeniesTarget() {
        String body = """
                {
                  "steps": [
                    {
                      "type": "if",
                      "condition": "true",
                      "then": [
                        {
                          "type": "invoke",
                          "objectPath": "self",
                          "functionName": "adminOnly",
                          "input": {}
                        }
                      ]
                    }
                  ]
                }
                """;
        FunctionScriptValidator.InvokeTargetAccessChecker checkHostResolved = (targetPath, fnName) -> {
            if ("root.platform.devices.dev1".equals(targetPath) && "adminOnly".equals(fnName)) {
                throw new SecurityException("denied self target");
            }
        };

        assertThatThrownBy(() -> validator.validateResolvedTargets(
                body,
                "root.platform.devices.dev1",
                objectManager,
                checkHostResolved
        ))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("denied self target");
    }

    @Test
    void skipsDynamicTemplateTargetsAtSaveTimeAndDefersToRuntime() {
        String body = """
                {
                  "steps": [
                    {
                      "type": "invoke_function",
                      "var": "res",
                      "objectPath": "${input.target}",
                      "functionName": "execute_query",
                      "input": {}
                    },
                    {
                      "type": "invoke_function",
                      "var": "res2",
                      "ref": "root.platform.devices.dev1/fn/run"
                    }
                  ]
                }
                """;
        FunctionScriptValidator.InvokeTargetAccessChecker failIfCalled = (targetPath, fnName) -> {
            throw new AssertionError("Should skip dynamic/ref target at save time: " + targetPath);
        };

        assertThatCode(() -> validator.validateResolvedTargets(
                body,
                "root.platform.devices.dev1",
                objectManager,
                failIfCalled
        )).doesNotThrowAnyException();
    }
}
