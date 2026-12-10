package com.ispf.server.plugin.blueprint;

import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.expression.ExpressionEngine;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintReevaluation;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.plugin.blueprint.BlueprintSqlBindingTemplate;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.analytics.formula.AnalyticsFormulaService;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BlueprintSaveWritePathTest {

    private static final String DEVICE = "root.platform.devices.kit-dev";

    @Mock
    private ObjectManager objectManager;
    @Mock
    private BlueprintPersistenceService blueprintPersistence;
    @Mock
    private BlueprintMergeService blueprintMergeService;
    @Mock
    private BlueprintApplicationService blueprintApplicationService;
    @Mock
    private AnalyticsFormulaService analyticsFormulaService;
    @Mock
    private BlueprintAnalyticsFormulaSupport blueprintAnalyticsFormulaSupport;
    @Mock
    private BlueprintBindingRulesMerger blueprintBindingRulesMerger;
    @Mock
    private TenantLocalDataAccessGuard tenantLocalDataAccessGuard;

    private ObjectTree tree;
    private BlueprintRegistry registry;
    private BlueprintEngine engine;
    private BlueprintSaveValidator validator;
    private BlueprintController controller;
    private TypedBlueprintFacade facade;

    @BeforeEach
    void setUp() {
        tree = new ObjectTree();
        tree.register(new PlatformObject("platform", "root.platform", ObjectType.CUSTOM, "platform", "", null));
        registry = new BlueprintRegistry();
        engine = new BlueprintEngine(registry, tree, new ExpressionEngine());
        validator = new BlueprintSaveValidator(
                new ExpressionEngine(),
                new FunctionScriptValidator(new ObjectMapper()),
                objectManager,
                tenantLocalDataAccessGuard,
                null
        );
        controller = new BlueprintController(
                registry,
                engine,
                objectManager,
                blueprintPersistence,
                blueprintMergeService,
                blueprintApplicationService,
                analyticsFormulaService,
                blueprintAnalyticsFormulaSupport,
                blueprintBindingRulesMerger,
                null
        );
        controller.setBlueprintSaveValidator(validator);
        facade = new TypedBlueprintFacade(
                BlueprintType.MIXIN,
                registry,
                engine,
                blueprintPersistence,
                blueprintApplicationService,
                objectManager
        );
        facade.setBlueprintSaveValidator(validator);
    }

    @Test
    void controllerCreateLeavesRegistryAndCatalogEmpty() {
        assertThrows(RuntimeException.class, () -> controller.create(new BlueprintController.CreateModelRequest(
                "kit-create",
                "kit",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "{",
                null,
                null,
                null,
                null,
                null,
                null,
                null
        )));

        assertTrue(registry.findByName("kit-create").isEmpty());
        assertTrue(tree.findByPath("root.platform.mixin-blueprints.kit-create").isEmpty());
        verify(blueprintPersistence, never()).persist(any(), any(Boolean.class));
    }

    @Test
    void controllerUpdateKeepsAnUnchangedInvalidSuitability() {
        BlueprintDefinition stored = storedMixin("kit-update", "{");
        registry.register(stored);

        controller.update(stored.id(), new BlueprintController.UpdateModelRequest(
                null,
                "renamed",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        ));

        assertEquals("renamed", registry.requireByName("kit-update").description());
        assertEquals("{", registry.requireByName("kit-update").suitabilityExpression());

        assertThrows(RuntimeException.class, () -> controller.update(stored.id(), new BlueprintController.UpdateModelRequest(
                null,
                "renamed",
                null,
                null,
                "nope +",
                null,
                null,
                null,
                null,
                null,
                null,
                null
        )));
        assertEquals("{", registry.requireByName("kit-update").suitabilityExpression());
        assertEquals("renamed", registry.requireByName("kit-update").description());
    }

    @Test
    void createFromObjectRejectsBeforeRegister() {
        PlatformObject device = new PlatformObject("dev", DEVICE, ObjectType.DEVICE, "kit-dev", "", null);
        device.addFunction(new FunctionDescriptor("badExpr", "", null, null, "expression", "1 +", null, null));
        tree.register(device);
        when(objectManager.require(DEVICE)).thenReturn(device);
        when(blueprintBindingRulesMerger.captureFromObject(anyString(), any())).thenAnswer(invocation -> invocation.getArgument(1));

        assertThrows(RuntimeException.class, () -> controller.createFromObject(
                new BlueprintController.CreateFromObjectRequest(DEVICE, "kit-from", "from", BlueprintType.MIXIN)
        ));

        assertTrue(registry.findByName("kit-from").isEmpty());
        assertTrue(tree.findByPath("root.platform.mixin-blueprints.kit-from").isEmpty());
        verify(blueprintPersistence, never()).persist(any(), any(Boolean.class));
    }

    @Test
    void facadeCreateLeavesRegistryAndCatalogEmpty() {
        assertThrows(RuntimeException.class, () -> facade.create(new TypedBlueprintFacade.CreatePayload(
                "kit-facade",
                "kit",
                ObjectType.DEVICE,
                "{",
                null,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null
        )));

        assertTrue(registry.findByName("kit-facade").isEmpty());
        assertTrue(tree.findByPath("root.platform.mixin-blueprints.kit-facade").isEmpty());
        verify(blueprintPersistence, never()).persist(any(), any(Boolean.class));
    }

    @Test
    void facadeUpdateKeepsAnUnchangedInvalidSuitability() {
        BlueprintDefinition stored = storedMixin("kit-facade-update", "{");
        registry.register(stored);

        facade.update(stored.id(), new TypedBlueprintFacade.UpdatePayload(
                null,
                "renamed",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        ));

        assertEquals("renamed", registry.requireByName("kit-facade-update").description());
        assertEquals("{", registry.requireByName("kit-facade-update").suitabilityExpression());

        assertThrows(RuntimeException.class, () -> facade.update(stored.id(), new TypedBlueprintFacade.UpdatePayload(
                null,
                "renamed",
                null,
                "nope +",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        )));
        assertEquals("{", registry.requireByName("kit-facade-update").suitabilityExpression());
        assertEquals("renamed", registry.requireByName("kit-facade-update").description());
    }

    @Test
    void controllerUpdateKeepsEnabledReevaluationWithoutTriggers() {
        Instant now = Instant.now();
        BlueprintDefinition stored = new BlueprintDefinition(
                "reeval-id",
                "kit-reeval",
                "stored",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "false",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Map.of(BlueprintReevaluation.PARAM_ENABLED, "true"),
                now,
                now
        );
        registry.register(stored);

        controller.update(stored.id(), new BlueprintController.UpdateModelRequest(
                null,
                "renamed",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        ));

        BlueprintDefinition saved = registry.requireByName("kit-reeval");
        assertEquals("renamed", saved.description());
        assertEquals("true", saved.parameters().get(BlueprintReevaluation.PARAM_ENABLED));
        assertEquals(null, saved.parameters().get(BlueprintReevaluation.PARAM_TRIGGERS));

        assertThrows(RuntimeException.class, () -> controller.update(stored.id(), new BlueprintController.UpdateModelRequest(
                null,
                "renamed",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                Map.of(
                        BlueprintReevaluation.PARAM_ENABLED, "true",
                        BlueprintReevaluation.PARAM_TRIGGERS, ","
                )
        )));
        assertEquals(null, registry.requireByName("kit-reeval").parameters().get(BlueprintReevaluation.PARAM_TRIGGERS));
        assertEquals("renamed", registry.requireByName("kit-reeval").description());
    }

    @Test
    void controllerCreateRejectsMixinSqlBeforeRegister() {
        ResponseStatusException rejected = assertThrows(
                ResponseStatusException.class,
                () -> controller.create(new BlueprintController.CreateModelRequest(
                        "kit-mixin-sql",
                        "kit",
                        BlueprintType.MIXIN,
                        ObjectType.DEVICE,
                        "false",
                        null,
                        null,
                        null,
                        null,
                        List.of(new BlueprintSqlBindingTemplate(
                                "temp",
                                "not a select",
                                "root.platform.data-sources.missing",
                                60000L,
                                "value"
                        )),
                        null,
                        null
                ))
        );
        assertEquals(HttpStatus.BAD_REQUEST, rejected.getStatusCode());
        assertTrue(rejected.getReason().contains("cannot declare sqlBindings"));
        assertTrue(registry.findByName("kit-mixin-sql").isEmpty());
        assertTrue(tree.findByPath("root.platform.mixin-blueprints.kit-mixin-sql").isEmpty());
        verify(blueprintPersistence, never()).persist(any(), any(Boolean.class));
    }

    private static BlueprintDefinition storedMixin(String name, String suitability) {
        Instant now = Instant.now();
        return new BlueprintDefinition(
                name + "-id",
                name,
                "stored",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                suitability,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null,
                now,
                now
        );
    }
}
