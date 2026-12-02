package com.ispf.server.openapi;

import com.ispf.server.config.WebConsoleSecurity;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenApiEndpointPolicyTest {

    @Test
    void filterToNonAdminDropsAdminPathsAndOrphanSchemasWhileKeepingTransitiveRefs() {
        OpenAPI openApi = new OpenAPI()
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .paths(new Paths()
                        .addPathItem("/api/v1/info", new PathItem().get(
                                new Operation().responses(new ApiResponses().addApiResponse("200",
                                        jsonResponse("#/components/schemas/InfoDto")))))
                        .addPathItem("/api/v1/objects", new PathItem().get(
                                new Operation().responses(new ApiResponses().addApiResponse("200",
                                        jsonResponse("#/components/schemas/ObjectEnvelope")))))
                        .addPathItem("/api/v1/security/users", new PathItem().post(
                                new Operation()
                                        .requestBody(new RequestBody().content(new Content().addMediaType(
                                                "application/json",
                                                new MediaType().schema(new Schema<>().$ref("#/components/schemas/AdminUserCreate")))))
                                        .responses(new ApiResponses().addApiResponse("200", new ApiResponse().description("OK")))))
                        .addPathItem("/api/v1/alarm-shelves/requests/{id}/approve", new PathItem().post(
                                new Operation().responses(new ApiResponses().addApiResponse("200", new ApiResponse().description("OK")))))
                        .addPathItem("/api/v1/ai/agent/sessions/{sessionId}/audit", new PathItem().get(
                                new Operation().responses(new ApiResponses().addApiResponse("200", new ApiResponse().description("OK")))))
                        .addPathItem("/api/v1/platform/backup/export", new PathItem().post(
                                new Operation().responses(new ApiResponses().addApiResponse("200",
                                        jsonResponse("#/components/schemas/BackupExport")))))
                )
                .components(new Components().schemas(Map.of(
                        "InfoDto", new Schema<>().type("object"),
                        "ObjectEnvelope", new Schema<>().addProperty("items", new ArraySchema().items(
                                new Schema<>().$ref("#/components/schemas/ObjectItem"))),
                        "ObjectItem", new Schema<>().type("object"),
                        "AdminUserCreate", new Schema<>().addProperty("nested",
                                new Schema<>().$ref("#/components/schemas/AdminOnlyNested")),
                        "AdminOnlyNested", new Schema<>().type("object"),
                        "BackupExport", new Schema<>().type("object")
                )));

        OpenApiEndpointPolicy.filterToNonAdmin(openApi);
        OpenApiEndpointPolicy.normalizeAndSort(openApi);

        assertTrue(openApi.getPaths().containsKey("/api/v1/info"));
        assertTrue(openApi.getPaths().containsKey("/api/v1/objects"));
        assertFalse(openApi.getPaths().containsKey("/api/v1/security/users"));
        assertFalse(openApi.getPaths().containsKey("/api/v1/alarm-shelves/requests/{id}/approve"));
        assertFalse(openApi.getPaths().containsKey("/api/v1/ai/agent/sessions/{sessionId}/audit"));
        assertFalse(openApi.getPaths().containsKey("/api/v1/platform/backup/export"));

        assertEquals(
                List.of("InfoDto", "ObjectEnvelope", "ObjectItem"),
                List.copyOf(openApi.getComponents().getSchemas().keySet())
        );
        // Public endpoints get explicit empty security requirement list so clients do not require Bearer.
        assertNotNull(openApi.getPaths().get("/api/v1/info").getGet().getSecurity());
        assertTrue(openApi.getPaths().get("/api/v1/info").getGet().getSecurity().isEmpty());
        // Non-public endpoints inherit global security (operation security null).
        assertNull(openApi.getPaths().get("/api/v1/objects").getGet().getSecurity());
    }

    @Test
    void webConsoleSecurityNeverTreatsOpenApiOrSwaggerAsPublicConsole() {
        for (String path : List.of(
                "/v3/api-docs",
                "/v3/api-docs.yaml",
                "/v3/api-docs/platform",
                "/v3/api-docs/admin",
                "/swagger-ui.html",
                "/swagger-ui/index.html"
        )) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
            req.setRequestURI(path);
            assertFalse(WebConsoleSecurity.isPublicConsoleRequest(req), path);
        }
    }

    private static ApiResponse jsonResponse(String schemaRef) {
        return new ApiResponse()
                .description("OK")
                .content(new Content().addMediaType(
                        "application/json",
                        new MediaType().schema(new Schema<>().$ref(schemaRef))
                ));
    }
}
