package com.ispf.server.security;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.server.audit.AuditActorScope;
import com.ispf.server.config.IspfRoles;
import com.ispf.server.config.IspfSecurityProperties;
import com.ispf.server.function.FunctionInvocationScope;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.spi.AuthorInvocationScope;
import com.ispf.server.tenant.DelegatedTenantAuthenticationDetails;
import com.ispf.server.tenant.TenantPaths;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * Resolves live caller, author, and explicit {@code runAs} principals for function execution,
 * edit guards, and background user-authored artifacts (schedules, binding rules, workflows,
 * correlators, process programs).
 */
@Service
public class AuthorPrincipalResolver implements AuthorInvocationScope {

    private final PlatformUserStore platformUserStore;
    private final TenantStore tenantStore;
    private final TenantScopeService tenantScopeService;
    private final IspfSecurityProperties securityProperties;
    private final ObjectMapper objectMapper;

    @Autowired
    public AuthorPrincipalResolver(
            PlatformUserStore platformUserStore,
            TenantStore tenantStore,
            TenantScopeService tenantScopeService,
            IspfSecurityProperties securityProperties,
            ObjectMapper objectMapper
    ) {
        this.platformUserStore = platformUserStore;
        this.tenantStore = tenantStore;
        this.tenantScopeService = tenantScopeService;
        this.securityProperties = securityProperties;
        this.objectMapper = objectMapper;
    }

    /** Lightweight constructor for unit tests without Spring context. */
    public AuthorPrincipalResolver(
            IspfSecurityProperties securityProperties,
            ObjectMapper objectMapper
    ) {
        this(null, null, null, securityProperties, objectMapper);
    }

    public Authentication currentAuthentication() {
        Object scoped = FunctionInvocationScope.currentPrincipal();
        if (scoped instanceof Authentication scopeAuth && isAuthenticated(scopeAuth)) {
            return scopeAuth;
        }
        Authentication contextAuth = SecurityContextHolder.getContext().getAuthentication();
        if (isAuthenticated(contextAuth)) {
            return contextAuth;
        }
        Optional<Authentication> agentAuth = AuditActorScope.current()
                .map(AuditActorScope.AgentInvocation::authentication)
                .filter(this::isAuthenticated);
        return agentAuth.orElse(null);
    }

    public Authentication resolveAuthentication(Authentication explicitAuth) {
        if (isAuthenticated(explicitAuth)) {
            return explicitAuth;
        }
        return currentAuthentication();
    }

    public boolean isAuthenticated(Authentication auth) {
        return auth != null
                && auth.isAuthenticated()
                && !(auth instanceof AnonymousAuthenticationToken);
    }

    public boolean isRbacEnforced() {
        return securityProperties == null || securityProperties.isRbacEnabled();
    }

    /**
     * Enforces auth rules when RBAC is enabled OR when an authenticated principal is already active.
     * Preserves legacy unauthenticated {@code @ActiveProfiles("test")} setups where RBAC is disabled.
     */
    public boolean isCallerAuthEnforced(Authentication explicitAuth) {
        return isRbacEnforced() || isAuthenticated(resolveAuthentication(explicitAuth));
    }

    @Override
    public String currentAuthorName() {
        return authorName(currentAuthentication());
    }

    public String authorName(Authentication auth) {
        if (!isAuthenticated(auth)) {
            return null;
        }
        String name = auth.getName();
        return name != null && !name.isBlank() ? name.trim() : null;
    }

    @Override
    public boolean isGlobalAdminCaller() {
        return IspfRoles.isGlobalAdmin(currentAuthentication());
    }

    @Override
    public boolean isAdminOwner(String owner) {
        if (owner == null || owner.isBlank()) {
            return false;
        }
        String normalized = owner.trim();
        if (platformUserStore != null) {
            Optional<PlatformUserStore.PlatformUser> user = findUser(normalized);
            if (user.isPresent()) {
                return StoredRolesJson.read(objectMapper, user.get().rolesJson()).contains(IspfRoles.ADMIN);
            }
        }
        return "admin".equalsIgnoreCase(normalized) || "system".equalsIgnoreCase(normalized);
    }

    @Override
    public void requireCanModifyOwned(String existingOwner, String artifactKind, String targetPath) {
        Authentication caller = currentAuthentication();
        if (!isCallerAuthEnforced(caller)) {
            return;
        }
        if (IspfRoles.isGlobalAdmin(caller)) {
            return;
        }
        if (isAdminOwner(existingOwner)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Non-admin cannot modify admin-owned " + artifactKind + ": " + targetPath
            );
        }
    }

    /**
     * Resolves the live elevated principal for a {@code runAs=true} function. Fails closed if the
     * owner is missing, disabled, or demoted from global {@code admin}, and caps elevation to
     * {@code tenant-admin} inside the caller/object tenant when running in tenant scope.
     */
    public Authentication resolveRunAsPrincipal(String owner, String objectPath, Authentication callerAuth) {
        if (owner == null || owner.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Elevated function has no admin owner"
            );
        }
        String normalizedOwner = owner.trim();
        List<String> liveRoles = List.of(IspfRoles.ADMIN);
        if (platformUserStore != null) {
            Optional<PlatformUserStore.PlatformUser> userOpt = findUser(normalizedOwner);
            if (userOpt.isPresent()) {
                PlatformUserStore.PlatformUser user = userOpt.get();
                if (!user.enabled()) {
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            "Elevated function owner is disabled: " + normalizedOwner
                    );
                }
                liveRoles = StoredRolesJson.read(objectMapper, user.rolesJson());
                if (!liveRoles.contains(IspfRoles.ADMIN)) {
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            "Elevated function owner is no longer an admin: " + normalizedOwner
                    );
                }
            } else if (securityProperties == null || securityProperties.isTokenAuthEnabled()) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Elevated function owner account not found: " + normalizedOwner
                );
            }
        }

        Optional<String> tenantId = resolveActiveTenantId(callerAuth, objectPath);
        if (tenantId.isPresent()) {
            List<GrantedAuthority> tenantScoped = List.of(
                    new SimpleGrantedAuthority("ROLE_" + IspfRoles.TENANT_ADMIN),
                    new SimpleGrantedAuthority("ROLE_" + IspfRoles.DEVELOPER),
                    new SimpleGrantedAuthority("ROLE_" + IspfRoles.OPERATOR)
            );
            UsernamePasswordAuthenticationToken elevated = new UsernamePasswordAuthenticationToken(
                    normalizedOwner,
                    "run-as",
                    tenantScoped
            );
            elevated.setDetails(new DelegatedTenantAuthenticationDetails(tenantId.get()));
            return elevated;
        }

        List<GrantedAuthority> authorities = toAuthorities(liveRoles);
        return new UsernamePasswordAuthenticationToken(normalizedOwner, "run-as", authorities);
    }

    /**
     * Resolves the execution {@link Authentication} for a user-authored artifact (schedule, binding rule,
     * workflow, correlator, process program). Returns {@code null} only when RBAC is disabled AND the
     * artifact is legacy unowned; under RBAC, unowned artifacts execute with zero roles (fail closed).
     */
    public Authentication resolveAuthorPrincipal(String author, String contextObjectPath) {
        Optional<String> contextTenant = resolveActiveTenantId(null, contextObjectPath);
        if (author == null || author.isBlank()) {
            if (!isRbacEnforced()) {
                return null;
            }
            UsernamePasswordAuthenticationToken unprivileged = new UsernamePasswordAuthenticationToken(
                    "unowned",
                    "author-scope",
                    List.of()
            );
            contextTenant.ifPresent(tenantId ->
                    unprivileged.setDetails(new DelegatedTenantAuthenticationDetails(tenantId)));
            return unprivileged;
        }

        String normalized = author.trim();
        if (platformUserStore != null) {
            Optional<PlatformUserStore.PlatformUser> userOpt = findUser(normalized);
            if (userOpt.isPresent()) {
                PlatformUserStore.PlatformUser user = userOpt.get();
                if (!user.enabled()) {
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            "Author account is disabled: " + normalized
                    );
                }
                List<String> roles = StoredRolesJson.read(objectMapper, user.rolesJson());
                Optional<String> userTenant = Optional.empty();
                if (!roles.contains(IspfRoles.ADMIN) && tenantStore != null) {
                    userTenant = tenantStore.findTenantIdForUser(user.username());
                }
                Optional<String> effectiveTenant = userTenant.isPresent()
                        ? userTenant
                        : (!roles.contains(IspfRoles.ADMIN) ? contextTenant : Optional.empty());
                UsernamePasswordAuthenticationToken token = new UsernamePasswordAuthenticationToken(
                        user.username(),
                        "author-scope",
                        toAuthorities(roles)
                );
                effectiveTenant.ifPresent(tenantId ->
                        token.setDetails(new DelegatedTenantAuthenticationDetails(tenantId)));
                return token;
            }
        }

        UsernamePasswordAuthenticationToken fallback = new UsernamePasswordAuthenticationToken(
                normalized,
                "author-scope",
                List.of(new SimpleGrantedAuthority("ROLE_" + IspfRoles.OPERATOR))
        );
        contextTenant.ifPresent(tenantId ->
                fallback.setDetails(new DelegatedTenantAuthenticationDetails(tenantId)));
        return fallback;
    }

    public <T> T supplyAsAuthor(String author, String contextObjectPath, Supplier<T> action) {
        Authentication principal = resolveAuthorPrincipal(author, contextObjectPath);
        return supplyWithPrincipal(principal, contextObjectPath, action);
    }

    public void runAsAuthor(String author, String contextObjectPath, Runnable action) {
        supplyAsAuthor(author, contextObjectPath, () -> {
            action.run();
            return null;
        });
    }

    public <T> T supplyWithPrincipal(Authentication principal, String contextObjectPath, Supplier<T> action) {
        if (principal == null) {
            return FunctionInvocationScope.callWithPrincipal(null, contextObjectPath, null, action);
        }
        return VariableAclRequestContext.callAsMember(
                principal,
                () -> FunctionInvocationScope.callWithPrincipal(principal, contextObjectPath, null, action)
        );
    }

    @Override
    public <T> T callAsCallerOrAuthor(String author, String contextObjectPath, Callable<T> action) throws Exception {
        Authentication caller = currentAuthentication();
        Authentication principal = isAuthenticated(caller)
                ? caller
                : resolveAuthorPrincipal(author, contextObjectPath);
        return callCheckedWithPrincipal(principal, contextObjectPath, action);
    }

    @Override
    public <T> T callAsAuthor(String author, String contextObjectPath, Callable<T> action) throws Exception {
        Authentication principal = resolveAuthorPrincipal(author, contextObjectPath);
        return callCheckedWithPrincipal(principal, contextObjectPath, action);
    }

    private <T> T callCheckedWithPrincipal(
            Authentication principal,
            String contextObjectPath,
            Callable<T> action
    ) throws Exception {
        final Exception[] failure = new Exception[1];
        T result = supplyWithPrincipal(principal, contextObjectPath, () -> {
            try {
                return action.call();
            } catch (RuntimeException ex) {
                throw ex;
            } catch (Exception ex) {
                failure[0] = ex;
                return null;
            }
        });
        if (failure[0] != null) {
            throw failure[0];
        }
        return result;
    }

    private Optional<PlatformUserStore.PlatformUser> findUser(String username) {
        Optional<PlatformUserStore.PlatformUser> exact = platformUserStore.findByUsername(username);
        if (exact.isPresent()) {
            return exact;
        }
        String lower = username.toLowerCase(Locale.ROOT);
        if (!lower.equals(username)) {
            return platformUserStore.findByUsername(lower);
        }
        return Optional.empty();
    }

    private Optional<String> resolveActiveTenantId(Authentication callerAuth, String objectPath) {
        if (callerAuth != null && tenantScopeService != null) {
            Optional<String> fromCaller = tenantScopeService.resolveTenantId(callerAuth);
            if (fromCaller.isPresent()) {
                return fromCaller;
            }
        }
        ObjectTreeTenantContext.Scope ctx = ObjectTreeTenantContext.current();
        if (ctx.isTenant()) {
            return Optional.ofNullable(ctx.tenantId());
        }
        return parseTenantIdFromPath(objectPath);
    }

    static Optional<String> parseTenantIdFromPath(String path) {
        if (path == null || path.isBlank()) {
            return Optional.empty();
        }
        String prefix = TenantPaths.TENANTS_ROOT + ".";
        if (!path.startsWith(prefix)) {
            return Optional.empty();
        }
        String rest = path.substring(prefix.length());
        int dot = rest.indexOf('.');
        String tenantId = dot >= 0 ? rest.substring(0, dot) : rest;
        return tenantId.isBlank() ? Optional.empty() : Optional.of(tenantId);
    }

    private static List<GrantedAuthority> toAuthorities(List<String> roles) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        if (roles != null) {
            for (String role : roles) {
                if (role != null && !role.isBlank()) {
                    String trimmed = role.trim();
                    authorities.add(new SimpleGrantedAuthority(
                            trimmed.startsWith("ROLE_") ? trimmed : "ROLE_" + trimmed
                    ));
                }
            }
        }
        return List.copyOf(authorities);
    }
}
