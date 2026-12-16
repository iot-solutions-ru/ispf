package com.ispf.server.ai.agent;

import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentSimTwinToolsTest {

    @Mock
    ObjectAccessService objectAccessService;
    @Mock
    TenantScopeService tenantScopeService;
    @Mock
    TenantVirtualRootService tenantVirtualRootService;

    @Test
    void enforceOptionalModelPathCanonicalizesBeforeAcl() {
        Authentication auth = new UsernamePasswordAuthenticationToken("admin", "x");
        AgentContext context = new AgentContext("admin", auth, new AgentRunState());
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("modelPath", "root.platform.sim.models.m1");

        when(tenantVirtualRootService.toCanonical(eq("root.platform.sim.models.m1"), eq(auth)))
                .thenReturn("root.tenant.acme.platform.sim.models.m1");
        when(tenantScopeService.isPathVisible(eq("root.tenant.acme.platform.sim.models.m1"), eq(auth)))
                .thenReturn(true);

        AgentSimTwinTools.enforceOptionalModelPath(
                args, context, objectAccessService, tenantScopeService, tenantVirtualRootService, true);

        assertThat(args.get("modelPath")).isEqualTo("root.tenant.acme.platform.sim.models.m1");
        verify(objectAccessService).requireWrite("root.tenant.acme.platform.sim.models.m1", auth);
        verify(tenantScopeService).isPathVisible("root.tenant.acme.platform.sim.models.m1", auth);
        verify(tenantVirtualRootService).toCanonical(any(), eq(auth));
    }
}
