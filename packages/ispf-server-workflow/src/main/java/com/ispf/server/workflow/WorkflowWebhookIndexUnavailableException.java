package com.ispf.server.workflow;

/**
 * The webhook slug check could not run (tree scan or cluster lease table failed), so a write that would claim a
 * slug is refused. Mapped to HTTP 503 by {@code ApiExceptionHandler}.
 */
public final class WorkflowWebhookIndexUnavailableException extends RuntimeException {

    public WorkflowWebhookIndexUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
