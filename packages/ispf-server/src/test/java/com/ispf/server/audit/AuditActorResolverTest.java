package com.ispf.server.audit;

import com.ispf.server.security.SourceTaggedAuthenticationToken;
import com.ispf.server.security.UiPackScope;
import com.ispf.server.tenant.DelegatedTenantAuthenticationDetails;
import com.ispf.server.tenant.TenantScopeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuditActorResolverTest {

    private TenantScopeService tenantScopeService;
    private AuditActorResolver resolver;

    @BeforeEach
    void setUp() {
        tenantScopeService = mock(TenantScopeService.class);
        when(tenantScopeService.resolveTenantId(any())).thenReturn(Optional.empty());
        resolver = new AuditActorResolver(tenantScopeService);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void noPrincipalOutsideRequestIsSystem() {
        AuditActor actor = resolver.resolve();

        assertThat(actor.kind()).isEqualTo(AuditActorKind.SYSTEM);
        assertThat(actor.username()).isNull();
        assertThat(actor.actorLabel()).isEqualTo("system");
        assertThat(actor.toDetails()).containsEntry("tenantScope", "platform");
    }

    @Test
    void bearerTokenFromWebConsoleIsHumanUi() {
        MockHttpServletRequest request = bearerRequest();
        request.addHeader(AuditActorResolver.CLIENT_HEADER, "web-console");
        bind(request, session("alice"));

        AuditActor actor = resolver.resolve();

        assertThat(actor.kind()).isEqualTo(AuditActorKind.HUMAN_UI);
        assertThat(actor.authMethod()).isEqualTo("session_token");
        assertThat(actor.username()).isEqualTo("alice");
    }

    @Test
    void bearerTokenWithoutConsoleHeaderIsApiToken() {
        bind(bearerRequest(), session("ci-bot"));

        AuditActor actor = resolver.resolve();

        assertThat(actor.kind()).isEqualTo(AuditActorKind.API_TOKEN);
        assertThat(actor.actorLabel()).isEqualTo("ci-bot");
    }

    @Test
    void uiPackSessionIsHumanUi() {
        UsernamePasswordAuthenticationToken auth = session("operator");
        auth.setDetails(new UiPackScope("plant-hmi"));
        bind(bearerRequest(), auth);

        assertThat(resolver.resolve().kind()).isEqualTo(AuditActorKind.HUMAN_UI);
    }

    @Test
    void localRoleHeaderSimulationIsUnknown() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-ISPF-Role", "admin");
        request.addHeader(AuditActorResolver.CLIENT_HEADER, "web-console");
        bind(request, tagged(SourceTaggedAuthenticationToken.Source.ROLE_HEADER, "admin"));

        AuditActor actor = resolver.resolve();

        assertThat(actor.kind()).isEqualTo(AuditActorKind.UNKNOWN);
        assertThat(actor.authMethod()).isEqualTo("role_header");
    }

    @Test
    void federationDelegatedPrincipalIsUnknown() {
        MockHttpServletRequest request = bearerRequest();
        request.addHeader(AuditActorResolver.CLIENT_HEADER, "web-console");
        bind(request, tagged(SourceTaggedAuthenticationToken.Source.FEDERATION_ON_BEHALF, "bob"));

        AuditActor actor = resolver.resolve();

        assertThat(actor.kind()).isEqualTo(AuditActorKind.UNKNOWN);
        assertThat(actor.authMethod()).isEqualTo("federation_on_behalf");
    }

    @Test
    void tenantDelegationDetailsMarkFederationEvenWithoutTag() {
        UsernamePasswordAuthenticationToken auth = user("bob");
        auth.setDetails(new DelegatedTenantAuthenticationDetails("acme"));
        bind(bearerRequest(), auth);

        assertThat(resolver.resolve().authMethod()).isEqualTo("federation_on_behalf");
    }

    @Test
    void spoofedOnBehalfHeaderDoesNotChangeSessionPrincipal() {
        MockHttpServletRequest request = bearerRequest();
        request.addHeader("X-ISPF-On-Behalf-Of-User", "bob");
        request.addHeader("X-ISPF-On-Behalf-Of-Roles", "admin");
        bind(request, session("alice"));

        AuditActor actor = resolver.resolve();

        assertThat(actor.authMethod()).isEqualTo("session_token");
        assertThat(actor.kind()).isEqualTo(AuditActorKind.API_TOKEN);
        assertThat(actor.username()).isEqualTo("alice");
    }

    @Test
    void spoofedBearerAndConsoleHeadersDoNotUpgradeUntaggedPrincipal() {
        MockHttpServletRequest request = bearerRequest();
        request.addHeader(AuditActorResolver.CLIENT_HEADER, "web-console");
        bind(request, user("admin"));

        AuditActor actor = resolver.resolve();

        assertThat(actor.authMethod()).isEqualTo("other");
        assertThat(actor.kind()).isEqualTo(AuditActorKind.UNKNOWN);
    }

    @Test
    void clientHeaderCannotClaimAgentOrSystem() {
        for (String claimed : List.of("ai_agent", "ai-agent", "mcp", "system", "federation")) {
            MockHttpServletRequest request = bearerRequest();
            request.addHeader(AuditActorResolver.CLIENT_HEADER, claimed);
            bind(request, session("alice"));

            assertThat(resolver.resolve().kind()).as(claimed).isEqualTo(AuditActorKind.API_TOKEN);
        }
    }

    @Test
    void consoleHeaderWithoutAuthenticationStaysUnknown() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(AuditActorResolver.CLIENT_HEADER, "web-console");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        AuditActor actor = resolver.resolve();

        assertThat(actor.kind()).isEqualTo(AuditActorKind.UNKNOWN);
        assertThat(actor.authMethod()).isEqualTo("none");
    }

    @Test
    void anonymousRequestIsUnknownNotSystem() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));

        assertThat(resolver.resolve().kind()).isEqualTo(AuditActorKind.UNKNOWN);
    }

    @Test
    void agentScopeWinsOverConsoleHeaderAndCarriesChannel() {
        MockHttpServletRequest request = bearerRequest();
        request.addHeader(AuditActorResolver.CLIENT_HEADER, "web-console");
        UsernamePasswordAuthenticationToken auth = user("alice");
        bind(request, auth);

        AuditActor actor = AuditActorScope.supplyAsAgent(
                new AuditActorScope.AgentInvocation(AuditActorScope.CHANNEL_MCP, "s-1", "import_package", auth),
                resolver::resolve
        );

        assertThat(actor.kind()).isEqualTo(AuditActorKind.AI_AGENT);
        assertThat(actor.username()).isEqualTo("alice");
        assertThat(actor.toDetails())
                .containsEntry("channel", "mcp")
                .containsEntry("agentSessionId", "s-1")
                .containsEntry("agentTool", "import_package");
        assertThat(AuditActorScope.current()).isEmpty();
    }

    @Test
    void agentScopeWithoutSecurityContextUsesScopeAuthentication() {
        AuditActor actor = AuditActorScope.supplyAsAgent(
                new AuditActorScope.AgentInvocation(AuditActorScope.CHANNEL_AGENT, null, "rollback", user("dev")),
                resolver::resolve
        );

        assertThat(actor.kind()).isEqualTo(AuditActorKind.AI_AGENT);
        assertThat(actor.username()).isEqualTo("dev");
    }

    @Test
    void outerAgentInvocationIsKept() {
        String channel = AuditActorScope.supplyAsAgent(
                new AuditActorScope.AgentInvocation(AuditActorScope.CHANNEL_MCP, null, "outer", null),
                () -> AuditActorScope.supplyAsAgent(
                        new AuditActorScope.AgentInvocation(AuditActorScope.CHANNEL_AGENT, null, "inner", null),
                        () -> AuditActorScope.current().orElseThrow().channel()
                )
        );

        assertThat(channel).isEqualTo("mcp");
    }

    @Test
    void tenantIsRecordedForTenantPrincipal() {
        when(tenantScopeService.resolveTenantId(any())).thenReturn(Optional.of("acme"));
        bind(bearerRequest(), session("acme-admin"));

        Map<String, Object> details = resolver.resolve().toDetails();

        assertThat(details).containsEntry("tenantScope", "tenant").containsEntry("tenantId", "acme");
    }

    @Test
    void tenantDirectoryFailureIsFlaggedNotGuessed() {
        when(tenantScopeService.resolveTenantId(any())).thenThrow(new IllegalStateException("down"));
        bind(bearerRequest(), session("someone"));

        Map<String, Object> details = resolver.resolve().toDetails();

        assertThat(details).containsEntry("tenantResolved", false).doesNotContainKey("tenantId");
    }

    @Test
    void reasonHeaderIsTrimmedAndCapped() {
        MockHttpServletRequest request = bearerRequest();
        request.addHeader(AuditActorResolver.REASON_HEADER, "  hotfix\tINC-42  ");
        bind(request, user("alice"));

        assertThat(resolver.resolve().reason()).isEqualTo("hotfix INC-42");
        assertThat(AuditActorResolver.sanitizeReason("retry with https://u:p4ss@git.example.com/r.git"))
                .isEqualTo("retry with https://[REDACTED]@git.example.com/r.git");
        assertThat(AuditActorResolver.sanitizeReason("x".repeat(900))).hasSize(AuditActorResolver.MAX_REASON_LENGTH);
        assertThat(AuditActorResolver.sanitizeReason("   ")).isNull();
    }

    private static MockHttpServletRequest bearerRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer abc");
        return request;
    }

    private static UsernamePasswordAuthenticationToken session(String name) {
        return tagged(SourceTaggedAuthenticationToken.Source.SESSION_TOKEN, name);
    }

    private static UsernamePasswordAuthenticationToken tagged(SourceTaggedAuthenticationToken.Source source, String name) {
        return new SourceTaggedAuthenticationToken(source, name, null, List.of(new SimpleGrantedAuthority("ROLE_admin")));
    }

    private static UsernamePasswordAuthenticationToken user(String name) {
        return new UsernamePasswordAuthenticationToken(name, null, List.of(new SimpleGrantedAuthority("ROLE_admin")));
    }

    private static void bind(MockHttpServletRequest request, UsernamePasswordAuthenticationToken auth) {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
