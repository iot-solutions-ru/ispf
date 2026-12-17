package com.ispf.server.config;

import com.ispf.server.federation.FederationOnBehalfOfFilter;
import com.ispf.server.security.SimMemberAclFilter;
import com.ispf.server.security.UiPackScopedAccessFilter;
import com.ispf.server.tenant.TenantRlsFilter;
import com.ispf.server.tenant.TenantTreeScopeFilter;
import com.ispf.server.websocket.WebSocketAuthSupport;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableWebSecurity
@Profile("!local & !test")
@EnableConfigurationProperties({IspfSecurityProperties.class, OpenApiProperties.class})
public class SecurityConfig {

    @Bean
    BearerTokenResolver bearerTokenResolver() {
        return request -> WebSocketAuthSupport.bearerFromAuthorization(request.getHeader("Authorization"));
    }

    @Bean
    JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new KeycloakJwtRoleConverter());
        return converter;
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            OpenApiProperties openApiProperties,
            JwtAuthenticationConverter jwtAuthenticationConverter,
            FederationOnBehalfOfFilter onBehalfOfFilter,
            TenantRlsFilter tenantRlsFilter,
            TenantTreeScopeFilter tenantTreeScopeFilter
    ) throws Exception {
        http
                // Stateless JWT / bearer API — no cookie session, CSRF tokens are not applicable.
                // codeql[java/spring-disabled-csrf-protection]
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> IspfAuthorizationRules.apply(auth, openApiProperties))
                .oauth2ResourceServer(oauth2 -> oauth2
                        .bearerTokenResolver(bearerTokenResolver())
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter)))
                // Delegate after JWT channel auth; derive tenant RLS from the delegated principal.
                .addFilterAfter(onBehalfOfFilter, BearerTokenAuthenticationFilter.class)
                .addFilterAfter(tenantRlsFilter, FederationOnBehalfOfFilter.class)
                .addFilterAfter(tenantTreeScopeFilter, TenantRlsFilter.class)
                .addFilterBefore(new UiPackScopedAccessFilter(), AuthorizationFilter.class)
                .addFilterAfter(new SimMemberAclFilter(), UiPackScopedAccessFilter.class);

        return http.build();
    }
}
