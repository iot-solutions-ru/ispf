package com.ispf.server.workflow;

import com.ispf.plugin.workflow.BpmnProcess;
import com.ispf.plugin.workflow.SequenceFlowDefinition;
import com.ispf.server.spi.WorkflowConditionCheck;

/**
 * Sequence-flow condition checks shared by diagram save and a direct {@code bpmnXml} write.
 */
public final class WorkflowBpmnValidation {

    private WorkflowBpmnValidation() {
    }

    public static void verifySequenceFlowConditions(BpmnProcess process, WorkflowConditionCheck checks) {
        if (process == null || process.sequenceFlows() == null) {
            return;
        }
        for (SequenceFlowDefinition flow : process.sequenceFlows()) {
            String condition = flow.conditionExpression();
            if (condition == null || condition.isBlank()) {
                continue;
            }
            try {
                checks.requireSafeCondition(condition.trim());
            } catch (RuntimeException ex) {
                throw new IllegalArgumentException(
                        "Formal verification rejected sequence flow '"
                                + flow.id()
                                + "' condition: "
                                + ex.getMessage(),
                        ex
                );
            }
        }
    }
}
