package com.ispf.server.ai.agent;

import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.sim.SimModelService;
import com.ispf.server.sim.SimTwinBindingService;
import com.ispf.server.sim.SimTwinService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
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
    @Mock
    SimTwinService twinService;
    @Mock
    SimTwinBindingService bindingService;
    @Mock
    SimModelService modelService;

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

    @Test
    void simBindPreviewReturnsParamsInitMatchedUnitCountWarnings() throws Exception {
        Authentication auth = new UsernamePasswordAuthenticationToken("admin", "x");
        AgentContext context = new AgentContext("admin", auth, new AgentRunState());
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("modelPath", "root.platform.sim-models.demo");
        Map<String, Object> document = Map.of("format", "sim-model-v1", "id", "demo");
        args.put("document", document);

        when(tenantVirtualRootService.toCanonical(eq("root.platform.sim-models.demo"), eq(auth)))
                .thenReturn("root.platform.sim-models.demo");
        when(tenantScopeService.isPathVisible(eq("root.platform.sim-models.demo"), eq(auth)))
                .thenReturn(true);

        Map<String, Object> preview = new LinkedHashMap<>();
        preview.put("params", Map.of("craneCount", 4.0));
        preview.put("initState", Map.of("store.a", 1.0));
        preview.put("init", Map.of("store.a", 1.0));
        preview.put("matchedUnitCount", 2);
        preview.put("warnings", List.of("unresolved speed"));
        when(bindingService.preview(eq(document), eq("root.platform.sim-models.demo"))).thenReturn(preview);

        PlatformAgentTool tool = AgentSimTwinTools.all(
                        twinService,
                        bindingService,
                        modelService,
                        objectAccessService,
                        tenantScopeService,
                        tenantVirtualRootService)
                .stream()
                .filter(t -> "sim_bind_preview".equals(t.name()))
                .findFirst()
                .orElseThrow();

        Map<String, Object> result = tool.execute(args, context);

        assertThat(result.get("status")).isEqualTo("OK");
        assertThat(result.get("params")).isEqualTo(Map.of("craneCount", 4.0));
        assertThat(result.get("init")).isEqualTo(Map.of("store.a", 1.0));
        assertThat(result.get("matchedUnitCount")).isEqualTo(2);
        assertThat(result.get("warnings")).isEqualTo(List.of("unresolved speed"));
        verify(objectAccessService).requireRead("root.platform.sim-models.demo", auth);
        verify(modelService, never()).getModelDocument(any());
        verify(bindingService).preview(document, "root.platform.sim-models.demo");
    }

    @Test
    void simBindPreviewLoadsDocumentWhenOverrideMissing() throws Exception {
        Authentication auth = new UsernamePasswordAuthenticationToken("admin", "x");
        AgentContext context = new AgentContext("admin", auth, new AgentRunState());
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("modelPath", "root.platform.sim-models.demo");
        Map<String, Object> loaded = Map.of("format", "sim-model-v1", "id", "loaded");

        when(tenantVirtualRootService.toCanonical(eq("root.platform.sim-models.demo"), eq(auth)))
                .thenReturn("root.platform.sim-models.demo");
        when(tenantScopeService.isPathVisible(eq("root.platform.sim-models.demo"), eq(auth)))
                .thenReturn(true);
        when(modelService.getModelDocument("root.platform.sim-models.demo")).thenReturn(loaded);
        when(bindingService.preview(eq(loaded), eq("root.platform.sim-models.demo")))
                .thenReturn(Map.of(
                        "params", Map.of(),
                        "init", Map.of(),
                        "matchedUnitCount", 0,
                        "warnings", List.of()
                ));

        PlatformAgentTool tool = AgentSimTwinTools.all(
                        twinService,
                        bindingService,
                        modelService,
                        objectAccessService,
                        tenantScopeService,
                        tenantVirtualRootService)
                .stream()
                .filter(t -> "sim_bind_preview".equals(t.name()))
                .findFirst()
                .orElseThrow();

        Map<String, Object> result = tool.execute(args, context);
        assertThat(result.get("status")).isEqualTo("OK");
        verify(modelService).getModelDocument("root.platform.sim-models.demo");
    }

    @Test
    void simBindPreviewDeniesCrossTenantWithoutCallingPreview() throws Exception {
        Authentication auth = new UsernamePasswordAuthenticationToken("tenant-a", "x");
        AgentContext context = new AgentContext("tenant-a", auth, new AgentRunState());
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("modelPath", "root.tenant.b.platform.sim-models.secret");

        when(tenantVirtualRootService.toCanonical(eq("root.tenant.b.platform.sim-models.secret"), eq(auth)))
                .thenReturn("root.tenant.b.platform.sim-models.secret");
        when(tenantScopeService.isPathVisible(eq("root.tenant.b.platform.sim-models.secret"), eq(auth)))
                .thenReturn(false);

        PlatformAgentTool tool = AgentSimTwinTools.all(
                        twinService,
                        bindingService,
                        modelService,
                        objectAccessService,
                        tenantScopeService,
                        tenantVirtualRootService)
                .stream()
                .filter(t -> "sim_bind_preview".equals(t.name()))
                .findFirst()
                .orElseThrow();

        Map<String, Object> result = tool.execute(args, context);
        assertThat(result.get("status")).isEqualTo("ERROR");
        assertThat(String.valueOf(result.get("error"))).contains("Tenant scope denied");
        verify(bindingService, never()).preview(any(), any());
        verify(modelService, never()).getModelDocument(any());
    }

    @Test
    void enforceOptionalModelPathThrowsWhenTenantScopeDenies() {
        Authentication auth = new UsernamePasswordAuthenticationToken("tenant-a", "x");
        AgentContext context = new AgentContext("tenant-a", auth, new AgentRunState());
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("modelPath", "root.tenant.b.platform.sim-models.x");

        when(tenantVirtualRootService.toCanonical(any(), eq(auth)))
                .thenReturn("root.tenant.b.platform.sim-models.x");
        when(tenantScopeService.isPathVisible(eq("root.tenant.b.platform.sim-models.x"), eq(auth)))
                .thenReturn(false);

        assertThatThrownBy(() -> AgentSimTwinTools.enforceOptionalModelPath(
                args, context, objectAccessService, tenantScopeService, tenantVirtualRootService, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Tenant scope denied");
        verify(objectAccessService, never()).requireRead(any(), any());
    }
}
