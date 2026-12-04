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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;

/**
 * Resolves live caller, author, and explicit {@code runAs} principals for function execution,
 * edit guards, and background user-authored artifacts (schedules, binding rules, workflows,
 * correlators, process programs).
 */
@Service
public class AuthorPrincipalResolver implements AuthorInvocationScope {

    private static final Logger log = LoggerFactory.getLogger(AuthorPrincipalResolver.class);
    private static final long UNRESOLVED_AUTHOR_WARN_INTERVAL_MS = 10 * 60 * 1000L;
    private static final int UNRESOLVED_AUTHOR_WARN_KEYS_MAX = 10_000;
    static final String UNOWNED_PRINCIPAL = RESERVED_PRINCIPAL_PREFIX + "unowned";
    /** Credential on a platform-synthesized author principal. Not a signed-in request. */
    public static final String AUTHOR_SCOPE_CREDENTIAL = "author-scope";
    /** Credential on the elevated principal of a {@code runAs} function. Not the original caller. */
    public static final String RUN_AS_CREDENTIAL = "run-as";

    private final ConcurrentMap<String, Long> unresolvedAuthorWarnedAt = new ConcurrentHashMap<>();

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
        if (name == null || name.isBlank()) {
            return null;
        }
        String trimmed = name.trim();
        return trimmed.toLowerCase(Locale.ROOT).startsWith(RESERVED_PRINCIPAL_PREFIX) ? null : trimmed;
    }

    /** True when platform code runs with no principal bound, or under the system principal. */
    public boolean isPlatformContext() {
        Authentication auth = currentAuthentication();
        return auth == null || auth instanceof SystemOwnerAuthenticationToken;
    }

    @Override
    public String ownerForWrite(String existingOwner) {
        String caller = currentAuthorName();
        if (caller != null) {
            return caller;
        }
        if (existingOwner != null && !existingOwner.isBlank()) {
            return existingOwner.trim();
        }
        // With RBAC off nothing is enforced, and unauthenticated writes stay owner-less as before.
        return isRbacEnforced() && isPlatformContext() ? SYSTEM_OWNER : null;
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
        if (AuthorInvocationScope.isSystemOwner(normalized)) {
            return true;
        }
        if (platformUserStore == null) {
            return false;
        }
        return findUser(normalized)
                .map(user -> StoredRolesJson.read(objectMapper, user.rolesJson()).contains(IspfRoles.ADMIN))
                .orElse(false);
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
        if (isOwnerProtectedFromCaller(existingOwner, targetPath)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Non-admin cannot modify admin-owned " + artifactKind + ": " + targetPath
            );
        }
    }

    /**
     * True when the current non-global-admin caller must not modify or delete an artifact owned by
     * {@code existingOwner} at {@code targetPath}: the owner is an admin, except that inside a tenant partition
     * {@link #SYSTEM_OWNER} only ever runs as {@code tenant-admin} of that tenant, so that tenant's own
     * {@code tenant-admin} gains nothing by editing it. Every other non-admin stays blocked.
     */
    public boolean isOwnerProtectedFromCaller(String existingOwner, String targetPath) {
        return isAdminOwner(existingOwner)
                && !isTenantAdminOfSystemOwnedTenantArtifact(existingOwner, targetPath, currentAuthentication());
    }

    private boolean isTenantAdminOfSystemOwnedTenantArtifact(String existingOwner, String targetPath, Authentication caller) {
        if (!AuthorInvocationScope.isSystemOwner(existingOwner) || !IspfRoles.isTenantAdmin(caller)
                || tenantScopeService == null) {
            return false;
        }
        Optional<String> callerTenant = tenantScopeService.resolveTenantId(caller);
        if (callerTenant.isEmpty()) {
            return false;
        }
        ObjectTreeTenantContext.Scope ctx = ObjectTreeTenantContext.current();
        Optional<String> artifactTenant = parseTenantIdFromPath(targetPath)
                .or(() -> ctx.isTenant() ? Optional.ofNullable(ctx.tenantId()) : Optional.empty());
        return artifactTenant.isPresent() && artifactTenant.get().equals(callerTenant.get());
    }

    /**
     * Resolves the live elevated principal for a {@code runAs=true} function. Fails closed if the
     * owner is missing, not in the user store, disabled, or demoted from global {@code admin}, and caps
     * elevation to {@code tenant-admin} inside the caller/object tenant when running in tenant scope.
     * The only owner accepted without a user-store entry is the server-assigned {@link #SYSTEM_OWNER}.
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
        if (!AuthorInvocationScope.isSystemOwner(normalizedOwner)) {
            Optional<PlatformUserStore.PlatformUser> userOpt = platformUserStore != null
                    ? findUser(normalizedOwner)
                    : Optional.empty();
            if (userOpt.isEmpty()) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Elevated function owner account not found: " + normalizedOwner
                );
            }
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
        }

        Optional<String> tenantId = resolveActiveTenantId(callerAuth, objectPath);
        if (AuthorInvocationScope.isSystemOwner(normalizedOwner)) {
            return systemOwnerPrincipal(tenantId);
        }
        if (tenantId.isPresent()) {
            UsernamePasswordAuthenticationToken elevated = new UsernamePasswordAuthenticationToken(
                    normalizedOwner,
                    RUN_AS_CREDENTIAL,
                    tenantAdminAuthorities()
            );
            elevated.setDetails(new DelegatedTenantAuthenticationDetails(tenantId.get()));
            return elevated;
        }

        List<GrantedAuthority> authorities = toAuthorities(liveRoles);
        return new UsernamePasswordAuthenticationToken(normalizedOwner, RUN_AS_CREDENTIAL, authorities);
    }

    /**
     * Resolves the execution {@link Authentication} for a user-authored artifact (schedule, binding rule,
     * workflow, correlator, process program) from the author's live account.
     *
     * <p>An artifact with no owner and an artifact whose author is no longer in the user store are
     * treated the same way: under RBAC they execute as {@code ispf:unowned} with zero roles, so every
     * access-checked action fails closed (a rate-limited WARN names the artifact). With RBAC disabled
     * both return {@code null} (legacy unauthenticated execution). A disabled author is rejected with 403.
     * {@link #SYSTEM_OWNER} resolves to {@code admin}, capped to {@code tenant-admin} in tenant scope.
     */
    public Authentication resolveAuthorPrincipal(String author, String contextObjectPath) {
        Optional<String> contextTenant = resolveActiveTenantId(null, contextObjectPath);
        if (author == null || author.isBlank()) {
            return unresolvedAuthorPrincipal(null, contextObjectPath, contextTenant);
        }

        String normalized = author.trim();
        if (AuthorInvocationScope.isSystemOwner(normalized)) {
            return systemOwnerPrincipal(contextTenant);
        }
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
                        AUTHOR_SCOPE_CREDENTIAL,
                        toAuthorities(roles)
                );
                effectiveTenant.ifPresent(tenantId ->
                        token.setDetails(new DelegatedTenantAuthenticationDetails(tenantId)));
                return token;
            }
        }

        return unresolvedAuthorPrincipal(normalized, contextObjectPath, contextTenant);
    }

    private Authentication unresolvedAuthorPrincipal(
            String author,
            String contextObjectPath,
            Optional<String> contextTenant
    ) {
        if (!isRbacEnforced()) {
            return null;
        }
        warnUnresolvedAuthor(author, contextObjectPath);
        UsernamePasswordAuthenticationToken unprivileged = new UsernamePasswordAuthenticationToken(
                UNOWNED_PRINCIPAL,
                AUTHOR_SCOPE_CREDENTIAL,
                List.of()
        );
        contextTenant.ifPresent(tenantId ->
                unprivileged.setDetails(new DelegatedTenantAuthenticationDetails(tenantId)));
        return unprivileged;
    }

    private static Authentication systemOwnerPrincipal(Optional<String> contextTenant) {
        if (contextTenant.isPresent()) {
            SystemOwnerAuthenticationToken tenantScoped =
                    new SystemOwnerAuthenticationToken(SYSTEM_OWNER, tenantAdminAuthorities());
            tenantScoped.setDetails(new DelegatedTenantAuthenticationDetails(contextTenant.get()));
            return tenantScoped;
        }
        return new SystemOwnerAuthenticationToken(SYSTEM_OWNER, toAuthorities(List.of(IspfRoles.ADMIN)));
    }

    private void warnUnresolvedAuthor(String author, String contextObjectPath) {
        String key = (author == null ? "" : author) + "|" + (contextObjectPath == null ? "" : contextObjectPath);
        long now = System.currentTimeMillis();
        Long previous = unresolvedAuthorWarnedAt.get(key);
        if (previous != null && now - previous < UNRESOLVED_AUTHOR_WARN_INTERVAL_MS) {
            return;
        }
        if (unresolvedAuthorWarnedAt.size() >= UNRESOLVED_AUTHOR_WARN_KEYS_MAX) {
            unresolvedAuthorWarnedAt.clear();
        }
        unresolvedAuthorWarnedAt.put(key, now);
        if (author == null) {
            log.warn("Automation at {} has no owner; it runs with no roles and access-checked actions are denied."
                    + " An admin must re-save it (see CHANGELOG \"Upgrade notes\" for owner backfill).", contextObjectPath);
        } else {
            log.warn("Automation at {} is owned by '{}', who is not in the user store; it runs with no roles and"
                    + " access-checked actions are denied. An admin must re-save it.", contextObjectPath, author);
        }
    }

    private static List<GrantedAuthority> tenantAdminAuthorities() {
        return List.of(
                new SimpleGrantedAuthority("ROLE_" + IspfRoles.TENANT_ADMIN),
                new SimpleGrantedAuthority("ROLE_" + IspfRoles.DEVELOPER),
                new SimpleGrantedAuthority("ROLE_" + IspfRoles.OPERATOR)
        );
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

    /** The stored username when {@code name} is an enabled account in the user store. */
    public Optional<String> enabledUsername(String name) {
        if (name == null || name.isBlank() || platformUserStore == null) {
            return Optional.empty();
        }
        return findUser(name.trim())
                .filter(PlatformUserStore.PlatformUser::enabled)
                .map(PlatformUserStore.PlatformUser::username);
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
