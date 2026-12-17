package com.ispf.server.config;

import com.ispf.server.federation.FederationOnBehalfOfFilter;
import com.ispf.server.security.PlatformUserService;
import com.ispf.server.security.SimMemberAclFilter;
import com.ispf.server.security.UiPackScopedAccessFilter;
import com.ispf.server.tenant.TenantRlsFilter;
import com.ispf.server.tenant.TenantTreeScopeFilter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@Profile({"local", "test"})
@EnableConfigurationProperties({IspfSecurityProperties.class, OpenApiProperties.class})
public class LocalSecurityConfig {

    @Bean
    SecurityFilterChain localSecurityFilterChain(
            HttpSecurity http,
            IspfSecurityProperties properties,
            OpenApiProperties openApiProperties,
            PlatformUserService userService,
            FederationOnBehalfOfFilter onBehalfOfFilter,
            TenantRlsFilter tenantRlsFilter,
            TenantTreeScopeFilter tenantTreeScopeFilter
    ) throws Exception {
        http
                // Stateless bearer / local role headers — no cookie session, CSRF tokens are not applicable.
                // codeql[java/spring-disabled-csrf-protection]
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));

        if (properties.isRbacEnabled()) {
            if (properties.isTokenAuthEnabled()) {
                http.addFilterBefore(
                        new LocalBearerTokenFilter(userService),
                        UsernamePasswordAuthenticationFilter.class
                );
            }
            http.addFilterBefore(
                    new LocalRoleHeaderFilter(properties),
                    UsernamePasswordAuthenticationFilter.class
            );
            // Delegate only after channel auth; derive tenant RLS from the delegated principal.
            http.addFilterAfter(onBehalfOfFilter, LocalRoleHeaderFilter.class);
            http.addFilterAfter(tenantRlsFilter, FederationOnBehalfOfFilter.class);
            http.addFilterAfter(tenantTreeScopeFilter, TenantRlsFilter.class);
            http.authorizeHttpRequests(auth -> IspfAuthorizationRules.apply(auth, openApiProperties));
        } else {
            http.addFilterBefore(tenantRlsFilter, UsernamePasswordAuthenticationFilter.class);
            http.addFilterAfter(tenantTreeScopeFilter, TenantRlsFilter.class);
            http.authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        }

        http.addFilterBefore(new UiPackScopedAccessFilter(), AuthorizationFilter.class);
        http.addFilterAfter(new SimMemberAclFilter(), UiPackScopedAccessFilter.class);
        return http.build();
    }
}
