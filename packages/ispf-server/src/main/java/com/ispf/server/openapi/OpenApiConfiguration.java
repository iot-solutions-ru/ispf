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

    private static final String REPO_BLOB_URL = "https://github.com/iot-solutions-ru/ispf/blob/main/";
    private static final String LICENSE_OVERVIEW_URL = REPO_BLOB_URL + "docs/en/license.md";
    private static final String LICENSE_AGPL_URL = REPO_BLOB_URL + "LICENSE";
    private static final String LICENSE_COMMERCIAL_URL = REPO_BLOB_URL + "LICENSE-COMMERCIAL.md";

    @Bean
    public OpenAPI ispfOpenApi(
            ObjectProvider<BuildProperties> buildPropertiesProvider,
            OpenApiProperties properties
    ) {
        BuildProperties buildProperties = buildPropertiesProvider.getIfAvailable();
        String version = buildProperties != null && buildProperties.getVersion() != null
                ? buildProperties.getVersion()
                : "0.1.0";

        OpenAPI openApi = new OpenAPI()
                .info(new Info()
                        .title("ISPF Platform API")
                        .version(version)
                        .description(
                                "Machine-readable OpenAPI 3 contract generated from ISPF server controllers. "
                                        + "Default /v3/api-docs and /v3/api-docs/platform omit admin-only and "
                                        + "internal endpoints; /v3/api-docs/admin exposes the full administrative API "
                                        + "to admin principals. ISPF is dual-licensed: AGPL-3.0 (" + LICENSE_AGPL_URL
                                        + ") or a commercial license (" + LICENSE_COMMERCIAL_URL + ")."
                        )
                        .license(dualLicense()))
                .components(new Components()
                        .addSecuritySchemes(BEARER_SCHEME_NAME, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Platform Bearer token or OIDC JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME_NAME));
        String serverUrl = properties.getServerUrl();
        if (serverUrl != null && !serverUrl.isBlank()) {
            openApi.servers(List.of(new Server().url(serverUrl.trim())));
        }
        return openApi;
    }

    private static License dualLicense() {
        License license = new License()
                .name("AGPL-3.0-only OR LicenseRef-ISPF-Commercial")
                .url(LICENSE_OVERVIEW_URL);
        return license;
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
