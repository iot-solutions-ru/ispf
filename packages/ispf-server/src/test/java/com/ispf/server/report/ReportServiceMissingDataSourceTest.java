package com.ispf.server.report;

import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.report.ReportService.SaveReportDefinitionRequest;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReportServiceMissingDataSourceTest {

    private static final String REPORT = "root.platform.reports.ds-proof";

    @Mock
    private ObjectManager objectManager;

    @Mock
    private ReportTemplateStore templateStore;

    @Mock
    private TenantLocalDataAccessGuard tenantLocalDataAccessGuard;

    private ObjectTree tree;
    private ReportService service;

    @BeforeEach
    void setUp() {
        tree = new ObjectTree();
        PlatformObject report = new PlatformObject(
                "ds-proof", REPORT, ObjectType.REPORT, "ds-proof", "", null);
        tree.register(report);
        when(objectManager.require(REPORT)).thenReturn(report);
        when(objectManager.tree()).thenReturn(tree);
        when(templateStore.strictMode(REPORT)).thenReturn(java.util.Optional.empty());
        when(tenantLocalDataAccessGuard.requireAllowedDataSourceLookupPath(any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        service = new ReportService(
                objectManager,
                null,
                null,
                null,
                null,
                null,
                templateStore,
                null,
                null,
                null,
                null,
                new ObjectMapper(),
                null,
                tenantLocalDataAccessGuard,
                null,
                null
        );
    }

    @Test
    void missingDataSourceIsRejectedBeforeSave() {
        when(tenantLocalDataAccessGuard.requireAllowedDataSourceLookupPath(
                "root.platform.data-sources.ds-missing"))
                .thenReturn("root.platform.data-sources.ds-missing");

        IllegalArgumentException missing = assertThrows(
                IllegalArgumentException.class,
                () -> service.saveDefinition(REPORT, request("root.platform.data-sources.ds-missing"))
        );

        assertEquals("Unknown data source: root.platform.data-sources.ds-missing", missing.getMessage());
        verify(objectManager, never()).setVariableValue(any(), any(), any());
    }

    @Test
    void nonDataSourceObjectIsRejectedAsUnknown() {
        PlatformObject folder = new PlatformObject(
                "not-ds", "root.platform.data-sources.not-ds", ObjectType.DEVICE, "not-ds", "", null);
        tree.register(folder);
        when(tenantLocalDataAccessGuard.requireAllowedDataSourceLookupPath(
                "root.platform.data-sources.not-ds"))
                .thenReturn("root.platform.data-sources.not-ds");

        IllegalArgumentException rejected = assertThrows(
                IllegalArgumentException.class,
                () -> service.saveDefinition(REPORT, request("root.platform.data-sources.not-ds"))
        );

        assertEquals("Unknown data source: root.platform.data-sources.not-ds", rejected.getMessage());
        verify(objectManager, never()).setVariableValue(any(), any(), any());
    }

    @Test
    void paddedMissingPathIsTrimmedBeforeLookup() {
        when(tenantLocalDataAccessGuard.requireAllowedDataSourceLookupPath(
                "root.platform.data-sources.ds-missing"))
                .thenReturn("root.platform.data-sources.ds-missing");

        IllegalArgumentException missing = assertThrows(
                IllegalArgumentException.class,
                () -> service.saveDefinition(REPORT, request("  root.platform.data-sources.ds-missing  "))
        );

        assertEquals("Unknown data source: root.platform.data-sources.ds-missing", missing.getMessage());
        verify(tenantLocalDataAccessGuard)
                .requireAllowedDataSourceLookupPath("root.platform.data-sources.ds-missing");
        verify(objectManager, never()).setVariableValue(any(), any(), any());
    }

    private static SaveReportDefinitionRequest request(String dataSourcePath) {
        return new SaveReportDefinitionRequest(
                "ds-proof",
                dataSourcePath,
                null,
                "SELECT 1 AS value",
                null,
                null,
                null,
                10,
                null,
                null
        );
    }
}
