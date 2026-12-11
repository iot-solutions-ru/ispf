package com.ispf.server.workflow;

/**
 * Lets a bundle install store the {@code operatorAppId} it declares on a workflow.
 *
 * <p>The installer writes that variable from {@code deployWorkflow} before
 * {@code operatorUiSync} inserts the operator-app row. The declared id is also not always
 * the row's key: {@code plant-discrete} stores {@code plant-discrete} and its workflow names
 * {@code mes-platform}. Direct API writes do not enter this scope, so a missing id or another
 * tenant's id is still rejected.
 */
public final class OperatorAppInstallScope {

    private static final ThreadLocal<String> ALLOWED = new ThreadLocal<>();

    private OperatorAppInstallScope() {
    }

    public static void allow(String appId, Runnable action) {
        String normalized = appId == null ? "" : appId.trim();
        String previous = ALLOWED.get();
        ALLOWED.set(normalized);
        try {
            action.run();
        } finally {
            if (previous == null) {
                ALLOWED.remove();
            } else {
                ALLOWED.set(previous);
            }
        }
    }

    public static boolean accepts(String appId) {
        String allowed = ALLOWED.get();
        return allowed != null && !allowed.isEmpty() && allowed.equals(appId);
    }
}
