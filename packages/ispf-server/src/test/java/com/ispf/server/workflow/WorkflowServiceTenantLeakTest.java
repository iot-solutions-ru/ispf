package com.ispf.server.workflow;

import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.plugin.workflow.WorkflowEngine;
import com.ispf.plugin.workflow.WorkflowException;
import com.ispf.plugin.workflow.WorkflowInstance;
import com.ispf.server.persistence.WorkflowInstanceRepository;
import com.ispf.server.persistence.entity.WorkflowDeadLetterEntity;
import com.ispf.server.spi.WorkflowConditionCheck;
import com.ispf.server.spi.WorkflowMetrics;
import com.ispf.server.spi.WorkflowObjectAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkflowServiceTenantLeakTest {

    private static final String FOREIGN_WORKFLOW = "root.tenant.beta.platform.workflows.secret-flow";

    @Mock
    private WorkflowObjectAccess objects;
    @Mock
    private WorkflowEngine workflowEngine;
    @Mock
    private ObjectMapper objectMapper;
    @Mock
    private WorkflowInstanceStore instanceStore;
    @Mock
    private WorkflowConditionFactory conditionFactory;
    @Mock
    private WorkflowTaskExecutor taskExecutor;
    @Mock
    private WorkflowInstanceStatePublisher statePublisher;
    @Mock
    private WorkflowInstanceRepository instanceRepository;
    @Mock
    private WorkflowEventTriggerIndex eventTriggerIndex;
    @Mock
    private WorkflowMetrics automationMetricsRecorder;
    @Mock
    private WorkflowTriggerIndexRefresh triggerIndexRefresh;
    @Mock
    private ObjectProvider<WorkflowService> self;
    @Mock
    private WorkflowDeadLetterService deadLetterService;
    @Mock
    private WorkflowWebhookIndex webhookIndex;
    @Mock
    private WorkflowRetryService retryService;
    @Mock
    private WorkflowConditionCheck formalVerificationService;

    @Test
    void listStepsOfAForeignInstanceIsAGenericNotFoundWithoutThePath() throws WorkflowException {
        WorkflowInstance foreign = mock(WorkflowInstance.class);
        when(foreign.workflowPath()).thenReturn(FOREIGN_WORKFLOW);
        when(instanceStore.exists("inst-1")).thenReturn(true);
        when(instanceStore.load("inst-1")).thenReturn(
                new WorkflowInstanceStore.StoredWorkflowInstance(foreign, null, java.util.Map.of()));
        when(objects.require(FOREIGN_WORKFLOW)).thenThrow(new ObjectNotFoundException(FOREIGN_WORKFLOW));

        ObjectTreeTenantContext.runWithTenant("alpha", () ->
                assertThatThrownBy(() -> service().listSteps("inst-1"))
                        .isInstanceOf(WorkflowInstanceNotFoundException.class)
                        .hasMessage("Workflow instance not found: inst-1")
                        .satisfies(ex -> assertThat(ex.toString()).doesNotContain("beta", "secret-flow")));
        verify(instanceStore, never()).listSteps(any());
    }

    @Test
    void resolvingAForeignDeadLetterHasNoSideEffectAndLooksLikeAMissingOne() {
        WorkflowDeadLetterEntity foreign = new WorkflowDeadLetterEntity();
        foreign.setId("dl-1");
        foreign.setWorkflowPath(FOREIGN_WORKFLOW);
        when(deadLetterService.findById("dl-1")).thenReturn(Optional.of(foreign));
        when(objects.require(FOREIGN_WORKFLOW)).thenThrow(new ObjectNotFoundException(FOREIGN_WORKFLOW));
        when(deadLetterService.findById("missing")).thenReturn(Optional.empty());

        ObjectTreeTenantContext.runWithTenant("alpha", () -> {
            String foreignMessage = thrownMessage(() -> service().resolveDeadLetter("dl-1"));
            assertThat(foreignMessage).isEqualTo("Dead letter not found: dl-1").doesNotContain("beta");
            assertThat(thrownMessage(() -> service().resolveDeadLetter("missing")))
                    .isEqualTo("Dead letter not found: missing");
        });

        verify(deadLetterService, never()).resolve(any());
        assertThat(foreign.getResolvedAt()).isNull();
    }

    @Test
    void unscopedCallerStillResolvesADeadLetter() {
        WorkflowDeadLetterEntity entity = new WorkflowDeadLetterEntity();
        entity.setId("dl-2");
        entity.setWorkflowPath("root.platform.workflows.demo");
        when(deadLetterService.findById("dl-2")).thenReturn(Optional.of(entity));
        when(deadLetterService.resolve("dl-2")).thenReturn(entity);

        assertThat(service().resolveDeadLetter("dl-2")).containsEntry("id", "dl-2");
        verify(deadLetterService).resolve("dl-2");
    }

    private static String thrownMessage(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException ex) {
            return ex.getMessage();
        }
        throw new AssertionError("expected IllegalArgumentException");
    }

    private WorkflowService service() {
        return new WorkflowService(
                objects,
                workflowEngine,
                objectMapper,
                instanceStore,
                conditionFactory,
                taskExecutor,
                statePublisher,
                instanceRepository,
                eventTriggerIndex,
                automationMetricsRecorder,
                triggerIndexRefresh,
                self,
                deadLetterService,
                webhookIndex,
                retryService,
                formalVerificationService
        );
    }
}
