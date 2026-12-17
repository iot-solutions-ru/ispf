package com.ispf.server.security;

import com.ispf.server.security.acl.VariableAclRequestContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class SimMemberAclFilterTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        assertThat(VariableAclRequestContext.isMemberEnforced()).isFalse();
    }

    @Test
    void enablesMemberForSimApiPrefix() throws Exception {
        AtomicBoolean memberInside = new AtomicBoolean(false);
        filter("/api/v1/sim/runs/demo", null, memberInside);
        assertThat(memberInside).isTrue();
        assertThat(VariableAclRequestContext.isMemberEnforced()).isFalse();
    }

    @Test
    void doesNotEnableMemberForOtherApis() throws Exception {
        AtomicBoolean memberInside = new AtomicBoolean(true);
        filter("/api/v1/objects", null, memberInside);
        assertThat(memberInside).isFalse();
    }

    @Test
    void doesNotMatchSimulatorPrefixCollision() throws Exception {
        AtomicBoolean memberInside = new AtomicBoolean(true);
        filter("/api/v1/simulator", null, memberInside);
        assertThat(memberInside).isFalse();
    }

    @Test
    void stripsServletContextPathBeforePrefixMatch() throws Exception {
        AtomicBoolean memberInside = new AtomicBoolean(false);
        filter("/ispf/api/v1/sim/models", "/ispf", memberInside);
        assertThat(memberInside).isTrue();
    }

    private static void filter(String requestUri, String contextPath, AtomicBoolean memberInside)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", requestUri);
        request.setRequestURI(requestUri);
        if (contextPath != null) {
            request.setContextPath(contextPath);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        new SimMemberAclFilter().doFilter(request, response, (req, res) ->
                memberInside.set(VariableAclRequestContext.isMemberEnforced())
        );
    }
}
