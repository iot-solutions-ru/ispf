package com.ispf.server.audit;

import com.ispf.server.security.SourceTaggedAuthenticationToken;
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
 * <p>The auth method comes only from the {@link Authentication} object the server installed: its
 * {@link SourceTaggedAuthenticationToken} source, its {@link UiPackScope} /
 * {@link DelegatedTenantAuthenticationDetails} details, or the OIDC token type. Request headers such
 * as {@code Authorization}, {@code X-ISPF-Role} or the federation on-behalf headers are never read
 * for it, so a client cannot claim a method it did not authenticate with.
 *
 * <ul>
 *   <li>{@code ai_agent}: inside {@link AuditActorScope}, which only server code opens (MCP and agent
 *       tool dispatch, AI solution generator).</li>
 *   <li>{@code system}: no principal and no HTTP request (startup, schedulers).</li>
 *   <li>{@code human_ui}: a ui-pack session, or a session / OIDC token sent with
 *       {@code X-ISPF-Client: web-console}.</li>
 *   <li>{@code api_token}: a session / OIDC token sent without that header.</li>
 *   <li>{@code unknown}: everything else, e.g. the local role simulation, a federation delegated
 *       call, an anonymous request, or a principal outside an HTTP request.</li>
 * </ul>
 *
 * {@code X-ISPF-Client} is declared by the client. It only chooses between {@code human_ui} and
 * {@code api_token} for a principal that already authenticated with a session or OIDC token; it
 * cannot produce {@code ai_agent}, {@code system} or a federation method, and it is not an
 * authorization input.
 */
@Service
public class AuditActorResolver {

    public static final String CLIENT_HEADER = "X-ISPF-Client";
    public static final String CLIENT_WEB_CONSOLE = "web-console";
    public static final String REASON_HEADER = "X-ISPF-Change-Reason";
    static final int MAX_REASON_LENGTH = 500;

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
        String authMethod = authMethod(authentication, authenticated);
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

    static String authMethod(Authentication authentication, boolean authenticated) {
        if (!authenticated) {
            return "none";
        }
        SourceTaggedAuthenticationToken.Source source = authentication instanceof SourceTaggedAuthenticationToken tagged
                ? tagged.source()
                : null;
        if (source == SourceTaggedAuthenticationToken.Source.FEDERATION_ON_BEHALF
                || authentication.getDetails() instanceof DelegatedTenantAuthenticationDetails) {
            return "federation_on_behalf";
        }
        if (authentication.getDetails() instanceof UiPackScope) {
            return "ui_pack_session";
        }
        if (authentication instanceof JwtAuthenticationToken || authentication.getPrincipal() instanceof Jwt) {
            return "oidc_jwt";
        }
        if (source == SourceTaggedAuthenticationToken.Source.SESSION_TOKEN) {
            return "session_token";
        }
        if (source == SourceTaggedAuthenticationToken.Source.ROLE_HEADER) {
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
        String trimmed = AuditTextRedactor.redact(cleaned.toString()).trim();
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
}
