package com.ispf.server.application.bundle;

import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.application.bundle.ApplicationBundleDeployService.BundleWorkflow;
import com.ispf.server.dashboard.DashboardService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.object.ObjectTemplateService;
import com.ispf.server.workflow.OperatorAppInstallScope;
import com.ispf.server.workflow.WorkflowService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BundleWorkflowOperatorAppInstallTest {

    private static final String PATH = "root.platform.workflows.mes-work-order-dispatch";

    @Mock
    private ObjectManager objectManager;
    @Mock
    private ObjectTemplateService objectTemplateService;
    @Mock
    private DashboardService dashboardService;
    @Mock
    private WorkflowService workflowService;
    @Mock
    private ObjectTree tree;
    @Mock
    private PlatformObject workflow;

    @Test
    void deployWorkflowAcceptsTheDeclaredOperatorAppBeforeTheStoreHasIt() throws Exception {
        when(objectManager.tree()).thenReturn(tree);
        when(tree.findByPath(PATH)).thenReturn(Optional.of(workflow));
        when(workflowService.updateOperatorAppId(PATH, "mes-platform")).thenAnswer(invocation -> {
            assertThat(OperatorAppInstallScope.accepts("mes-platform")).isTrue();
            return null;
        });
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<com.ispf.server.sim.SimModelService> simModels =
                org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class);
        ApplicationBundleMetadataService metadata = new ApplicationBundleMetadataService(
                objectManager,
                objectTemplateService,
                dashboardService,
                workflowService,
                simModels
        );

        metadata.deployWorkflow(new BundleWorkflow(
                PATH,
                null,
                null,
                "mes-platform",
                null,
                null,
                null,
                null,
                null,
                null
        ));

        verify(workflowService).updateOperatorAppId(PATH, "mes-platform");
        assertThat(OperatorAppInstallScope.accepts("mes-platform")).isFalse();
    }
}
