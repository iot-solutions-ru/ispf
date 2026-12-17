package com.ispf.server.config;

import com.ispf.server.application.uipack.UiPackSupport;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.web.util.matcher.RequestMatcher;

public final class IspfAuthorizationRules {

    private static final RequestMatcher EMBEDDED_WEB_CONSOLE = WebConsoleSecurity::isPublicConsoleRequest;

    private IspfAuthorizationRules() {
    }

    public static void apply(
            AuthorizeHttpRequestsConfigurer<?>.AuthorizationManagerRequestMatcherRegistry auth
    ) {
        apply(auth, new OpenApiProperties());
    }

    public static void apply(
            AuthorizeHttpRequestsConfigurer<?>.AuthorizationManagerRequestMatcherRegistry auth,
            OpenApiProperties openApiProperties
    ) {
        auth.requestMatchers(
                "/api/v1/info",
                "/api/v1/auth/login",
                "/api/v1/auth/logout",
                "/api/v1/auth/config",
                "/api/v1/auth/me",
                "/actuator/health",
                "/ws/**"
        ).permitAll();

        // All-in-one JAR: login page + static assets + SPA deep links on the same origin.
        auth.requestMatchers(EMBEDDED_WEB_CONSOLE).permitAll();

        applyOpenApiRules(auth, openApiProperties != null ? openApiProperties : new OpenApiProperties());

        auth.requestMatchers("/actuator/prometheus")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);

        auth.requestMatchers("/api/v1/platform/metrics", "/api/v1/platform/function-invocations",
                        "/api/v1/platform/function-audit-status",
                        "/api/v1/platform/binding-invocations", "/api/v1/platform/binding-audit-status",
                        "/api/v1/platform/installation-id", "/api/v1/platform/license",
                        "/api/v1/platform/automation-index/**",
                        "/api/v1/platform/redis/**", "/api/v1/platform/nats/**",
                        "/api/v1/platform/cluster/**",
                        "/api/v1/platform/diagnostics/**",
                        "/api/v1/platform/storage/**",
                        "/api/v1/platform/reports/**", "/api/v1/platform/mcp/**",
                        "/api/v1/platform/backup/**",
                        "/api/v1/platform/runtime-settings", "/api/v1/platform/runtime-settings/**")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);

        auth.requestMatchers(HttpMethod.GET, "/api/v1/ai/provider")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers("/api/v1/ai/**")
                .hasAnyRole(IspfRoles.ROLES_CONFIG);

        auth.requestMatchers("/api/v1/operator-apps/*/agent/**")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers("/api/v1/platform/update/**")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);

        auth.requestMatchers("/api/v1/alert-rules/**", "/api/v1/correlators/**",
                        "/api/v1/event-filters/**",
                        "/api/v1/data-sources/**", "/api/v1/migrations/**", "/api/v1/sql-bindings/**")
                .hasAnyRole(IspfRoles.ROLES_CONFIG);

        auth.requestMatchers("/api/v1/work-queue/**")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.POST, "/api/v1/objects/by-path/functions/invoke")
                .hasAnyRole(IspfRoles.ROLES_READ);
        auth.requestMatchers(HttpMethod.POST, "/api/v1/objects/by-path/functions/invoke-batch")
                .hasAnyRole(IspfRoles.ROLES_READ);

        // Pack-scoped tokens (claim uiPackAppId) are further limited by deniesPackScopedApi.
        auth.requestMatchers(HttpMethod.POST, "/api/v1/bff/**")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.GET, "/api/v1/applications/*/operator-ui")
                .hasAnyRole(IspfRoles.ROLES_READ);
        auth.requestMatchers(HttpMethod.GET, "/api/v1/applications/*/hmi-ui")
                .hasAnyRole(IspfRoles.ROLES_READ);
        auth.requestMatchers(HttpMethod.GET, "/api/v1/applications/*/operator-manifest")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.GET, "/api/v1/operator-apps")
                .hasAnyRole(IspfRoles.ROLES_READ);
        auth.requestMatchers(HttpMethod.GET, "/api/v1/operator-apps/*/ui")
                .hasAnyRole(IspfRoles.ROLES_READ);
        auth.requestMatchers(HttpMethod.POST, "/api/v1/operator-apps/**")
                .hasAnyRole(IspfRoles.ROLES_CONFIG);
        auth.requestMatchers(HttpMethod.PUT, "/api/v1/operator-apps/**")
                .hasAnyRole(IspfRoles.ROLES_CONFIG);

        // First match wins: a narrower rule must come before a broader rule that covers it
        // (IspfAuthorizationRulesOrderTest).
        auth.requestMatchers(HttpMethod.POST, "/api/v1/alarm-shelves/requests/*/approve")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);

        auth.requestMatchers(HttpMethod.POST, "/api/v1/alarm-shelves/requests/*/reject")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);

        auth.requestMatchers("/api/v1/alarm-shelves/**")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers("/api/v1/security/mfa/**")
                .hasAnyRole(IspfRoles.ROLES_READ);

        // Tenant-admin may manage users/roles within their tenant (scope enforced in services).
        auth.requestMatchers("/api/v1/security/users/**", "/api/v1/security/roles/**")
                .hasAnyRole(IspfRoles.ROLES_TENANT_SECURITY);

        auth.requestMatchers("/api/v1/security/**")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);

        auth.requestMatchers("/api/v1/federation/**")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);

        // Global-admin only: list/create/delete tenants and user assignment.
        auth.requestMatchers(HttpMethod.GET, "/api/v1/tenants")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);
        auth.requestMatchers(HttpMethod.POST, "/api/v1/tenants")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);
        auth.requestMatchers(HttpMethod.DELETE, "/api/v1/tenants/**")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);
        auth.requestMatchers(HttpMethod.PUT, "/api/v1/tenants/*/users/**")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);
        auth.requestMatchers(HttpMethod.DELETE, "/api/v1/tenants/*/users/**")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);
        // Tenant-admin may read own tenant, usage, and update own quotas (enforced in controller).
        auth.requestMatchers(HttpMethod.GET, "/api/v1/tenants/*")
                .hasAnyRole(IspfRoles.ROLES_TENANT_SECURITY);
        auth.requestMatchers(HttpMethod.GET, "/api/v1/tenants/*/usage")
                .hasAnyRole(IspfRoles.ROLES_TENANT_SECURITY);
        auth.requestMatchers(HttpMethod.PUT, "/api/v1/tenants/*/quotas")
                .hasAnyRole(IspfRoles.ROLES_TENANT_SECURITY);
        auth.requestMatchers("/api/v1/tenants/**")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);

        auth.requestMatchers("/api/v1/audit/**")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);

        auth.requestMatchers(HttpMethod.POST, "/api/v1/events/journal/purge")
                .hasAnyRole(IspfRoles.ROLES_TENANT_SECURITY);

        // In-console textbook / help — allowlisted Markdown only (PlatformDocsService).
        // Registered before GET /api/v1/** so the rule is intentional (same ROLES_READ).
        auth.requestMatchers(HttpMethod.GET, "/api/v1/platform/docs", "/api/v1/platform/docs/**")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.GET, "/api/v1/**")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.POST, "/api/v1/events/**")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.POST, "/api/v1/workflows/by-path/run")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.POST, "/api/v1/workflows/instances/*/cancel")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.POST, "/api/v1/workflows/instances/*/signal")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.POST, "/api/v1/workflows/instances/*/timer")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.POST, "/api/v1/workflows/signal")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.POST, "/api/v1/applications/*/reports/*/run")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.POST, "/api/v1/reports/by-path/run",
                        "/api/v1/reports/by-path/archive")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.POST, "/api/v1/reports/by-path/run-async",
                        "/api/v1/reports/by-path/run-async/cancel")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.POST, "/api/v1/platform/analytics/expression/evaluate",
                        "/api/v1/platform/analytics/expression/validate",
                        "/api/v1/platform/analytics/catalog/validate",
                        "/api/v1/platform/analytics/query",
                        "/api/v1/platform/analytics/query/export")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.GET, "/api/v1/platform/effective-config")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.GET, "/api/v1/platform/jobs/**")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers(HttpMethod.PUT, "/api/v1/objects/by-path/acl")
                .hasAnyRole(IspfRoles.ROLES_ADMIN);

        // Object variable writes: operators allowed at HTTP layer; per-object ACL enforced in ObjectController.
        auth.requestMatchers(HttpMethod.PUT, "/api/v1/objects/by-path/variables")
                .hasAnyRole(IspfRoles.ROLES_READ);
        auth.requestMatchers(HttpMethod.PATCH, "/api/v1/objects/by-path/variables/**")
                .hasAnyRole(IspfRoles.ROLES_READ);

        // Binding rules: user-authored automation logic — configurators only; per-object ACL in BindingRulesController.
        auth.requestMatchers(HttpMethod.PUT, "/api/v1/objects/by-path/binding-rules")
                .hasAnyRole(IspfRoles.ROLES_CONFIG);
        auth.requestMatchers(HttpMethod.DELETE, "/api/v1/objects/by-path/binding-rules/**")
                .hasAnyRole(IspfRoles.ROLES_CONFIG);

        auth.requestMatchers(HttpMethod.PUT, "/api/v1/auth/me/timezone")
                .hasAnyRole(IspfRoles.ROLES_READ);
        auth.requestMatchers(HttpMethod.PUT, "/api/v1/auth/signature-key")
                .hasAnyRole(IspfRoles.ROLES_READ);

        auth.requestMatchers("/api/v1/**").hasAnyRole(IspfRoles.ROLES_CONFIG);
    }

    private static void applyOpenApiRules(
            AuthorizeHttpRequestsConfigurer<?>.AuthorizationManagerRequestMatcherRegistry auth,
            OpenApiProperties openApiProperties
    ) {
        // Admin OpenAPI group always requires global admin even when platform OpenAPI is relaxed.
        auth.requestMatchers(
                        "/v3/api-docs/admin",
                        "/v3/api-docs/admin/**",
                        "/v3/api-docs.yaml/admin",
                        "/v3/api-docs.yaml/admin/**"
                )
                .hasAnyRole(IspfRoles.ROLES_ADMIN);

        OpenApiProperties.AccessLevel effectiveLevel = openApiProperties.isIncludeAdminEndpoints()
                ? OpenApiProperties.AccessLevel.ADMIN
                : (openApiProperties.getAccessLevel() != null
                        ? openApiProperties.getAccessLevel()
                        : OpenApiProperties.AccessLevel.CONFIG);

        String[] apiDocsPaths = {"/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/**", "/v3/api-docs.yaml/**"};
        switch (effectiveLevel) {
            case PUBLIC -> auth.requestMatchers(apiDocsPaths).permitAll();
            case READ -> auth.requestMatchers(apiDocsPaths).hasAnyRole(IspfRoles.ROLES_READ);
            case CONFIG -> auth.requestMatchers(apiDocsPaths).hasAnyRole(IspfRoles.ROLES_CONFIG);
            case ADMIN -> auth.requestMatchers(apiDocsPaths).hasAnyRole(IspfRoles.ROLES_ADMIN);
        }
    }

    /**
     * ADR-0073 allowlist for a principal that carries {@code uiPackAppId} / {@code ROLE_UI_PACK}.
     * Enforced by {@code UiPackScopedAccessFilter} because a request matcher cannot abstain
     * and then fall through to the role matrix.
     */
    public static boolean isPackScopedPathAllowed(String path) {
        if (path == null) {
            return false;
        }
        if (path.startsWith("/api/v1/bff/")) {
            return true;
        }
        if ("/api/v1/auth/me".equals(path) || "/api/v1/auth/logout".equals(path)) {
            return true;
        }
        if ("/api/v1/info".equals(path) || path.startsWith("/actuator/health")) {
            return true;
        }
        return operatorAgentAppId(path) != null;
    }

    /**
     * @return true when a pack-scoped principal must be rejected for this request
     */
    public static boolean deniesPackScopedApi(HttpServletRequest request, String uiPackAppId) {
        String path = requestPath(request);
        if (!path.startsWith("/api/")
                && !path.startsWith("/actuator/")
                && !WebConsoleSecurity.isOpenApiOrSwaggerPath(path)) {
            return false;
        }
        if (!isPackScopedPathAllowed(path)) {
            return true;
        }
        String agentAppId = operatorAgentAppId(path);
        if (agentAppId != null) {
            return !agentAppId.equals(uiPackAppId) || !packContextMatches(request, uiPackAppId);
        }
        if (path.startsWith("/api/v1/bff/")) {
            return !packContextMatches(request, uiPackAppId);
        }
        return false;
    }

    /**
     * {@code /api/v1/operator-apps/{appId}/agent/**} after trailing-slash trim, or null.
     */
    static String operatorAgentAppId(String path) {
        String prefix = "/api/v1/operator-apps/";
        if (path == null || !path.startsWith(prefix)) {
            return null;
        }
        String rest = path.substring(prefix.length());
        int slash = rest.indexOf('/');
        if (slash <= 0) {
            return null;
        }
        String appId = rest.substring(0, slash);
        String tail = rest.substring(slash);
        if (!tail.equals("/agent") && !tail.startsWith("/agent/")) {
            return null;
        }
        return appId;
    }

    private static boolean packContextMatches(HttpServletRequest request, String uiPackAppId) {
        if (uiPackAppId == null || uiPackAppId.isBlank()) {
            return false;
        }
        String header = request.getHeader(UiPackSupport.APP_HEADER);
        if (header != null && !header.isBlank() && !uiPackAppId.equals(header.trim())) {
            return false;
        }
        String refererApp = UiPackSupport.refererAppId(request.getHeader("Referer"));
        return refererApp == null || uiPackAppId.equals(refererApp);
    }

    private static String requestPath(HttpServletRequest request) {
        String path = request.getRequestURI();
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && path != null && path.startsWith(context)) {
            path = path.substring(context.length());
        }
        if (path == null || path.isEmpty()) {
            return "/";
        }
        if (path.length() > 1 && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }
}
