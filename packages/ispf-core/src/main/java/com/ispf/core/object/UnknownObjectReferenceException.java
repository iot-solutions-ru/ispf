package com.ispf.core.object;

/**
 * A request or automation definition references an object that does not exist or is not visible to the caller's
 * scope. Both cases are indistinguishable by design; the HTTP layer reports them as 404, exactly like
 * {@link ObjectNotFoundException}. It stays an {@link IllegalArgumentException} for service-level callers.
 */
public class UnknownObjectReferenceException extends IllegalArgumentException {

    private final String path;

    public UnknownObjectReferenceException(String path) {
        super("Unknown object: " + path);
        this.path = path;
    }

    public String path() {
        return path;
    }
}
