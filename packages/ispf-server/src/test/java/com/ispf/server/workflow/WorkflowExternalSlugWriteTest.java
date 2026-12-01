package com.ispf.server.workflow;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.plugin.workflow.WorkflowEngine;
import com.ispf.server.persistence.WorkflowInstanceRepository;
import com.ispf.server.spi.WorkflowConditionCheck;
import com.ispf.server.spi.WorkflowMetrics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class WorkflowExternalSlugWriteTest {

    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final String ALPHA = "root.tenant.alpha.platform.workflows.hook";
    private static final String BETA = "root.tenant.beta.platform.workflows.hook";

    private final FakeWorkflowObjectAccess access = new FakeWorkflowObjectAccess();
    private WorkflowWebhookIndex index;
    private WorkflowService service;

    @BeforeEach
    void setUp() {
        index = new WorkflowWebhookIndex(access, new FakeClusterLeases().replica("node-a"));
        @SuppressWarnings("unchecked")
        ObjectProvider<WorkflowService> self = mock(ObjectProvider.class);
        service = new WorkflowService(
                access,
                mock(WorkflowEngine.class),
                mock(ObjectMapper.class),
                mock(WorkflowInstanceStore.class),
                mock(WorkflowConditionFactory.class),
                mock(WorkflowTaskExecutor.class),
                mock(WorkflowInstanceStatePublisher.class),
                mock(WorkflowInstanceRepository.class),
                mock(WorkflowEventTriggerIndex.class),
                mock(WorkflowMetrics.class),
                mock(WorkflowTriggerIndexRefresh.class),
                self,
                mock(WorkflowDeadLetterService.class),
                index,
                mock(WorkflowRetryService.class),
                mock(WorkflowConditionCheck.class)
        );
        workflow(ALPHA, "orders", "ACTIVE");
        index.rebuild();
    }

    @Test
    void changingTheSlugOfAnActiveWorkflowToATakenOneIsRejectedAndNothingIsWritten() {
        workflow(BETA, "billing", "ACTIVE");
        AtomicInteger writes = new AtomicInteger();

        assertThatThrownBy(() -> service.applyExternalVariableWrite(
                access.nodes.get(BETA), "webhookSlug", value("orders"), writes::incrementAndGet))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("webhookSlug is already in use: orders");

        assertThat(writes).hasValue(0);
    }

    @Test
    void activatingADraftWithATakenSlugThroughTheVariablesApiIsRejected() {
        workflow(BETA, "orders", "DRAFT");
        AtomicInteger writes = new AtomicInteger();

        assertThatThrownBy(() -> service.applyExternalVariableWrite(
                access.nodes.get(BETA), "status", value("ACTIVE"), writes::incrementAndGet))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(writes).hasValue(0);
        assertThat(index.resolve("orders")).contains(ALPHA);
    }

    @Test
    void freeSlugAndDraftWritesGoThroughAndTheIndexFollowsTheWrite() {
        workflow(BETA, "billing", "ACTIVE");
        index.indexPath(BETA);

        service.applyExternalVariableWrite(access.nodes.get(BETA), "webhookSlug", value("invoices"),
                () -> write(BETA, "webhookSlug", "invoices"));

        assertThat(index.resolve("invoices")).contains(BETA);
        assertThat(index.resolve("billing")).isEmpty();

        service.applyExternalVariableWrite(access.nodes.get(BETA), "status", value("DRAFT"),
                () -> write(BETA, "status", "DRAFT"));
        assertThat(index.resolve("invoices")).isEmpty();
    }

    @Test
    void otherVariablesAndNonWorkflowObjectsAreNotGuarded() {
        PlatformObject device = new PlatformObject("dev", "root.platform.devices.d", ObjectType.DEVICE, "d", "", null);
        AtomicInteger writes = new AtomicInteger();

        service.applyExternalVariableWrite(device, "webhookSlug", value("orders"), writes::incrementAndGet);
        service.applyExternalVariableWrite(access.nodes.get(ALPHA), "title", value("x"), writes::incrementAndGet);

        assertThat(writes).hasValue(2);
    }

    private Object write(String path, String name, String text) {
        access.nodes.get(path).setVariableValue(name, value(text));
        return text;
    }

    private void workflow(String path, String slug, String status) {
        PlatformObject node = new PlatformObject(path, path, ObjectType.WORKFLOW, path, "", null);
        node.addVariable(variable("webhookSlug", slug));
        node.addVariable(variable("status", status));
        access.nodes.put(path, node);
    }

    private static Variable variable(String name, String text) {
        return new Variable(name, STRING_VALUE, true, true, value(text));
    }

    private static DataRecord value(String text) {
        return DataRecord.single(STRING_VALUE, Map.of("value", text));
    }
}
