package com.ispf.server.tenant.matrix;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CrossTenantAllowlistTest {

    @Test
    void restKeysMustNameExactlyOneRoute() {
        assertThat(CrossTenantAllowlist.isExactKey("rest", "GET /api/v1/tenants/{tenantId}")).isTrue();
        assertThat(CrossTenantAllowlist.isExactKey("rest", "* /api/v1/applications/**")).isFalse();
        assertThat(CrossTenantAllowlist.isExactKey("rest", "POST /api/v1/applications/**")).isFalse();
        assertThat(CrossTenantAllowlist.isExactKey("rest", "GET /api/v1/objects/*")).isFalse();
        assertThat(CrossTenantAllowlist.isExactKey("rest", "/api/v1/tenants")).isFalse();
        assertThat(CrossTenantAllowlist.isExactKey("rest", "get /api/v1/tenants")).isFalse();
    }

    @Test
    void otherSectionsRejectWildcards() {
        assertThat(CrossTenantAllowlist.isExactKey("mcpTools", "deploy_step_finish")).isTrue();
        assertThat(CrossTenantAllowlist.isExactKey("mcpTools", "deploy_step_*")).isFalse();
        assertThat(CrossTenantAllowlist.isExactKey("websocketEndpoints", "/ws/**")).isFalse();
    }

    @Test
    void shippedAllowlistHasNoProblems() {
        assertThat(CrossTenantAllowlist.load().problems()).isEmpty();
    }
}
