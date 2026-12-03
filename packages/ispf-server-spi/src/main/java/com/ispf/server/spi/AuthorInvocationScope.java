package com.ispf.server.spi;

import java.util.concurrent.Callable;

/**
 * Executes an action under the active authenticated principal (when present) or under the stored
 * author principal of a user-authored artifact (workflow, schedule, binding rule, correlator).
 * Keeps Spring Security out of {@code ispf-server-spi} and {@code ispf-server-workflow}.
 */
public interface AuthorInvocationScope {

    /**
     * Server-assigned owner for artifacts created by platform code with no authenticated caller and for
     * pre-V104 artifacts backfilled on upgrade. It can never be a login name (usernames match
     * {@code [a-z0-9._-]}) and the server never copies it from a request, bundle, blueprint or import payload.
     */
    String SYSTEM_OWNER = "ispf:system";

    /** Prefix reserved for server-assigned principals; never accepted as an artifact owner from a caller. */
    String RESERVED_PRINCIPAL_PREFIX = "ispf:";

    static boolean isSystemOwner(String owner) {
        return owner != null && SYSTEM_OWNER.equals(owner.trim());
    }

    /**
     * Owner to record when an artifact is created or changed now: the authenticated caller; otherwise
     * {@code existingOwner} when present; otherwise {@link #SYSTEM_OWNER} for platform code (no principal
     * bound, or the system principal); otherwise {@code null}. Never derived from a request payload.
     */
    String ownerForWrite(String existingOwner);

    /**
     * Runs {@code action} under the stored {@code author} principal for background triggers,
     * or under the active caller principal when an authenticated caller is already bound.
     */
    <T> T callAsCallerOrAuthor(String author, String contextObjectPath, Callable<T> action) throws Exception;

    /**
     * Runs {@code action} strictly under the stored {@code author} principal (never inheriting system trust).
     */
    <T> T callAsAuthor(String author, String contextObjectPath, Callable<T> action) throws Exception;

    /**
     * Returns the authenticated caller username, or {@code null} when unauthenticated.
     */
    String currentAuthorName();

    /**
     * Rejects modification of an admin-owned or protected artifact by a non-admin caller.
     */
    void requireCanModifyOwned(String existingOwner, String artifactKind, String targetPath);

    /**
     * Rejects non-admin attempts to forge/set an explicit {@code owner} value.
     */
    boolean isGlobalAdminCaller();

    /**
     * Returns true when {@code owner} resolves to a global admin user.
     */
    boolean isAdminOwner(String owner);
}
