package com.ispf.server.tenant;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.server.config.IspfRoles;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

/**
 * Binds {@link ObjectTreeTenantContext} for the duration of an HTTP request based on the
 * authenticated principal's resolved tenant. Always active regardless of PostgreSQL RLS flags.
 */
public class TenantTreeScopeFilter extends OncePerRequestFilter {

    private final TenantScopeService tenantScopeService;

    public TenantTreeScopeFilter(TenantScopeService tenantScopeService) {
        this.tenantScopeService = tenantScopeService;
    }

    /** SSE / DeferredResult / Callable responses are written on the ASYNC dispatch, which must be scoped too. */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        ObjectTreeTenantContext.Scope scope;
        try {
            scope = resolveScope();
        } catch (TenantScopeDeniedException denied) {
            if (isAlwaysAllowed(requestPath(request))) {
                scope = ObjectTreeTenantContext.Scope.globalPlatform();
            } else {
                response.sendError(HttpServletResponse.SC_FORBIDDEN, "Tenant assignment required");
                return;
            }
        } catch (TenantDirectoryUnavailableException unavailable) {
            if (isAlwaysAllowed(requestPath(request))) {
                scope = ObjectTreeTenantContext.Scope.globalPlatform();
            } else {
                response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Tenant directory unavailable");
                return;
            }
        }
        ObjectTreeTenantContext.Scope previous = ObjectTreeTenantContext.set(scope);
        try {
            filterChain.doFilter(request, response);
        } finally {
            ObjectTreeTenantContext.restore(previous);
        }
    }

    ObjectTreeTenantContext.Scope resolveScope() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return ObjectTreeTenantContext.Scope.unscoped();
        }
        if (IspfRoles.isGlobalAdmin(authentication)) {
            return ObjectTreeTenantContext.Scope.unscoped();
        }
        Optional<String> tenantId = tenantScopeService.resolveTenantId(authentication);
        if (tenantId.isPresent()) {
            try {
                return ObjectTreeTenantContext.Scope.tenant(tenantId.get());
            } catch (IllegalArgumentException invalidTenantId) {
                throw new TenantScopeDeniedException();
            }
        }
        if (tenantScopeService.isTenantIsolationEnforced()) {
            throw new TenantScopeDeniedException();
        }
        return ObjectTreeTenantContext.Scope.unscoped();
    }

    private static String requestPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (uri != null && contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }

    static boolean isAlwaysAllowed(String uri) {
        if (uri == null) {
            return false;
        }
        return uri.startsWith("/api/v1/auth/")
                || uri.equals("/api/v1/info")
                || uri.startsWith("/actuator/");
    }

    static final class TenantScopeDeniedException extends RuntimeException {
        TenantScopeDeniedException() {
            super("Tenant assignment required", null, false, false);
        }
    }
}
