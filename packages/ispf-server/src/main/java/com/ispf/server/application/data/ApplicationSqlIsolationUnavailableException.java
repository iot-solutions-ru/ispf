package com.ispf.server.application.data;

/** Application SQL is refused because its confined database login could not be prepared (HTTP 503). */
public class ApplicationSqlIsolationUnavailableException extends RuntimeException {

    public ApplicationSqlIsolationUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
