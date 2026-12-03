package com.ispf.server.automation;

import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.expression.ExpressionEngine;
import com.ispf.server.alert.AlertRuleRuntimeFlusher;
import com.ispf.server.alert.AlertRuleRuntimeState;
import com.ispf.server.alert.AlertRuleRuntimeStore;
import com.ispf.server.correlator.CorrelatorWindowStore;
import com.ispf.server.expression.ExpressionFormalVerificationService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.object.ObjectManagerLockAnswers;
import com.ispf.server.object.ObjectVariableService;
import com.ispf.server.persistence.AlertRuleRepository;
import com.ispf.server.persistence.EventCorrelatorRepository;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.persistence.entity.AlertRuleEntity;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AutomationTreeServiceAnomalyRuleTest {

    @Mock
    private ObjectManager objectManager;
    @Mock
    private SystemObjectStructureService structureService;
    @Mock
    private AlertRuleRepository legacyAlertRuleRepository;
    @Mock
    private EventCorrelatorRepository legacyCorrelatorRepository;
    @Mock
    private CorrelatorWindowStore correlatorWindowStore;
    @Mock
    private AutomationRuleIndex ruleIndex;
    @Mock
    private AutomationIndexRefresh indexRefresh;
    @Mock
    private AlertRuleRuntimeStore alertRuleRuntimeStore;
    @Mock
    private AlertRuleRuntimeFlusher alertRuleRuntimeFlusher;
    @Mock
    private ExpressionEngine expressionEngine;
    @Mock
    private ExpressionFormalVerificationService formalVerificationService;
    @Mock
    private ObjectEntityMapper mapper;

    private ObjectTree tree;
    private AutomationTreeService service;

    @BeforeEach
    void setUp() {
        tree = new ObjectTree();
        ObjectManagerLockAnswers.install(objectManager);
        ObjectVariableService variableService = new ObjectVariableService(
                objectManager, null, mapper, null, null, null, null, null,
                expressionEngine, formalVerificationService
        );
        when(objectManager.tree()).thenReturn(tree);
        when(objectManager.require(anyString())).thenAnswer(invocation -> tree.require(invocation.getArgument(0)));
        when(objectManager.create(
                anyString(), anyString(), any(ObjectType.class), any(), any(), nullable(String.class)
        )).thenAnswer(invocation -> {
            String path = invocation.getArgument(0) + "." + invocation.getArgument(1);
            PlatformObject node = new PlatformObject(
                    UUID.randomUUID().toString(),
                    path,
                    invocation.getArgument(2),
                    invocation.getArgument(3),
                    invocation.getArgument(4),
                    invocation.getArgument(5)
            );
            if (node.type() == ObjectType.ALERT) {
                addRuleVariables(node);
            }
            return tree.register(node);
        });
        when(objectManager.setVariableValue(anyString(), anyString(), any()))
                .thenAnswer(invocation -> variableService.setVariableValue(
                        invocation.getArgument(0),
                        invocation.getArgument(1),
                        invocation.getArgument(2)
                ));
        lenient().when(alertRuleRuntimeStore.snapshot(anyString(), any())).thenReturn(AlertRuleRuntimeState.empty());
        service = new AutomationTreeService(
                objectManager,
                structureService,
                legacyAlertRuleRepository,
                legacyCorrelatorRepository,
                correlatorWindowStore,
                ruleIndex,
                indexRefresh,
                alertRuleRuntimeStore,
                alertRuleRuntimeFlusher
        );
    }

    @Test
    void anomalyRuleCreateStoresBlankConditionBeforeTheModel() {
        var created = service.createAlertRule(
                "anomaly-proof",
                "root.platform.devices.cond-proof",
                "temp",
                "",
                "high",
                null,
                false,
                false,
                0,
                false,
                "HIGH",
                false,
                null,
                null,
                "model-1",
                null,
                null,
                null,
                null,
                null
        );

        assertEquals("", created.conditionExpr());
        assertEquals("model-1", created.anomalyModelId());
        verify(expressionEngine, never()).requireBooleanAlertCondition(any());
        verify(formalVerificationService, never()).requireSafeConditionForApply(any());
    }

    @Test
    void switchingToAnAnomalyModelClearsTheCondition() {
        service.createAlertRule(
                "switch-proof",
                "root.platform.devices.cond-proof",
                "temp",
                "self.temp > 1",
                "high",
                null,
                false,
                false,
                0,
                false,
                "HIGH",
                false,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );

        var updated = service.updateAlertRule(
                "root.platform.alert-rules.switch-proof",
                null,
                null,
                null,
                "",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                "model-1",
                null,
                null,
                null,
                null,
                null
        );

        assertEquals("", updated.conditionExpr());
        assertEquals("model-1", updated.anomalyModelId());
        verify(expressionEngine, never()).requireBooleanAlertCondition(any());
    }

    @Test
    void legacyRestoreKeepsAConditionThatWouldFailTheExternalCheck() {
        AlertRuleEntity entity = new AlertRuleEntity();
        entity.setId("legacy-1");
        entity.setName("legacy-proof");
        entity.setObjectPath("root.platform.devices.cond-proof");
        entity.setWatchVariable("temp");
        entity.setConditionExpr("{");
        entity.setEventName("high");
        entity.setEnabled(false);
        entity.setEdgeTrigger(false);
        when(legacyAlertRuleRepository.findAll()).thenReturn(List.of(entity));
        when(legacyCorrelatorRepository.findAll()).thenReturn(List.of());

        service.migrateLegacyTables();

        assertEquals(
                "{",
                AutomationTreeService.readString(
                        tree.require("root.platform.alert-rules.legacy-proof"),
                        "conditionExpr"
                ).orElseThrow()
        );
        verify(expressionEngine, never()).requireBooleanAlertCondition(any());
    }

    private static void addRuleVariables(PlatformObject node) {
        add(node, "targetObjectPath", FieldType.STRING);
        add(node, "watchVariable", FieldType.STRING);
        add(node, "conditionExpr", FieldType.STRING);
        add(node, "eventName", FieldType.STRING);
        add(node, "payloadVariable", FieldType.STRING);
        add(node, "enabled", FieldType.BOOLEAN);
        add(node, "edgeTrigger", FieldType.BOOLEAN);
        add(node, "delaySeconds", FieldType.INTEGER);
        add(node, "sustainWhileTrue", FieldType.BOOLEAN);
        add(node, "priority", FieldType.STRING);
        add(node, "ackRequired", FieldType.BOOLEAN);
        add(node, "anomalyModelId", FieldType.STRING);
        add(node, "deactivateExpr", FieldType.STRING);
        add(node, "deactivateDelaySeconds", FieldType.INTEGER);
        add(node, "pollIntervalMs", FieldType.INTEGER);
        add(node, "triggerMessage", FieldType.STRING);
        add(node, "clearEventName", FieldType.STRING);
    }

    private static void add(PlatformObject node, String name, FieldType type) {
        DataSchema schema = DataSchema.builder(name).field("value", type).build();
        node.addVariable(new Variable(name, schema, true, true, null));
    }
}
