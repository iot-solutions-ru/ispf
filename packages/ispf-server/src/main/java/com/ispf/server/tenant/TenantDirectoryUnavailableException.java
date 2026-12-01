package com.ispf.server.tenant;

/** The tenant table could not be read, so it is unknown whether tenant isolation applies (HTTP 503). */
public final class TenantDirectoryUnavailableException extends RuntimeException {

    public TenantDirectoryUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
