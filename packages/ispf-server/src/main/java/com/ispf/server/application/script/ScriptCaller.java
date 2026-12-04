package com.ispf.server.application.script;

import com.ispf.server.function.FunctionInvocationScope;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.security.SystemOwnerAuthenticationToken;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The signed-in caller of a script, taken from the invocation frame's original principal
 * (before {@code runAs}) or, when no frame is open, from the security context.
 * A schedule or other artifact that runs as its owner uses a synthetic principal
 * ({@code author-scope} / {@code run-as} credentials, or {@link SystemOwnerAuthenticationToken});
 * that is not a signed-in caller.
 */
final class ScriptCaller {

    private ScriptCaller() {
    }

    static Map<String, Object> current() {
        return describe(authentication());
    }

    static Authentication authentication() {
        var frame = FunctionInvocationScope.currentFrame();
        if (frame.isPresent()) {
            Object origin = frame.get().originPrincipal();
            return origin instanceof Authentication auth ? auth : null;
        }
        return SecurityContextHolder.getContext().getAuthentication();
    }

    static Map<String, Object> describe(Authentication auth) {
        Map<String, Object> caller = new LinkedHashMap<>();
        if (!isSignedInCaller(auth)) {
            caller.put("username", "");
            caller.put("roles", List.of());
            caller.put("authenticated", false);
            return caller;
        }
        caller.put("username", auth.getName() == null ? "" : auth.getName());
        caller.put("roles", roleNames(auth));
        caller.put("authenticated", true);
        return caller;
    }

    static boolean isSignedInCaller(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return false;
        }
        if (auth instanceof SystemOwnerAuthenticationToken) {
            return false;
        }
        Object credentials = auth.getCredentials();
        return !AuthorPrincipalResolver.AUTHOR_SCOPE_CREDENTIAL.equals(credentials)
                && !AuthorPrincipalResolver.RUN_AS_CREDENTIAL.equals(credentials);
    }

    static List<String> roleNames(Authentication auth) {
        Set<String> roles = new LinkedHashSet<>();
        if (auth.getAuthorities() == null) {
            return List.of();
        }
        for (GrantedAuthority authority : auth.getAuthorities()) {
            if (authority == null || authority.getAuthority() == null) {
                continue;
            }
            String value = authority.getAuthority();
            if (value.startsWith("ROLE_") && value.length() > "ROLE_".length()) {
                roles.add(value.substring("ROLE_".length()));
            }
        }
        return List.copyOf(roles);
    }
}
