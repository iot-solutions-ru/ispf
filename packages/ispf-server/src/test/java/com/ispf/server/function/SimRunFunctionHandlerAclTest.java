package com.ispf.server.function;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.sim.SimExperimentService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SimRunFunctionHandlerAclTest {

    private static final String HUB = "root.platform.singleton-blueprints.nmtp-sim-hub-v1";
    private static final String MODEL = "root.platform.sim-models.secret";
    private static final String VIRTUAL = "t.secret";

    private ObjectManager objectManager;
    private SimExperimentService experimentService;
    private ObjectAccessService objectAccessService;
    private AuthorPrincipalResolver authorPrincipalResolver;
    private TenantVirtualRootService tenantVirtualRootService;
    private TenantScopeService tenantScopeService;
    private SimRunFunctionHandler handler;
    private Authentication caller;

    @BeforeEach
    void setUp() {
        objectManager = mock(ObjectManager.class);
        experimentService = mock(SimExperimentService.class);
        objectAccessService = mock(ObjectAccessService.class);
        authorPrincipalResolver = mock(AuthorPrincipalResolver.class);
        tenantVirtualRootService = mock(TenantVirtualRootService.class);
        tenantScopeService = mock(TenantScopeService.class);
        handler = new SimRunFunctionHandler(
                objectManager, experimentService, objectAccessService, authorPrincipalResolver);
        handler.setTenantServices(tenantScopeService, tenantVirtualRootService);
        caller = new UsernamePasswordAuthenticationToken("operator", "n/a");
        when(authorPrincipalResolver.currentAuthentication()).thenReturn(caller);
        when(authorPrincipalResolver.authorName(caller)).thenReturn("operator");
        when(tenantVirtualRootService.toCanonical(anyString(), any())).thenAnswer(inv -> {
            String path = inv.getArgument(0);
            return VIRTUAL.equals(path) ? MODEL : path;
        });
    }

    @Test
    void invokeRequiresWriteOnCanonicalModelPath() {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "denied"))
                .when(objectAccessService).requireWrite(eq(MODEL), any());
        DataSchema inSchema = DataSchema.builder("in").field("modelPath", FieldType.STRING).build();
        DataRecord input = DataRecord.single(inSchema, Map.of("modelPath", VIRTUAL));

        assertThatThrownBy(() -> handler.invoke(HUB, "simRun", input))
                .isInstanceOf(ResponseStatusException.class);
        verify(tenantScopeService).requirePathInScope(eq(MODEL), any());
        verify(experimentService, never()).createAndQueueRun(anyString(), any(), any(), anyString(), anyBoolean());
    }

    @Test
    void toDoubleMapRejectsNonNumericWithParamName() {
        assertThatThrownBy(() -> SimExperimentService.toDoubleMap(Map.of("craneCount", "abc")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("craneCount");
    }

    @Test
    void paramsIntegersAreCoercedToDouble() {
        when(experimentService.createAndQueueRun(eq(MODEL), any(), any(), eq("operator"), eq(true)))
                .thenReturn(Map.of("runId", "r1", "jobId", "j1", "status", "QUEUED"));
        DataRecord input = mock(DataRecord.class);
        when(input.firstRow()).thenReturn(Map.of(
                "modelPath", MODEL,
                "params", Map.of("k", 5)
        ));

        DataRecord out = handler.invoke(HUB, "simRun", input);
        assertThat(out.firstRow().get("error_code")).isEqualTo("OK");
        verify(experimentService).createAndQueueRun(
                eq(MODEL),
                eq(Map.of("k", 5.0)),
                eq(null),
                eq("operator"),
                eq(true)
        );
    }

    @Test
    void toDoubleMapHelperCoercesNumbers() {
        assertThat(SimExperimentService.toDoubleMap(Map.of("a", 1, "b", 2.5)))
                .containsEntry("a", 1.0)
                .containsEntry("b", 2.5);
    }

    @Test
    void supportsChecksFunctionPresence() {
        ObjectTree tree = mock(ObjectTree.class);
        PlatformObject node = mock(PlatformObject.class);
        when(objectManager.tree()).thenReturn(tree);
        when(tree.findByPath(HUB)).thenReturn(Optional.of(node));
        when(node.functions()).thenReturn(Map.of("simRun", mock(FunctionDescriptor.class)));
        assertThat(handler.supports(HUB, "simRun")).isTrue();
        assertThat(handler.supports(HUB, "other")).isFalse();
    }
}
