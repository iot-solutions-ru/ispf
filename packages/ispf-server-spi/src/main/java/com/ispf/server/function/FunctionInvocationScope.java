package com.ispf.server.function;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Thread-scoped invocation frame stack tracking active principal, original caller principal,
 * nested call depth, and explicit {@code runAs} privilege elevation.
 *
 * <p>Nesting ({@link #callNested}) preserves the active principal and NEVER grants privilege
 * elevation on its own. Elevation happens ONLY via {@link #callRunAs} for admin-owned functions
 * explicitly flagged {@code runAs=true}.
 */
public final class FunctionInvocationScope {

    public record Frame(
            Object activePrincipal,
            Object originPrincipal,
            boolean nested,
            boolean runAsElevated,
            String runAsOwner,
            String functionPath,
            String functionName,
            int callDepth
    ) {
    }

    private static final ThreadLocal<Deque<Frame>> FRAMES = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Integer> SYSTEM_TRUSTED_DEPTH = ThreadLocal.withInitial(() -> 0);

    private FunctionInvocationScope() {
    }

    public static Optional<Frame> currentFrame() {
        Deque<Frame> stack = FRAMES.get();
        return stack.isEmpty() ? Optional.empty() : Optional.of(stack.peek());
    }

    public static boolean isNested() {
        Deque<Frame> stack = FRAMES.get();
        return !stack.isEmpty() && stack.peek().nested();
    }

    public static boolean isRunAsElevated() {
        Deque<Frame> stack = FRAMES.get();
        return !stack.isEmpty() && stack.peek().runAsElevated();
    }

    public static int currentCallDepth() {
        Deque<Frame> stack = FRAMES.get();
        return stack.isEmpty() ? 0 : stack.peek().callDepth();
    }

    public static Object currentPrincipal() {
        Deque<Frame> stack = FRAMES.get();
        return stack.isEmpty() ? null : stack.peek().activePrincipal();
    }

    public static Object originPrincipal() {
        Deque<Frame> stack = FRAMES.get();
        return stack.isEmpty() ? null : stack.peek().originPrincipal();
    }

    public static boolean isSystemTrusted() {
        return SYSTEM_TRUSTED_DEPTH.get() > 0;
    }

    public static <T> T callWithPrincipal(Object principal, Supplier<T> action) {
        return callWithPrincipal(principal, null, null, action);
    }

    public static <T> T callWithPrincipal(
            Object principal,
            String functionPath,
            String functionName,
            Supplier<T> action
    ) {
        Deque<Frame> stack = FRAMES.get();
        Frame outer = stack.peek();
        Object origin = outer != null && outer.originPrincipal() != null
                ? outer.originPrincipal()
                : principal;
        boolean nested = outer != null && outer.nested();
        int depth = outer != null ? outer.callDepth() : 0;
        return pushAndCall(
                new Frame(principal, origin, nested, false, null, functionPath, functionName, depth),
                action
        );
    }

    public static void runWithPrincipal(Object principal, Runnable action) {
        callWithPrincipal(principal, () -> {
            action.run();
            return null;
        });
    }

    public static <T> T callRunAs(
            Object elevatedPrincipal,
            Object originPrincipal,
            String runAsOwner,
            String functionPath,
            String functionName,
            Supplier<T> action
    ) {
        Deque<Frame> stack = FRAMES.get();
        Frame outer = stack.peek();
        Object origin = originPrincipal != null
                ? originPrincipal
                : (outer != null && outer.originPrincipal() != null ? outer.originPrincipal() : elevatedPrincipal);
        boolean nested = outer != null && outer.nested();
        int depth = outer != null ? outer.callDepth() : 0;
        return pushAndCall(
                new Frame(elevatedPrincipal, origin, nested, true, runAsOwner, functionPath, functionName, depth),
                action
        );
    }

    public static <T> T callNested(Supplier<T> action) {
        return callNested(null, null, action);
    }

    public static <T> T callNested(String functionPath, String functionName, Supplier<T> action) {
        Deque<Frame> stack = FRAMES.get();
        Frame outer = stack.peek();
        Object active = outer != null ? outer.activePrincipal() : null;
        Object origin = outer != null ? outer.originPrincipal() : null;
        boolean elevated = outer != null && outer.runAsElevated();
        String runAsOwner = outer != null ? outer.runAsOwner() : null;
        int nextDepth = outer != null ? outer.callDepth() + 1 : 1;
        return pushAndCall(
                new Frame(active, origin, true, elevated, runAsOwner, functionPath, functionName, nextDepth),
                action
        );
    }

    public static void runNested(Runnable action) {
        callNested(() -> {
            action.run();
            return null;
        });
    }

    public static <T> T callSystemTrusted(Supplier<T> action) {
        SYSTEM_TRUSTED_DEPTH.set(SYSTEM_TRUSTED_DEPTH.get() + 1);
        try {
            return action.get();
        } finally {
            int depth = SYSTEM_TRUSTED_DEPTH.get() - 1;
            if (depth <= 0) {
                SYSTEM_TRUSTED_DEPTH.remove();
            } else {
                SYSTEM_TRUSTED_DEPTH.set(depth);
            }
        }
    }

    public static void runSystemTrusted(Runnable action) {
        callSystemTrusted(() -> {
            action.run();
            return null;
        });
    }

    private static <T> T pushAndCall(Frame frame, Supplier<T> action) {
        Deque<Frame> stack = FRAMES.get();
        stack.push(frame);
        try {
            return action.get();
        } finally {
            stack.pop();
            if (stack.isEmpty()) {
                FRAMES.remove();
            }
        }
    }
}
