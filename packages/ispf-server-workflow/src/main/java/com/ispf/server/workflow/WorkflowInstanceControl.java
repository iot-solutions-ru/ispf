package com.ispf.server.workflow;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.plugin.workflow.BpmnProcess;
import com.ispf.plugin.workflow.InstanceStatus;
import com.ispf.plugin.workflow.UserTaskDefinition;
import com.ispf.plugin.workflow.WorkflowConditionEvaluator;
import com.ispf.plugin.workflow.WorkflowEngine;
import com.ispf.plugin.workflow.WorkflowException;
import com.ispf.plugin.workflow.WorkflowInstance;
import com.ispf.server.spi.WorkflowObjectAccess;
import com.ispf.server.persistence.WorkflowInstanceRepository;
import com.ispf.server.persistence.entity.WorkflowInstanceEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Advances a waiting workflow instance: user tasks, signals, messages, timers, and callActivity parents.
 * Transactions stay on {@link WorkflowService}; this type only holds the step sequence.
 */
final class WorkflowInstanceControl {

    private final WorkflowService workflows;
    private final WorkflowObjectAccess objects;
    private final WorkflowEngine workflowEngine;
    private final WorkflowInstanceStore instanceStore;
    private final WorkflowTaskExecutor taskExecutor;
    private final WorkflowConditionFactory conditionFactory;
    private final WorkflowInstanceRepository instanceRepository;

    WorkflowInstanceControl(
            WorkflowService workflows,
            WorkflowObjectAccess objects,
            WorkflowEngine workflowEngine,
            WorkflowInstanceStore instanceStore,
            WorkflowTaskExecutor taskExecutor,
            WorkflowConditionFactory conditionFactory,
            WorkflowInstanceRepository instanceRepository
    ) {
        this.workflows = workflows;
        this.objects = objects;
        this.workflowEngine = workflowEngine;
        this.instanceStore = instanceStore;
        this.taskExecutor = taskExecutor;
        this.conditionFactory = conditionFactory;
        this.instanceRepository = instanceRepository;
    }

    void claimInstance(String instanceId, String operatorId) throws WorkflowException {
        WorkflowInstanceStore.StoredWorkflowInstance stored = loadVisible(instanceId);
        String workflowPath = stored.instance().workflowPath();
        callInWorkflowScope(workflowPath, () -> {
            String bpmnXml = WorkflowService.readString(objects.require(workflowPath), "bpmnXml")
                    .orElseThrow(() -> new WorkflowException("BPMN missing"));
            stored.instance().claim(operatorId);
            BpmnProcess process = workflowEngine.parse(bpmnXml);
            UserTaskDefinition pendingTask = stored.instance().pendingUserTaskId()
                    .map(id -> process.userTasks().get(id))
                    .orElse(null);
            instanceStore.save(stored.instance(), process, stored.triggerObjectPath(), pendingTask);
            return null;
        });
    }

    WorkflowService.WorkflowView completeUserTask(String instanceId, String taskNodeId, String operatorId)
            throws WorkflowException {
        WorkflowInstanceStore.StoredWorkflowInstance stored = loadVisible(instanceId);
        WorkflowInstance instance = stored.instance();
        if (instance.status() != InstanceStatus.WAITING) {
            throw new WorkflowException("Instance is not waiting: " + instanceId);
        }

        String workflowPath = instance.workflowPath();
        return callInWorkflowScope(workflowPath, () -> {
            BpmnProcess process = workflows.parseProcess(workflowPath);

            String userTaskId = taskNodeId != null && !taskNodeId.isBlank()
                    ? taskNodeId
                    : instance.pendingUserTaskId()
                            .orElseThrow(() -> new WorkflowException("No pending user task"));
            UserTaskDefinition userTask = process.userTasks().get(userTaskId);
            if (userTask != null) {
                taskExecutor.executeUserTaskAction(userTask, stored.triggerObjectPath());
            }

            instance.claim(operatorId);
            WorkflowConditionEvaluator evaluator = conditionFactory.forTriggerObjectPath(stored.triggerObjectPath());
            workflowEngine.completeUserTask(
                    instance,
                    process,
                    userTaskId,
                    taskExecutor::executeServiceTask,
                    taskExecutor::executeMessageTask,
                    evaluator
            );
            workflows.finishStep(stored.triggerObjectPath(), instance, process, instance.variables());
            if (instance.status() == InstanceStatus.FAILED) {
                String message = instance.errorMessage();
                throw new WorkflowException(
                        message == null || message.isBlank()
                                ? "Workflow instance failed: " + instanceId
                                : message
                );
            }
            return workflows.getWorkflow(workflowPath);
        });
    }

    Map<String, Object> deliverSignal(String instanceId, String signalName, String operatorId)
            throws WorkflowException {
        if (signalName == null || signalName.isBlank()) {
            throw new WorkflowException("Signal name is required");
        }
        WorkflowInstance instance = resumeWaitingInstance(
                instanceId,
                operatorId,
                waiting -> {
                    if (!waiting.pendingSignalNames().contains(signalName)) {
                        throw new WorkflowException("Instance is not waiting for signal: " + signalName);
                    }
                },
                (waiting, process, evaluator) -> workflowEngine.deliverSignal(
                        waiting,
                        process,
                        signalName,
                        taskExecutor::executeServiceTask,
                        taskExecutor::executeMessageTask,
                        evaluator
                )
        );
        return Map.of(
                "instanceId", instanceId,
                "signal", signalName,
                "status", instance.status().name()
        );
    }

    Map<String, Object> deliverMessage(String instanceId, String messageName, String operatorId)
            throws WorkflowException {
        if (messageName == null || messageName.isBlank()) {
            throw new WorkflowException("Message name is required");
        }
        WorkflowInstance instance = resumeWaitingInstance(
                instanceId,
                operatorId,
                waiting -> {
                    if (!waiting.pendingMessageNames().contains(messageName)) {
                        throw new WorkflowException("Instance is not waiting for message: " + messageName);
                    }
                },
                (waiting, process, evaluator) -> workflowEngine.deliverMessage(
                        waiting,
                        process,
                        messageName,
                        taskExecutor::executeServiceTask,
                        taskExecutor::executeMessageTask,
                        evaluator
                )
        );
        return Map.of(
                "instanceId", instanceId,
                "message", messageName,
                "status", instance.status().name()
        );
    }

    Map<String, Object> fireDueTimers(String instanceId, String operatorId) throws WorkflowException {
        WorkflowInstance instance = resumeWaitingInstance(
                instanceId,
                operatorId,
                waiting -> {
                    if (!waiting.hasDueTimers(System.currentTimeMillis())) {
                        throw new WorkflowException("No due timers for instance: " + instanceId);
                    }
                },
                (waiting, process, evaluator) -> workflowEngine.fireDueTimers(
                        waiting,
                        process,
                        taskExecutor::executeServiceTask,
                        taskExecutor::executeMessageTask,
                        evaluator
                )
        );
        return Map.of(
                "instanceId", instanceId,
                "status", instance.status().name()
        );
    }

    Map<String, Object> deliverSignalByWorkflowPath(String workflowPath, String signalName, String operatorId)
            throws WorkflowException {
        if (workflowPath == null || workflowPath.isBlank()) {
            throw new WorkflowException("Workflow path is required");
        }
        if (signalName == null || signalName.isBlank()) {
            throw new WorkflowException("Signal name is required");
        }
        String canonicalPath = workflows.getWorkflow(workflowPath).path();
        List<WorkflowInstanceEntity> waiting = instanceRepository.findByWorkflowPathAndStatus(
                canonicalPath,
                InstanceStatus.WAITING.name()
        );
        List<String> signaled = new ArrayList<>();
        for (WorkflowInstanceEntity entity : waiting) {
            WorkflowInstanceStore.StoredWorkflowInstance stored = instanceStore.load(entity.getId());
            if (!stored.instance().pendingSignalNames().contains(signalName)) {
                continue;
            }
            deliverSignal(entity.getId(), signalName, operatorId);
            signaled.add(entity.getId());
        }
        return Map.of(
                "workflowPath", canonicalPath,
                "signal", signalName,
                "signaledCount", signaled.size(),
                "instanceIds", signaled
        );
    }

    Map<String, Object> deliverMessageByWorkflowPath(String workflowPath, String messageName, String operatorId)
            throws WorkflowException {
        if (messageName == null || messageName.isBlank()) {
            throw new WorkflowException("Message name is required");
        }
        String canonicalPath = workflowPath;
        if (workflowPath != null && !workflowPath.isBlank()) {
            canonicalPath = ObjectTreeTenantContext.canonicalizeInputPath(workflowPath);
            if (!ObjectTreeTenantContext.current().isUnscoped()) {
                canonicalPath = workflows.getWorkflow(workflowPath).path();
            }
        }
        List<WorkflowInstanceEntity> waiting = instanceRepository.findByWorkflowPathAndStatus(
                canonicalPath,
                InstanceStatus.WAITING.name()
        );
        List<String> delivered = new ArrayList<>();
        for (WorkflowInstanceEntity entity : waiting) {
            WorkflowInstanceStore.StoredWorkflowInstance stored = instanceStore.load(entity.getId());
            if (!stored.instance().pendingMessageNames().contains(messageName)) {
                continue;
            }
            deliverMessage(entity.getId(), messageName, operatorId);
            delivered.add(entity.getId());
        }
        return Map.of(
                "workflowPath", canonicalPath,
                "message", messageName,
                "deliveredCount", delivered.size(),
                "instanceIds", delivered
        );
    }

    void resumeParentCallActivity(
            String parentInstanceId,
            String childInstanceId,
            String childFailedMessage,
            Map<String, String> childVariables
    ) throws WorkflowException {
        WorkflowInstanceStore.StoredWorkflowInstance stored = instanceStore.load(parentInstanceId);
        WorkflowInstance parent = stored.instance();
        if (parent.status() != InstanceStatus.WAITING) {
            return;
        }
        boolean waitingOnChild = parent.waitingTokens().stream()
                .anyMatch(token -> childInstanceId.equals(token.pendingCallChildInstanceId()));
        if (!waitingOnChild) {
            return;
        }

        callInWorkflowScope(parent.workflowPath(), () -> {
            BpmnProcess process = workflows.parseProcess(parent.workflowPath());
            WorkflowConditionEvaluator evaluator = conditionFactory.forTriggerObjectPath(stored.triggerObjectPath());
            workflowEngine.resumeAfterCallActivityChild(
                    parent,
                    process,
                    childInstanceId,
                    childVariables,
                    childFailedMessage,
                    taskExecutor::executeServiceTask,
                    taskExecutor::executeMessageTask,
                    evaluator
            );
            workflows.finishStep(stored.triggerObjectPath(), parent, process, parent.variables());
            return null;
        });
    }

    private WorkflowInstance resumeWaitingInstance(
            String instanceId,
            String operatorId,
            WaitingInstanceGuard guard,
            EngineStep step
    ) throws WorkflowException {
        WorkflowInstanceStore.StoredWorkflowInstance stored = loadVisible(instanceId);
        WorkflowInstance instance = stored.instance();
        if (instance.status() != InstanceStatus.WAITING) {
            throw new WorkflowException("Instance is not waiting: " + instanceId);
        }
        return callInWorkflowScope(instance.workflowPath(), () -> {
            BpmnProcess process = workflows.parseProcess(instance.workflowPath());
            guard.check(instance);
            if (operatorId != null && !operatorId.isBlank()) {
                instance.claim(operatorId);
            }
            step.run(instance, process, conditionFactory.forTriggerObjectPath(stored.triggerObjectPath()));
            workflows.finishStep(stored.triggerObjectPath(), instance, process, instance.variables());
            return instance;
        });
    }

    /**
     * Loads an instance the caller addresses by id. An instance of a workflow outside the caller's tenant scope
     * is reported exactly like a missing one, before anything is deserialized or run.
     */
    private WorkflowInstanceStore.StoredWorkflowInstance loadVisible(String instanceId) throws WorkflowException {
        String workflowPath = instanceRepository.findById(instanceId)
                .map(WorkflowInstanceEntity::getWorkflowPath)
                .orElse(null);
        if (workflowPath == null || !ObjectTreeTenantContext.isCanonicalVisible(workflowPath)) {
            throw new WorkflowInstanceNotFoundException(instanceId);
        }
        return instanceStore.load(instanceId);
    }

    private <T> T callInWorkflowScope(String workflowPath, WorkflowScopedCallable<T> action)
            throws WorkflowException {
        try {
            return ObjectTreeTenantContext.callForOwnerPath(workflowPath, () -> {
                try {
                    return action.call();
                } catch (WorkflowException ex) {
                    throw new UncheckedWorkflowException(ex);
                }
            });
        } catch (UncheckedWorkflowException ex) {
            throw ex.getCause();
        }
    }

    @FunctionalInterface
    private interface WorkflowScopedCallable<T> {
        T call() throws WorkflowException;
    }

    private static final class UncheckedWorkflowException extends RuntimeException {
        private UncheckedWorkflowException(WorkflowException cause) {
            super(cause);
        }

        @Override
        public synchronized WorkflowException getCause() {
            return (WorkflowException) super.getCause();
        }
    }

    @FunctionalInterface
    private interface WaitingInstanceGuard {
        void check(WorkflowInstance instance) throws WorkflowException;
    }

    @FunctionalInterface
    private interface EngineStep {
        void run(WorkflowInstance instance, BpmnProcess process, WorkflowConditionEvaluator evaluator)
                throws WorkflowException;
    }
}
