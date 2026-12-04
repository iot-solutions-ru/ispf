package com.ispf.server.security;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;

import java.util.Collection;

/**
 * Principal for artifacts owned by {@link com.ispf.server.spi.AuthorInvocationScope#SYSTEM_OWNER}. Only
 * {@link AuthorPrincipalResolver} creates it; platform-context checks test the type, never the name, so an
 * external identity whose subject happens to read {@code ispf:system} is not treated as the platform.
 */
public final class SystemOwnerAuthenticationToken extends UsernamePasswordAuthenticationToken {

    SystemOwnerAuthenticationToken(String name, Collection<? extends GrantedAuthority> authorities) {
        super(name, AuthorPrincipalResolver.AUTHOR_SCOPE_CREDENTIAL, authorities);
    }
}
