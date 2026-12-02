package com.ispf.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for the generated OpenAPI 3 specification endpoints ({@code /v3/api-docs}).
 */
@ConfigurationProperties(prefix = "ispf.openapi")
public class OpenApiProperties {

    /**
     * Access gate for the default non-admin OpenAPI contract ({@code /v3/api-docs} and {@code /v3/api-docs/platform}).
     * {@code /v3/api-docs/admin} always requires {@link IspfRoles#ROLES_ADMIN}.
     */
    public enum AccessLevel {
        PUBLIC,
        READ,
        CONFIG,
        ADMIN
    }

    private boolean enabled = true;
    private AccessLevel accessLevel = AccessLevel.CONFIG;
    private boolean includeAdminEndpoints = false;
    private boolean adminGroupEnabled = true;
    /**
     * Optional absolute or relative base URL published in {@code servers}. Blank (default) publishes no
     * {@code servers}, so springdoc and clients resolve the base URL from the incoming request.
     */
    private String serverUrl = "";

    public String getServerUrl() {
        return serverUrl;
    }

    public void setServerUrl(String serverUrl) {
        this.serverUrl = serverUrl;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public AccessLevel getAccessLevel() {
        return accessLevel;
    }

    public void setAccessLevel(AccessLevel accessLevel) {
        this.accessLevel = accessLevel;
    }

    public boolean isIncludeAdminEndpoints() {
        return includeAdminEndpoints;
    }

    public void setIncludeAdminEndpoints(boolean includeAdminEndpoints) {
        this.includeAdminEndpoints = includeAdminEndpoints;
    }

    public boolean isAdminGroupEnabled() {
        return adminGroupEnabled;
    }

    public void setAdminGroupEnabled(boolean adminGroupEnabled) {
        this.adminGroupEnabled = adminGroupEnabled;
    }
}
