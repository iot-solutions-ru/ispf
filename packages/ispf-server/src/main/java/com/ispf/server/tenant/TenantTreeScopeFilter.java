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

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        ObjectTreeTenantContext.Scope previous = ObjectTreeTenantContext.set(resolveScope());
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
        return tenantId
                .map(ObjectTreeTenantContext.Scope::tenant)
                .orElseGet(ObjectTreeTenantContext.Scope::unscoped);
    }
}
