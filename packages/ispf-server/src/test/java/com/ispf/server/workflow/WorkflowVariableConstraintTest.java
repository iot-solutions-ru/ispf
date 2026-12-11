package com.ispf.server.workflow;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.config.ExpressionFormalVerificationProperties;
import com.ispf.server.expression.ExpressionFormalVerificationService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.operator.OperatorAppUiService;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkflowVariableConstraintTest {

    private static final DataSchema TEXT = DataSchema.builder("value")
            .field("value", FieldType.STRING)
            .build();
    private static final String BPMN = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL">
              <process id="kit" isExecutable="true">
                <startEvent id="start"/>
                <endEvent id="end"/>
                <sequenceFlow sourceRef="start" targetRef="end"/>
              </process>
            </definitions>
            """;
    private static final String UNSAFE_BPMN = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:ispf="http://ispf.io/bpmn">
              <process id="kit" isExecutable="true">
                <startEvent id="start"/>
                <endEvent id="end"/>
                <sequenceFlow id="bad" sourceRef="start" targetRef="end" ispf:condition="self.temp &gt; 100.0 &amp;&amp; self.temp &lt; 50.0"/>
              </process>
            </definitions>
            """;

    private final ObjectManager objectManager = mock(ObjectManager.class);
    private final ObjectTree tree = mock(ObjectTree.class);
    private final OperatorAppUiService operatorApps = mock(OperatorAppUiService.class);
    private final WorkflowVariableConstraint constraint = new WorkflowVariableConstraint(
            objectManager,
            operatorApps,
            new ExpressionFormalVerificationService(new ExpressionFormalVerificationProperties())
    );
    private final PlatformObject workflow = workflow();

    @Test
    void negativeRetryAndMissingErrorWorkflowAreRejected() {
        assertEquals(
                "retryMaxAttempts must not be negative",
                assertThrows(
                        IllegalArgumentException.class,
                        () -> constraint.validateAndNormalize(workflow, "retryMaxAttempts", text("-1"))
                ).getMessage()
        );
        assertEquals(
                "retryBackoffSeconds must not be negative",
                assertThrows(
                        IllegalArgumentException.class,
                        () -> constraint.validateAndNormalize(workflow, "retryBackoffSeconds", text("-9"))
                ).getMessage()
        );
        when(objectManager.tree()).thenReturn(tree);
        when(tree.findByPath("root.platform.workflows.missing")).thenReturn(Optional.empty());
        assertEquals(
                "errorWorkflowPath must be an existing workflow",
                assertThrows(
                        IllegalArgumentException.class,
                        () -> constraint.validateAndNormalize(
                                workflow,
                                "errorWorkflowPath",
                                text("root.platform.workflows.missing")
                        )
                ).getMessage()
        );
        DataRecord blank = text("");
        assertSame(blank, constraint.validateAndNormalize(workflow, "errorWorkflowPath", blank));
    }

    @Test
    void missingOperatorAppUnknownStatusAndBadSlugAreRejected() {
        when(operatorApps.accessibleAppId("missing")).thenReturn(Optional.empty());
        assertEquals(
                "operatorAppId not found: missing",
                assertThrows(
                        IllegalArgumentException.class,
                        () -> constraint.validateAndNormalize(workflow, "operatorAppId", text("missing"))
                ).getMessage()
        );
        assertEquals(
                "Unknown workflow status: NO_SUCH",
                assertThrows(
                        IllegalArgumentException.class,
                        () -> constraint.validateAndNormalize(workflow, "status", text("NO_SUCH"))
                ).getMessage()
        );
        assertEquals(
                "workflow status is required",
                assertThrows(
                        IllegalArgumentException.class,
                        () -> constraint.validateAndNormalize(workflow, "status", text("  "))
                ).getMessage()
        );
        assertEquals(
                "workflow status is required",
                assertThrows(
                        IllegalArgumentException.class,
                        () -> constraint.validateAndNormalize(workflow, "status", text(null))
                ).getMessage()
        );
        assertEquals(
                "webhookSlug must be a path token",
                assertThrows(
                        IllegalArgumentException.class,
                        () -> constraint.validateAndNormalize(workflow, "webhookSlug", text("bad slug"))
                ).getMessage()
        );
    }

    @Test
    void bundleInstallMayNameAnOperatorAppBeforeTheStoreHasIt() {
        when(operatorApps.accessibleAppId("mes-defect-demo")).thenReturn(Optional.empty());
        when(operatorApps.accessibleAppId("mes-platform")).thenReturn(Optional.empty());
        DataRecord own = text("mes-defect-demo");
        OperatorAppInstallScope.allow("mes-defect-demo", () ->
                assertSame(own, constraint.validateAndNormalize(workflow, "operatorAppId", own)));
        assertEquals(
                "operatorAppId not found: mes-defect-demo",
                assertThrows(
                        IllegalArgumentException.class,
                        () -> constraint.validateAndNormalize(workflow, "operatorAppId", own)
                ).getMessage()
        );
        DataRecord upstream = text("mes-platform");
        OperatorAppInstallScope.allow(" mes-platform ", () ->
                assertSame(upstream, constraint.validateAndNormalize(workflow, "operatorAppId", upstream)));
        assertThrows(
                IllegalArgumentException.class,
                () -> constraint.validateAndNormalize(workflow, "operatorAppId", upstream)
        );
    }

    @Test
    void unreadableBpmnIsRejectedAndReadableBpmnStays() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> constraint.validateAndNormalize(workflow, "bpmnXml", text("<not-xml>"))
        );
        assertEquals("Invalid bpmnXml: Failed to parse BPMN XML", ex.getMessage());
        DataRecord bpmn = text(BPMN);
        assertSame(bpmn, constraint.validateAndNormalize(workflow, "bpmnXml", bpmn));
    }

    @Test
    void unsafeSequenceFlowConditionIsRejected() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> constraint.validateAndNormalize(workflow, "bpmnXml", text(UNSAFE_BPMN))
        );
        assertTrue(ex.getMessage().startsWith("Formal verification rejected sequence flow 'bad' condition:"));
    }

    @Test
    void zeroRetryAndKnownStatusStay() {
        DataRecord zero = text("0");
        assertSame(zero, constraint.validateAndNormalize(workflow, "retryMaxAttempts", zero));
        DataRecord draft = text("DRAFT");
        assertSame(draft, constraint.validateAndNormalize(workflow, "status", draft));
    }

    private static PlatformObject workflow() {
        PlatformObject node = mock(PlatformObject.class);
        when(node.type()).thenReturn(ObjectType.WORKFLOW);
        return node;
    }

    private static DataRecord text(String value) {
        if (value == null) {
            java.util.HashMap<String, Object> row = new java.util.HashMap<>();
            row.put("value", null);
            return DataRecord.single(TEXT, row);
        }
        return DataRecord.single(TEXT, Map.of("value", value));
    }
}
