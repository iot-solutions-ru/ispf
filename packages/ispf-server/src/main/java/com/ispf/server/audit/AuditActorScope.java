package com.ispf.server.audit;

import org.springframework.security.core.Authentication;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Marks the current thread as running a platform agent tool, so changes it makes are attributed to
 * {@link AuditActorKind#AI_AGENT}. Set only by server code on the agent execution path; nothing a
 * client sends can open this scope.
 */
public final class AuditActorScope {

    public static final String CHANNEL_MCP = "mcp";
    public static final String CHANNEL_AGENT = "agent";
    public static final String CHANNEL_SOLUTION_GENERATOR = "solution_generator";

    private static final ThreadLocal<AgentInvocation> CURRENT = new ThreadLocal<>();

    private AuditActorScope() {
    }

    public record AgentInvocation(
            String channel,
            String sessionId,
            String toolName,
            Authentication authentication
    ) {
    }

    public static Optional<AgentInvocation> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    /**
     * Runs {@code body} as an agent invocation. An enclosing invocation wins, so an MCP call that goes
     * through the shared tool registry keeps channel {@code mcp}.
     */
    public static <T, E extends Exception> T callAsAgent(
            AgentInvocation invocation,
            ThrowingSupplier<T, E> body
    ) throws E {
        if (CURRENT.get() != null) {
            return body.get();
        }
        CURRENT.set(invocation);
        try {
            return body.get();
        } finally {
            CURRENT.remove();
        }
    }

    public static <T> T supplyAsAgent(AgentInvocation invocation, Supplier<T> body) {
        return callAsAgent(invocation, body::get);
    }

    @FunctionalInterface
    public interface ThrowingSupplier<T, E extends Exception> {
        T get() throws E;
    }
}
