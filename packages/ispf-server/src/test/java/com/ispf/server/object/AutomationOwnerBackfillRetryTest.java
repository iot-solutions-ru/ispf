package com.ispf.server.object;

import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.platform.ClusterPlatformBootstrapService;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.spi.AuthorInvocationScope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AutomationOwnerBackfillRetryTest {

    private static final String DELETE_MARKER = "DELETE FROM platform_upgrade_tasks WHERE task_id = ?";

    @Test
    void markerStaysWhenAnyNodeFailsAndIsClearedOnceARetrySucceedsEverywhere() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(AutomationOwnerBackfill.TASK_ID))).thenReturn(1);
        ObjectManager objectManager = mock(ObjectManager.class);
        ObjectTree tree = mock(ObjectTree.class);
        String healthyPath = "root.platform.schedules.ok";
        String flakyPath = "root.platform.schedules.flaky";
        PlatformObject healthy = node(healthyPath);
        PlatformObject flaky = node(flakyPath);
        when(objectManager.tree()).thenReturn(tree);
        when(tree.all()).thenReturn(List.of(healthy, flaky));
        SystemObjectStructureService structure = mock(SystemObjectStructureService.class);
        when(structure.assignOwnerIfBlank(healthyPath, AuthorInvocationScope.SYSTEM_OWNER))
                .thenReturn(true)
                .thenReturn(false);
        IllegalStateException outage = new IllegalStateException("variable store unavailable");
        when(structure.assignOwnerIfBlank(flakyPath, AuthorInvocationScope.SYSTEM_OWNER))
                .thenThrow(outage)
                .thenThrow(outage)
                .thenReturn(true);
        BindingRulesService rules = mock(BindingRulesService.class);
        AuthorPrincipalResolver resolver = mock(AuthorPrincipalResolver.class);
        when(resolver.isRbacEnforced()).thenReturn(true);
        when(resolver.enabledUsername(org.mockito.ArgumentMatchers.any())).thenReturn(Optional.empty());
        @SuppressWarnings("unchecked")
        ObjectProvider<ClusterPlatformBootstrapService> cluster = mock(ObjectProvider.class);

        AutomationOwnerBackfill backfill =
                new AutomationOwnerBackfill(jdbc, objectManager, structure, rules, resolver, cluster);

        AutomationOwnerBackfill.Result first = backfill.backfill();
        assertThat(first.failures()).isEqualTo(1);
        assertThat(first.objects()).isEqualTo(1);

        backfill.backfillOnce();
        verify(jdbc, never()).update(DELETE_MARKER, AutomationOwnerBackfill.TASK_ID);

        backfill.backfillOnce();
        verify(jdbc, times(1)).update(DELETE_MARKER, AutomationOwnerBackfill.TASK_ID);
    }

    @Test
    void passStopsAndKeepsTheMarkerWhenTheClusterLeaseIsLost() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectManager objectManager = mock(ObjectManager.class);
        ObjectTree tree = mock(ObjectTree.class);
        PlatformObject first = node("root.platform.schedules.a");
        PlatformObject second = node("root.platform.schedules.b");
        when(objectManager.tree()).thenReturn(tree);
        when(tree.all()).thenReturn(List.of(first, second));
        SystemObjectStructureService structure = mock(SystemObjectStructureService.class);
        when(structure.assignOwnerIfBlank(anyString(), anyString())).thenReturn(true);
        AuthorPrincipalResolver resolver = mock(AuthorPrincipalResolver.class);
        when(resolver.enabledUsername(org.mockito.ArgumentMatchers.any())).thenReturn(Optional.empty());
        @SuppressWarnings("unchecked")
        ObjectProvider<ClusterPlatformBootstrapService> cluster = mock(ObjectProvider.class);
        AutomationOwnerBackfill backfill = new AutomationOwnerBackfill(
                jdbc, objectManager, structure, mock(BindingRulesService.class), resolver, cluster);
        java.util.concurrent.atomic.AtomicInteger checks = new java.util.concurrent.atomic.AtomicInteger();

        AutomationOwnerBackfill.Result result = backfill.backfill(() -> checks.incrementAndGet() <= 1);

        assertThat(result.objects()).isEqualTo(1);
        assertThat(result.failures()).isZero();
        assertThat(result.deferred()).isTrue();
        verify(structure, never()).assignOwnerIfBlank(eq("root.platform.schedules.b"), anyString());
    }

    private static PlatformObject node(String path) {
        PlatformObject node = mock(PlatformObject.class);
        when(node.path()).thenReturn(path);
        when(node.type()).thenReturn(ObjectType.SCHEDULE);
        when(node.lastChangedBy()).thenReturn(null);
        return node;
    }
}
