package com.ispf.server.application.bundle;

import com.ispf.core.object.ObjectTree;
import com.ispf.server.application.bundle.ApplicationBundleDeployService.BundleManifest;
import com.ispf.server.application.bundle.ApplicationBundleDeployService.BundleMigration;
import com.ispf.server.application.data.ApplicationDataService;
import com.ispf.server.application.test.FunctionTestRunner;
import com.ispf.server.application.tree.ApplicationObjectTreeService;
import com.ispf.server.application.uipack.HostedUiPackLinkEnricher;
import com.ispf.server.datasource.DataSourceObjectService;
import com.ispf.server.license.CommercialBundleLicenseVerifier;
import com.ispf.server.migration.MigrationObjectService;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApplicationBundleDeployServiceDataSourceTest {

    private static final String APP_ID = "demo";
    private static final String DATA_SOURCE_PATH = "root.platform.data-sources.demo";

    private final ApplicationDataService dataService = mock(ApplicationDataService.class);
    private final MigrationObjectService migrationObjectService = mock(MigrationObjectService.class);
    private ApplicationBundleDeployService service;

    @BeforeEach
    void setUp() {
        ObjectManager objectManager = mock(ObjectManager.class);
        when(objectManager.tree()).thenReturn(new ObjectTree());
        DataSourceObjectService dataSourceObjectService = mock(DataSourceObjectService.class);
        when(dataSourceObjectService.pathForNodeName(APP_ID)).thenReturn(DATA_SOURCE_PATH);
        service = new ApplicationBundleDeployService(
                dataService,
                mock(ApplicationObjectTreeService.class),
                mock(ApplicationBundleSnapshotStore.class),
                mock(ObjectMapper.class),
                dataSourceObjectService,
                migrationObjectService,
                objectManager,
                mock(CommercialBundleLicenseVerifier.class),
                mock(BundleDependencyVerifier.class),
                mock(BundleVisualGroupService.class),
                mock(BundleTreeArtifactsApplier.class),
                mock(BundleOperatorUiSync.class),
                mock(HostedUiPackLinkEnricher.class),
                mock(FunctionTestRunner.class),
                BundleChangeAuditFixtures.recording(mock(com.ispf.server.audit.AuditEventService.class))
        );
    }

    @Test
    void dataSourceIsCheckedBeforeBundleSqlRuns() {
        doThrow(new IllegalStateException("stop after sql"))
                .when(migrationObjectService).applyBundleSql(anyString(), anyString(), anyList());

        Map<String, Object> response = service.deploy(APP_ID, manifest(), false, false);

        InOrder order = inOrder(migrationObjectService);
        order.verify(migrationObjectService).requireExistingDataSource(DATA_SOURCE_PATH);
        order.verify(migrationObjectService).requireAvailableScriptIds(anyList());
        order.verify(migrationObjectService).applyBundleSql(anyString(), anyString(), anyList());
        assertEquals("PARTIAL", response.get("status"));
    }

    @Test
    void collidingScriptIdSkipsBundleSqlAndReportsPartialWithReason() {
        doThrow(new IllegalArgumentException(
                "scriptId kitBundle_a does not match stored scriptId kitBundle.a"))
                .when(migrationObjectService).requireAvailableScriptIds(anyList());

        Map<String, Object> response = service.deploy(APP_ID, manifest(), false, false);

        verify(migrationObjectService, never()).applyBundleSql(any(), any(), any());
        verify(migrationObjectService, never()).recordBundleMigrationNode(any());
        assertEquals("PARTIAL", response.get("status"));
        assertTrue(errors(response).stream().anyMatch(error ->
                error.equals("migrations: scriptId kitBundle_a does not match stored scriptId kitBundle.a")));
    }

    @Test
    void missingDataSourceSkipsBundleSqlAndReportsPartialWithReason() {
        doThrow(new IllegalArgumentException("Unknown data source: " + DATA_SOURCE_PATH))
                .when(migrationObjectService).requireExistingDataSource(DATA_SOURCE_PATH);

        Map<String, Object> response = service.deploy(APP_ID, manifest(), false, false);

        verify(migrationObjectService, never()).applyBundleSql(any(), any(), any());
        assertEquals("PARTIAL", response.get("status"));
        assertEquals(false, response.get("snapshotActive"));
        assertTrue(errors(response).stream().anyMatch(error ->
                error.startsWith("dataSource required for migrations: " + DATA_SOURCE_PATH)
                        && error.contains("Unknown data source: " + DATA_SOURCE_PATH)));
    }

    @Test
    void tenantGuardForbiddenSkipsBundleSqlAndReportsPartialWithReason() {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Tenant callers must use an external data source"))
                .when(migrationObjectService).requireExistingDataSource(DATA_SOURCE_PATH);

        Map<String, Object> response = service.deploy(APP_ID, manifest(), false, false);

        verify(dataService).register(any(), any(), any(), any());
        verify(migrationObjectService, never()).applyBundleSql(any(), any(), any());
        assertEquals("PARTIAL", response.get("status"));
        assertFalse((Boolean) response.get("treeMutated"));
        assertTrue(errors(response).stream().anyMatch(error ->
                error.startsWith("dataSource required for migrations: " + DATA_SOURCE_PATH)
                        && error.contains("Tenant callers must use an external data source")));
    }

    @SuppressWarnings("unchecked")
    private static List<String> errors(Map<String, Object> response) {
        return (List<String>) response.get("errors");
    }

    private static BundleManifest manifest() {
        return new BundleManifest(
                "1.0.0",
                "Demo",
                "",
                null,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(new BundleMigration("init", "CREATE TABLE demo_item (id INT)")),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null,
                null,
                null,
                null,
                List.of(),
                null
        );
    }
}
