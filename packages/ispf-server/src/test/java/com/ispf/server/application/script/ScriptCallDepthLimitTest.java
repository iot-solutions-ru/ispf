package com.ispf.server.application.script;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScriptCallDepthLimitTest {

    @Test
    void depthUpToTheLimitIsAllowedAndOneMoreFails() {
        assertThatCode(() -> ScriptExecutionContext.requireCallDepthWithinLimit(0)).doesNotThrowAnyException();
        assertThatCode(() -> ScriptExecutionContext.requireCallDepthWithinLimit(ScriptExecutionContext.MAX_CALL_DEPTH))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> ScriptExecutionContext.requireCallDepthWithinLimit(
                ScriptExecutionContext.MAX_CALL_DEPTH + 1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("call depth");
    }
}
