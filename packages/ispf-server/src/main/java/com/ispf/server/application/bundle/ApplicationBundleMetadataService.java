package com.ispf.server.application.bundle;

import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.workflow.WorkflowLifecycleStatus;
import com.ispf.server.dashboard.DashboardService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.object.ObjectTemplateService;
import com.ispf.server.sim.SimModelService;
import com.ispf.server.workflow.OperatorAppInstallScope;
import com.ispf.server.workflow.WorkflowService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApplicationBundleMetadataService {

    private final ObjectManager objectManager;
    private final ObjectTemplateService objectTemplateService;
    private final DashboardService dashboardService;
    private final WorkflowService workflowService;
    private final ObjectProvider<SimModelService> simModelService;

    public ApplicationBundleMetadataService(
            ObjectManager objectManager,
            ObjectTemplateService objectTemplateService,
            DashboardService dashboardService,
            WorkflowService workflowService,
            ObjectProvider<SimModelService> simModelService
    ) {
        this.objectManager = objectManager;
        this.objectTemplateService = objectTemplateService;
        this.dashboardService = dashboardService;
        this.workflowService = workflowService;
        this.simModelService = simModelService;
    }

    @Transactional
    public DeployOutcome deployObject(ApplicationBundleDeployService.BundleObject object) {
        String path = objectManager.tree().resolveChildPath(object.parentPath(), object.name());
        var existing = objectManager.tree().findByPath(path);
        if (existing.isPresent()) {
            PlatformObject node = existing.get();
            if (object.displayName() != null) {
                objectManager.updateInfo(path, object.displayName(), object.description() != null ? object.description() : node.description());
            }
            if (object.templateId() != null && !object.templateId().isBlank()) {
                objectTemplateService.applyTemplate(path, object.templateId(), object.parameters());
            }
            return DeployOutcome.UPDATED;
        }
        ObjectType type = ObjectType.valueOf(object.type());
        PlatformObject node = objectManager.create(
                object.parentPath(),
                object.name(),
                type,
                object.displayName() != null ? object.displayName() : object.name(),
                object.description() != null ? object.description() : "",
                object.templateId()
        );
        if (type == ObjectType.DASHBOARD) {
            dashboardService.ensureDashboardStructure(node.path());
        }
        if (type == ObjectType.WORKFLOW) {
            workflowService.ensureWorkflowStructure(node.path());
        }
        if (object.templateId() != null && !object.templateId().isBlank()) {
            objectTemplateService.applyTemplate(path, object.templateId(), object.parameters());
        }
        return DeployOutcome.APPLIED;
    }

    @Transactional
    public DeployOutcome deployDashboard(ApplicationBundleDeployService.BundleDashboard dashboard) {
        ensureLeafObject(
                dashboard.path(),
                ObjectType.DASHBOARD,
                dashboard.title() != null ? dashboard.title() : "Dashboard",
                "dashboard-v1"
        );
        dashboardService.ensureDashboardStructure(dashboard.path());
        if (dashboard.title() != null) {
            dashboardService.updateTitle(dashboard.path(), dashboard.title());
        }
        if (dashboard.layoutJson() != null) {
            dashboardService.saveLayout(dashboard.path(), dashboard.layoutJson());
        }
        if (dashboard.refreshIntervalMs() != null) {
            dashboardService.updateRefreshInterval(dashboard.path(), dashboard.refreshIntervalMs());
        }
        return DeployOutcome.APPLIED;
    }

    @Transactional
    public DeployOutcome deployWorkflow(ApplicationBundleDeployService.BundleWorkflow workflow) throws Exception {
        String displayName = workflow.title() != null && !workflow.title().isBlank()
                ? workflow.title()
                : workflow.path().substring(workflow.path().lastIndexOf('.') + 1);
        ensureLeafObject(
                workflow.path(),
                ObjectType.WORKFLOW,
                displayName,
                "workflow-v1"
        );
        workflowService.ensureWorkflowStructure(workflow.path());
        if (workflow.bpmnXml() != null && !workflow.bpmnXml().isBlank()) {
            workflowService.saveBpmn(workflow.path(), workflow.bpmnXml());
        }
        workflowService.applyExcellenceContract(
                workflow.path(),
                workflow.title(),
                workflow.inputSchemaJson(),
                workflow.outputSchemaJson(),
                workflow.toolDescription(),
                workflow.sideEffectClass(),
                workflow.webhookSlug()
        );
        if (workflow.status() != null && !workflow.status().isBlank()) {
            workflowService.updateStatus(workflow.path(), WorkflowLifecycleStatus.valueOf(workflow.status()));
        }
        if (workflow.operatorAppId() != null && !workflow.operatorAppId().isBlank()) {
            OperatorAppInstallScope.allow(workflow.operatorAppId(), () ->
                    workflowService.updateOperatorAppId(workflow.path(), workflow.operatorAppId()));
        }
        return DeployOutcome.APPLIED;
    }

    @Transactional
    public DeployOutcome deploySimModel(ApplicationBundleDeployService.BundleSimModel model) {
        SimModelService service = simModelService.getIfAvailable();
        if (service == null) {
            throw new IllegalStateException("SimModelService is not available");
        }
        if (model.name() == null || model.name().isBlank()) {
            throw new IllegalArgumentException("simModels[].name is required");
        }
        if (model.document() == null || model.document().isEmpty()) {
            throw new IllegalArgumentException("simModels[].document is required for " + model.name());
        }
        String path = service.createModel(
                model.parentPath(),
                model.name(),
                model.displayName(),
                model.document()
        );
        return objectManager.tree().findByPath(path).isPresent() ? DeployOutcome.APPLIED : DeployOutcome.UPDATED;
    }

    private void ensureLeafObject(String path, ObjectType type, String displayName, String templateId) {
        if (objectManager.tree().findByPath(path).isPresent()) {
            return;
        }
        int lastDot = path.lastIndexOf('.');
        if (lastDot <= 0) {
            throw new IllegalArgumentException("Invalid object path: " + path);
        }
        objectManager.create(
                path.substring(0, lastDot),
                path.substring(lastDot + 1),
                type,
                displayName,
                "",
                templateId
        );
    }

    public enum DeployOutcome {
        APPLIED,
        UPDATED,
        SKIPPED
    }
}
