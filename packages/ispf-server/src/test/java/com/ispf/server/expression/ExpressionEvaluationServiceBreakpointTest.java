package com.ispf.server.expression;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.expression.BindingExpressionValidator;
import com.ispf.expression.ExpressionEngine;
import com.ispf.expression.PlatformBindingRegistry;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.object.ServerBindingEvaluationContext;
import com.ispf.server.security.acl.VariableMemberAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExpressionEvaluationServiceBreakpointTest {

    private static final String PATH = "root.dev.expr-debug";
    private static final DataSchema NUM = DataSchema.builder("num").field("value", FieldType.DOUBLE).build();

    @Mock
    private ObjectManager objectManager;

    @Mock
    private ServerBindingEvaluationContext bindingContext;

    @Mock
    private VariableMemberAccessService variableMemberAccessService;

    private ExpressionEvaluationService service;
    private PlatformObject node;
    private Variable temperature;

    @BeforeEach
    void setUp() {
        service = new ExpressionEvaluationService(objectManager, bindingContext, variableMemberAccessService);
        node = new PlatformObject(
                UUID.randomUUID().toString(),
                PATH,
                ObjectType.DEVICE,
                "expr-debug",
                "",
                null
        );
        temperature = new Variable(
                "temperature",
                NUM,
                true,
                false,
                DataRecord.single(NUM, Map.of("value", 21.5))
        );
        node.addVariable(temperature);
        lenient().when(objectManager.require(PATH)).thenReturn(node);
    }

    @Test
    void pausesBeforeEvaluateWhenBreakpointSet() {
        ExpressionEvaluationService.EvaluateResult result = service.evaluate(
                PATH,
                "self.temperature.value",
                null,
                List.of("evaluate"),
                null
        );

        assertThat(result.paused()).isTrue();
        assertThat(result.pausedAt()).isEqualTo("evaluate");
        assertThat(result.result()).isNull();
        assertThat(result.steps()).anyMatch(step ->
                "evaluate".equals(step.phase()) && "paused".equals(step.status()));
        assertThat(result.steps()).noneMatch(step ->
                "evaluate".equals(step.phase()) && "ok".equals(step.status()));
    }

    @Test
    void resumeFromBreakpointCompletesEvaluation() {
        ExpressionEvaluationService.EvaluateResult paused = service.evaluate(
                PATH,
                "self.temperature.value",
                null,
                List.of("evaluate"),
                null
        );
        assertThat(paused.paused()).isTrue();

        ExpressionEvaluationService.EvaluateResult resumed = service.evaluate(
                PATH,
                "self.temperature.value",
                null,
                List.of("evaluate"),
                "evaluate"
        );

        assertThat(resumed.paused()).isFalse();
        assertThat(resumed.valid()).isTrue();
        assertThat(resumed.result()).isEqualTo(21.5);
        assertThat(resumed.steps()).anyMatch(step ->
                "evaluate".equals(step.phase()) && "ok".equals(step.status()));
    }

    @Test
    void pausesOnCelBindingsPhase() {
        ExpressionEvaluationService.EvaluateResult result = service.evaluate(
                PATH,
                "self.temperature.value * 2.0",
                null,
                List.of("cel-bindings"),
                null
        );

        assertThat(result.paused()).isTrue();
        assertThat(result.pausedAt()).isEqualTo("cel-bindings");
        assertThat(result.steps()).anyMatch(step -> "compile-cel".equals(step.phase()));
        assertThat(result.steps()).noneMatch(step ->
                "cel-bindings".equals(step.phase()) && "ok".equals(step.status()));
    }

    @Test
    void stackOverflowDuringEvaluateBecomesErrorResult() {
        when(bindingContext.invokeFunction(eq(PATH), eq("myFunc"), any()))
                .thenThrow(new StackOverflowError());

        Logger logger = (Logger) LoggerFactory.getLogger(ExpressionEvaluationService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            ExpressionEvaluationService.EvaluateResult result = service.evaluate(
                    PATH,
                    "call(@/fn/myFunc)",
                    null
            );

            assertStackOverflowAt(result, "evaluate");
            assertThat(appender.list).singleElement().satisfies(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getFormattedMessage())
                        .contains("evaluate", PATH, "length 17", "call(@/fn/myFunc)");
            });
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void stackOverflowDuringValidateBecomesErrorResult() {
        try (MockedStatic<BindingExpressionValidator> validator = mockStatic(BindingExpressionValidator.class)) {
            validator.when(() -> BindingExpressionValidator.validateOrThrow("self.temperature.value"))
                    .thenThrow(new StackOverflowError());

            ExpressionEvaluationService.EvaluateResult result = service.evaluate(PATH, "self.temperature.value", null);

            assertStackOverflowAt(result, "validate");
            assertThat(result.steps()).noneMatch(step -> "load-object".equals(step.phase()));
        }
    }

    @Test
    void stackOverflowWhileLoadingObjectBecomesErrorResult() {
        when(objectManager.require(PATH)).thenThrow(new StackOverflowError());

        ExpressionEvaluationService.EvaluateResult result = service.evaluate(PATH, "self.temperature.value", null);

        assertStackOverflowAt(result, "load-object");
    }

    @Test
    void stackOverflowWhileBuildingVariableContextBecomesErrorResult() {
        PlatformObject broken = new PlatformObject(UUID.randomUUID().toString(), PATH, ObjectType.DEVICE, "x", "", null) {
            @Override
            public Map<String, Variable> variables() {
                throw new StackOverflowError();
            }
        };
        when(objectManager.require(PATH)).thenReturn(broken);

        ExpressionEvaluationService.EvaluateResult result = service.evaluate(PATH, "self.temperature.value", null);

        assertStackOverflowAt(result, "variable-context");
    }

    @Test
    void stackOverflowWhileMatchingPlatformBindingBecomesErrorResult() {
        try (MockedStatic<PlatformBindingRegistry> registry = mockStatic(PlatformBindingRegistry.class)) {
            registry.when(() -> PlatformBindingRegistry.find("self.temperature.value"))
                    .thenThrow(new StackOverflowError());

            ExpressionEvaluationService.EvaluateResult result = service.evaluate(PATH, "self.temperature.value", null);

            assertStackOverflowAt(result, "compile");
        }
    }

    @Test
    void stackOverflowDuringCelCompileBecomesErrorResult() {
        initializeStaticEngines();
        try (MockedConstruction<ExpressionEngine> engines = mockConstruction(ExpressionEngine.class,
                (engine, context) -> doThrow(new StackOverflowError()).when(engine).validateCelCompile(any()))) {
            ExpressionEvaluationService celService =
                    new ExpressionEvaluationService(objectManager, bindingContext, variableMemberAccessService);

            ExpressionEvaluationService.EvaluateResult result =
                    celService.evaluate(PATH, "self.temperature.value", null);

            assertStackOverflowAt(result, "compile-cel");
            assertThat(result.steps()).noneMatch(step -> "cel-bindings".equals(step.phase()));
        }
    }

    @Test
    void stackOverflowWhileBuildingCelBindingsBecomesErrorResult() {
        initializeStaticEngines();
        try (MockedConstruction<ExpressionEngine> engines = mockConstruction(ExpressionEngine.class,
                (engine, context) -> when(engine.buildEvaluationBindings(any(), any()))
                        .thenThrow(new StackOverflowError()))) {
            ExpressionEvaluationService celService =
                    new ExpressionEvaluationService(objectManager, bindingContext, variableMemberAccessService);

            ExpressionEvaluationService.EvaluateResult result =
                    celService.evaluate(PATH, "self.temperature.value", null);

            assertStackOverflowAt(result, "cel-bindings");
        }
    }

    @Test
    void logPreviewIsTruncatedAndSingleLine() {
        String preview = ExpressionEvaluationService.logPreview("call(a\r\n" + "x".repeat(10_000));

        assertThat(preview).hasSizeLessThanOrEqualTo(83).doesNotContain("\r", "\n").startsWith("call(a  x");
        assertThat(preview).endsWith("...");
        assertThat(ExpressionEvaluationService.logPreview("a\tb")).isEqualTo("a?b");
    }

    // BindingExpressionValidator and the bindings build their engines in static initializers;
    // load them before a construction mock is active so they keep a real engine.
    private static void initializeStaticEngines() {
        BindingExpressionValidator.validateOrThrow("1");
        PlatformBindingRegistry.matches("1");
    }

    private static void assertStackOverflowAt(ExpressionEvaluationService.EvaluateResult result, String phase) {
        assertThat(result.valid()).isFalse();
        assertThat(result.error()).isEqualTo("Expression is too complex to evaluate (stack overflow)");
        assertThat(result.steps()).anyMatch(step ->
                phase.equals(step.phase()) && "error".equals(step.status()));
    }

    @Test
    void memberEvaluationExcludesRestrictedVariableValuesFromCelBindings() {
        node.addVariable(new Variable(
                "secretSetpoint",
                NUM,
                true,
                false,
                DataRecord.single(NUM, Map.of("value", 8675309.0)),
                false,
                null,
                List.of("engineer"),
                List.of()
        ));
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                "operator",
                "n/a",
                List.of()
        );
        when(variableMemberAccessService.filterReadable(
                eq(PATH),
                anyCollection(),
                eq(authentication)
        )).thenReturn(List.of(temperature));

        ExpressionEvaluationService.EvaluateResult result = service.evaluate(
                PATH,
                "self.temperature.value",
                null,
                List.of(),
                null,
                authentication
        );

        assertThat(result.valid()).isTrue();
        assertThat(result.result()).isEqualTo(21.5);
        assertThat(result.steps().toString()).doesNotContain("secretSetpoint", "8675309");
    }
}
