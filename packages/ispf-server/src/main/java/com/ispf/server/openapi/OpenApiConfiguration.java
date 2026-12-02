package com.ispf.server.openapi;

import com.ispf.server.config.OpenApiProperties;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Generates and customizes the OpenAPI 3 specification from Spring MVC controllers without
 * coupling controllers to Swagger annotations.
 */
@Configuration
@ConditionalOnProperty(prefix = "ispf.openapi", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(OpenApiProperties.class)
public class OpenApiConfiguration {

    public static final String BEARER_SCHEME_NAME = "bearerAuth";

    @Bean
    public OpenAPI ispfOpenApi(ObjectProvider<BuildProperties> buildPropertiesProvider) {
        BuildProperties buildProperties = buildPropertiesProvider.getIfAvailable();
        String version = buildProperties != null && buildProperties.getVersion() != null
                ? buildProperties.getVersion()
                : "0.1.0";

        return new OpenAPI()
                .info(new Info()
                        .title("ISPF Platform API")
                        .version(version)
                        .description(
                                "Machine-readable OpenAPI 3 contract generated from ISPF server controllers. "
                                        + "Default /v3/api-docs and /v3/api-docs/platform omit admin-only and "
                                        + "internal endpoints; /v3/api-docs/admin exposes the full administrative API "
                                        + "to admin principals."
                        )
                        .license(new License()
                                .name("Apache-2.0")
                                .url("https://www.apache.org/licenses/LICENSE-2.0")))
                .servers(List.of(new Server()
                        .url("http://localhost:8080")
                        .description("Default local ISPF server base URL")))
                .components(new Components()
                        .addSecuritySchemes(BEARER_SCHEME_NAME, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Platform Bearer token or OIDC JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME_NAME));
    }

    @Bean
    public OpenApiCustomizer defaultOpenApiCustomizer(OpenApiProperties properties) {
        return openApi -> {
            if (!properties.isIncludeAdminEndpoints()) {
                OpenApiEndpointPolicy.filterToNonAdmin(openApi);
            }
            OpenApiEndpointPolicy.normalizeAndSort(openApi);
        };
    }

    @Bean
    public GroupedOpenApi platformOpenApiGroup() {
        return GroupedOpenApi.builder()
                .group("platform")
                .pathsToMatch("/api/v1/**", "/actuator/health")
                .addOpenApiCustomizer(openApi -> {
                    OpenApiEndpointPolicy.filterToNonAdmin(openApi);
                    OpenApiEndpointPolicy.normalizeAndSort(openApi);
                })
                .build();
    }

    @Bean
    @ConditionalOnProperty(prefix = "ispf.openapi", name = "admin-group-enabled", havingValue = "true", matchIfMissing = true)
    public GroupedOpenApi adminOpenApiGroup() {
        return GroupedOpenApi.builder()
                .group("admin")
                .pathsToMatch("/api/v1/**", "/actuator/**")
                .addOpenApiCustomizer(OpenApiEndpointPolicy::normalizeAndSort)
                .build();
    }
}
