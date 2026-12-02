package com.ispf.server.tenant;

import com.ispf.core.object.ObjectTreeTenantContext;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantTreeScopeFilterTest {

    private final TenantScopeService scopeService = mock(TenantScopeService.class);
    private final TenantTreeScopeFilter filter = new TenantTreeScopeFilter(scopeService);

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        ObjectTreeTenantContext.clear();
    }

    @Test
    void globalAdminAndAnonymousStayUnscopedEvenWhenIsolationIsEnforced() throws Exception {
        when(scopeService.isTenantIsolationEnforced()).thenReturn(true);
        authenticate("admin", "ROLE_admin");
        assertThat(runAndCaptureScope("/api/v1/objects/root", 200).scope).isEqualTo(ObjectTreeTenantContext.Scope.unscoped());

        SecurityContextHolder.getContext().setAuthentication(
                new AnonymousAuthenticationToken("k", "anonymous", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));
        assertThat(runAndCaptureScope("/api/v1/info", 200).scope).isEqualTo(ObjectTreeTenantContext.Scope.unscoped());
    }

    @Test
    void tenantBoundUserGetsTenantScopeAndScopeIsClearedAfterTheRequest() throws Exception {
        authenticate("acme-op", "ROLE_operator");
        when(scopeService.resolveTenantId(any())).thenReturn(Optional.of("acme"));
        Captured captured = runAndCaptureScope("/api/v1/objects/root", 200);
        assertThat(captured.scope).isEqualTo(ObjectTreeTenantContext.Scope.tenant("acme"));
        assertThat(ObjectTreeTenantContext.current().isUnscoped()).isTrue();
    }

    @Test
    void nonAdminWithoutTenantIsDeniedWhenIsolationIsEnforced() throws Exception {
        authenticate("legacy-operator", "ROLE_operator");
        when(scopeService.resolveTenantId(any())).thenReturn(Optional.empty());
        when(scopeService.isTenantIsolationEnforced()).thenReturn(true);

        Captured captured = runAndCaptureScope("/api/v1/objects/root", 403);

        assertThat(captured.chainInvoked).isFalse();
        assertThat(ObjectTreeTenantContext.current().isUnscoped()).isTrue();
    }

    @Test
    void unreadableTenantDirectoryGives503NotForbidden() throws Exception {
        authenticate("legacy-operator", "ROLE_operator");
        when(scopeService.resolveTenantId(any())).thenReturn(Optional.empty());
        when(scopeService.isTenantIsolationEnforced())
                .thenThrow(new TenantDirectoryUnavailableException("db down", null));

        Captured captured = runAndCaptureScope("/api/v1/objects/root", 503);

        assertThat(captured.chainInvoked).isFalse();
        assertThat(runAndCaptureScope("/api/v1/auth/me", 200).scope)
                .isEqualTo(ObjectTreeTenantContext.Scope.globalPlatform());
    }

    @Test
    void nonAdminWithoutTenantKeepsSingleTenantBehaviourWhenNoTenantExists() throws Exception {
        authenticate("operator", "ROLE_operator");
        when(scopeService.resolveTenantId(any())).thenReturn(Optional.empty());
        when(scopeService.isTenantIsolationEnforced()).thenReturn(false);

        Captured captured = runAndCaptureScope("/api/v1/objects/root", 200);

        assertThat(captured.scope).isEqualTo(ObjectTreeTenantContext.Scope.unscoped());
    }

    @Test
    void unresolvableTenantIdFailsClosed() throws Exception {
        authenticate("odd", "ROLE_operator");
        when(scopeService.resolveTenantId(any())).thenReturn(Optional.of("bad/tenant"));

        Captured captured = runAndCaptureScope("/api/v1/objects/root", 403);

        assertThat(captured.chainInvoked).isFalse();
    }

    @Test
    void unassignedUserCanStillReachAuthEndpointsWithoutTreeAccess() throws Exception {
        authenticate("legacy-operator", "ROLE_operator");
        when(scopeService.resolveTenantId(any())).thenReturn(Optional.empty());
        when(scopeService.isTenantIsolationEnforced()).thenReturn(true);

        Captured captured = runAndCaptureScope("/api/v1/auth/me", 200);

        assertThat(captured.scope).isEqualTo(ObjectTreeTenantContext.Scope.globalPlatform());
    }

    @Test
    void allowListIgnoresTheServletContextPath() throws Exception {
        authenticate("legacy-operator", "ROLE_operator");
        when(scopeService.resolveTenantId(any())).thenReturn(Optional.empty());
        when(scopeService.isTenantIsolationEnforced()).thenReturn(true);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ispf/api/v1/auth/me");
        request.setContextPath("/ispf");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> { });
        assertThat(response.getStatus()).isEqualTo(200);

        MockHttpServletRequest treeRequest = new MockHttpServletRequest("GET", "/ispf/api/v1/objects/root");
        treeRequest.setContextPath("/ispf");
        MockHttpServletResponse denied = new MockHttpServletResponse();
        filter.doFilter(treeRequest, denied, (req, res) -> { });
        assertThat(denied.getStatus()).isEqualTo(403);
    }

    @Test
    void asyncDispatchIsFiltered() {
        assertThat(new TenantTreeScopeFilter(scopeService) {
            boolean probe() {
                return !shouldNotFilterAsyncDispatch();
            }
        }.probe()).isTrue();
        verify(scopeService, never()).isTenantIsolationEnforced();
    }

    private Captured runAndCaptureScope(String uri, int expectedStatus) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<ObjectTreeTenantContext.Scope> seen = new AtomicReference<>();
        FilterChain chain = (req, res) -> seen.set(ObjectTreeTenantContext.current());
        filter.doFilter(request, response, chain);
        assertThat(response.getStatus()).isEqualTo(expectedStatus);
        return new Captured(seen.get(), seen.get() != null);
    }

    private static void authenticate(String name, String role) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(name, null, List.of(new SimpleGrantedAuthority(role))));
    }

    private record Captured(ObjectTreeTenantContext.Scope scope, boolean chainInvoked) {
    }
}
