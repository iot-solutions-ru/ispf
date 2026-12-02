package com.ispf.server.audit;

import com.ispf.server.federation.FederationDelegatedPrincipal;
import com.ispf.server.security.UiPackScope;
import com.ispf.server.tenant.DelegatedTenantAuthenticationDetails;
import com.ispf.server.tenant.TenantScopeService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Locale;
import java.util.Optional;

/**
 * Classifies the caller of a change from server-side facts.
 *
 * <ul>
 *   <li>{@code ai_agent}: inside {@link AuditActorScope} (opened only by the agent tool path).</li>
 *   <li>{@code system}: no principal and no HTTP request (startup, schedulers).</li>
 *   <li>{@code human_ui}: a ui-pack session, or a bearer token sent with {@code X-ISPF-Client: web-console}.</li>
 *   <li>{@code api_token}: a bearer token (session or OIDC) sent without that header.</li>
 *   <li>{@code unknown}: everything else, e.g. the local {@code X-ISPF-Role} simulation, a federation
 *       delegated call, or a principal outside an HTTP request.</li>
 * </ul>
 *
 * The console header separates two clients holding the same kind of token; it is declared by the
 * client and is not an authorization input. The principal itself always comes from authentication.
 */
@Service
public class AuditActorResolver {

    public static final String CLIENT_HEADER = "X-ISPF-Client";
    public static final String CLIENT_WEB_CONSOLE = "web-console";
    public static final String REASON_HEADER = "X-ISPF-Change-Reason";
    static final int MAX_REASON_LENGTH = 500;

    private static final String ROLE_HEADER = "X-ISPF-Role";

    private final TenantScopeService tenantScopeService;

    public AuditActorResolver(TenantScopeService tenantScopeService) {
        this.tenantScopeService = tenantScopeService;
    }

    public AuditActor resolve() {
        Optional<AuditActorScope.AgentInvocation> agent = AuditActorScope.current();
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!isAuthenticated(authentication) && agent.isPresent()) {
            authentication = agent.get().authentication();
        }
        HttpServletRequest request = currentRequest();
        boolean authenticated = isAuthenticated(authentication);
        String authMethod = authMethod(authentication, authenticated, request);
        AuditActorKind kind = classify(
                agent.isPresent(),
                authenticated,
                request != null,
                authMethod,
                request != null && isWebConsole(request)
        );
        String tenantId = null;
        boolean tenantResolved = true;
        if (authenticated) {
            try {
                tenantId = tenantScopeService.resolveTenantId(authentication).orElse(null);
            } catch (RuntimeException ex) {
                tenantResolved = false;
            }
        }
        return new AuditActor(
                authenticated ? authentication.getName() : null,
                kind,
                authMethod,
                tenantId,
                tenantResolved,
                agent.map(AuditActorScope.AgentInvocation::channel).orElse(null),
                agent.map(AuditActorScope.AgentInvocation::sessionId).orElse(null),
                agent.map(AuditActorScope.AgentInvocation::toolName).orElse(null),
                request != null ? sanitizeReason(request.getHeader(REASON_HEADER)) : null
        );
    }

    static AuditActorKind classify(
            boolean agentScope,
            boolean authenticated,
            boolean inRequest,
            String authMethod,
            boolean webConsole
    ) {
        if (agentScope) {
            return AuditActorKind.AI_AGENT;
        }
        if (!authenticated) {
            return inRequest ? AuditActorKind.UNKNOWN : AuditActorKind.SYSTEM;
        }
        return switch (authMethod) {
            case "ui_pack_session" -> AuditActorKind.HUMAN_UI;
            case "session_token", "oidc_jwt" -> webConsole ? AuditActorKind.HUMAN_UI : AuditActorKind.API_TOKEN;
            default -> AuditActorKind.UNKNOWN;
        };
    }

    static String authMethod(Authentication authentication, boolean authenticated, HttpServletRequest request) {
        if (!authenticated) {
            return "none";
        }
        if (authentication.getDetails() instanceof DelegatedTenantAuthenticationDetails
                || (request != null && hasText(request.getHeader(FederationDelegatedPrincipal.HEADER_ON_BEHALF_USER)))) {
            return "federation_on_behalf";
        }
        if (authentication.getDetails() instanceof UiPackScope) {
            return "ui_pack_session";
        }
        if (authentication instanceof JwtAuthenticationToken || authentication.getPrincipal() instanceof Jwt) {
            return "oidc_jwt";
        }
        if (request == null) {
            return "other";
        }
        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return "session_token";
        }
        if (hasText(request.getHeader(ROLE_HEADER))) {
            return "role_header";
        }
        return "other";
    }

    static String sanitizeReason(String raw) {
        if (raw == null) {
            return null;
        }
        StringBuilder cleaned = new StringBuilder();
        raw.codePoints()
                .map(cp -> Character.isISOControl(cp) ? ' ' : cp)
                .forEach(cleaned::appendCodePoint);
        String trimmed = cleaned.toString().trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_REASON_LENGTH) {
            int end = MAX_REASON_LENGTH;
            if (Character.isHighSurrogate(trimmed.charAt(end - 1))) {
                end--;
            }
            return trimmed.substring(0, end);
        }
        return trimmed;
    }

    private static boolean isWebConsole(HttpServletRequest request) {
        String client = request.getHeader(CLIENT_HEADER);
        return client != null && CLIENT_WEB_CONSOLE.equals(client.trim().toLowerCase(Locale.ROOT));
    }

    private static boolean isAuthenticated(Authentication authentication) {
        return authentication != null
                && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken);
    }

    private static HttpServletRequest currentRequest() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            return servletAttributes.getRequest();
        }
        return null;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
