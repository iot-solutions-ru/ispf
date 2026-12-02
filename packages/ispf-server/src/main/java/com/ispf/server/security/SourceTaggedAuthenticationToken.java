package com.ispf.server.security;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;

import java.util.Collection;
import java.util.Objects;

/**
 * Authenticated token that records which server-side mechanism created it. Audit reads the source
 * from here instead of from request headers, which the client controls. Behaves exactly like
 * {@link UsernamePasswordAuthenticationToken} for authorization.
 */
public final class SourceTaggedAuthenticationToken extends UsernamePasswordAuthenticationToken {

    private static final long serialVersionUID = 1L;

    public enum Source {
        /** Session or federation bearer token from {@code platform_auth_sessions}. */
        SESSION_TOKEN,
        /** Local {@code X-ISPF-Role} simulation or the configured local default role. */
        ROLE_HEADER,
        /** Delegated principal installed after a federation on-behalf-of check passed. */
        FEDERATION_ON_BEHALF
    }

    private final Source source;

    public SourceTaggedAuthenticationToken(
            Source source,
            Object principal,
            Object credentials,
            Collection<? extends GrantedAuthority> authorities
    ) {
        super(principal, credentials, authorities);
        this.source = Objects.requireNonNull(source, "source");
    }

    public Source source() {
        return source;
    }

    @Override
    public boolean equals(Object obj) {
        return super.equals(obj)
                && obj instanceof SourceTaggedAuthenticationToken other
                && source == other.source;
    }

    @Override
    public int hashCode() {
        return 31 * super.hashCode() + source.hashCode();
    }
}
