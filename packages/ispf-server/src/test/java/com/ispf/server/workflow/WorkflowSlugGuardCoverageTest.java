package com.ispf.server.workflow;

import com.ispf.core.binding.BindingActivators;
import com.ispf.core.binding.BindingRule;
import com.ispf.core.binding.BindingTarget;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.ref.PlatformRefParser;
import com.ispf.plugin.workflow.WorkflowLifecycleStatus;
import com.ispf.server.object.BindingRuleEngine;
import com.ispf.server.object.BindingRulesService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.object.ObjectTreePort;
import com.ispf.server.ref.PlatformRefExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Every writer of a workflow's {@code webhookSlug} / {@code status} goes through the slug guard, not only the REST
 * variables API: agent tools ({@link ObjectTreePort}), platform refs, script runtime writes and binding rules.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WorkflowSlugGuardCoverageTest {

    private static final DataSchema STRING = DataSchema.builder("value").field("value", FieldType.STRING).build();
    private static final String BPMN = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL">
              <process id="%s" isExecutable="true">
                <startEvent id="start"/>
                <endEvent id="end"/>
                <sequenceFlow sourceRef="start" targetRef="end"/>
              </process>
            </definitions>
            """;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectManager objectManager;
    @Autowired
    private WorkflowService workflowService;
    @Autowired
    private ObjectTreePort objectTreePort;
    @Autowired
    private PlatformRefExecutor platformRefExecutor;
    @Autowired
    private BindingRulesService bindingRulesService;
    @Autowired
    private BindingRuleEngine bindingRuleEngine;

    @Test
    void slugTakenByActiveWorkflowCannotBeCopiedThroughAnyWriter() throws Exception {
        String suffix = Long.toHexString(System.nanoTime()).substring(0, 6);
        String slug = "guarded-" + suffix;
        String owner = activeWorkflow("owner-" + suffix);
        String other = activeWorkflow("other-" + suffix);
        workflowService.applyExcellenceContract(owner, null, null, null, null, null, slug);

        assertThatThrownBy(() -> objectTreePort.setVariableValue(other, "webhookSlug", text(slug)))
                .hasMessageContaining("already in use");
        assertThatThrownBy(() -> platformRefExecutor.write(
                PlatformRefParser.parseVariableSource("webhookSlug"), slug, other))
                .hasMessageContaining("already in use");
        assertThatThrownBy(() -> objectManager.setRuntimeVariableValue(other, "webhookSlug", text(slug), false))
                .hasMessageContaining("already in use");

        bindingRulesService.upsertRule(other, new BindingRule(
                "copy-slug-" + suffix,
                "copy slug",
                true,
                0,
                new BindingActivators(true, List.of(), null, 0),
                "",
                "\"" + slug + "\"",
                new BindingTarget("webhookSlug", "value")
        ));
        bindingRuleEngine.runRulesForObject(other);

        assertThat(slugOf(other)).isNotEqualTo(slug);
        mockMvc.perform(post("/api/v1/webhooks/workflows/" + slug)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.workflowPath").value(owner));

        objectTreePort.setVariableValue(owner, "status", text("DRAFT"));
        objectTreePort.setVariableValue(other, "webhookSlug", text(slug));
        assertThat(slugOf(other)).isEqualTo(slug);
    }

    private String activeWorkflow(String name) throws Exception {
        String path = "root.platform.workflows." + name;
        objectManager.create("root.platform.workflows", name, ObjectType.WORKFLOW, name, "", "workflow-v1");
        workflowService.ensureWorkflowStructure(path);
        workflowService.saveBpmn(path, BPMN.formatted(name));
        workflowService.updateStatus(path, WorkflowLifecycleStatus.ACTIVE);
        return path;
    }

    private String slugOf(String path) {
        return objectManager.require(path).getVariable("webhookSlug")
                .flatMap(variable -> variable.value())
                .map(record -> String.valueOf(record.firstRow().get("value")))
                .orElse("");
    }

    private static DataRecord text(String value) {
        return DataRecord.single(STRING, Map.of("value", value));
    }
}
