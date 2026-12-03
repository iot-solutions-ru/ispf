package com.ispf.server.expression;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.expression.BindingExpressionEvaluator;
import com.ispf.expression.BindingExpressionValidator;
import com.ispf.expression.ExpressionEngine;
import com.ispf.expression.PlatformBinding;
import com.ispf.expression.PlatformBindingRegistry;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.object.ServerBindingEvaluationContext;
import com.ispf.server.security.acl.VariableMemberAccessService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class ExpressionEvaluationService {

    private static final DataSchema GENERIC_RESULT_SCHEMA = DataSchema.builder("_expr")
            .field("value", FieldType.STRING)
            .build();

    private static final Logger log = LoggerFactory.getLogger(ExpressionEvaluationService.class);

    // Only the request's own stack is affected and it is unwound by the time the catch runs.
    private static final String STACK_OVERFLOW_ERROR = "Expression is too complex to evaluate (stack overflow)";
    private static final int LOG_PREVIEW_CHARS = 80;

    private final ObjectManager objectManager;
    private final ServerBindingEvaluationContext bindingContext;
    private final VariableMemberAccessService variableMemberAccessService;
    private final BindingExpressionEvaluator bindingEvaluator = new BindingExpressionEvaluator();
    private final ExpressionEngine expressionEngine = new ExpressionEngine();

    public ExpressionEvaluationService(
            ObjectManager objectManager,
            ServerBindingEvaluationContext bindingContext,
            VariableMemberAccessService variableMemberAccessService
    ) {
        this.objectManager = objectManager;
        this.bindingContext = bindingContext;
        this.variableMemberAccessService = variableMemberAccessService;
    }

    public EvaluateResult evaluate(String objectPath, String expression, String targetVariable) {
        return evaluate(objectPath, expression, targetVariable, List.of(), null);
    }

    /**
     * Evaluate with optional phase breakpoints (BL-149).
     * When a breakpoint phase is hit, evaluation pauses <em>before</em> that phase runs.
     * Pass the paused phase as {@code resumeFrom} to execute it on the next call without re-pausing.
     */
    public EvaluateResult evaluate(
            String objectPath,
            String expression,
            String targetVariable,
            List<String> breakpoints,
            String resumeFrom
    ) {
        return evaluate(objectPath, expression, targetVariable, breakpoints, resumeFrom, null);
    }

    public EvaluateResult evaluate(
            String objectPath,
            String expression,
            String targetVariable,
            List<String> breakpoints,
            String resumeFrom,
            Authentication authentication
    ) {
        String trimmed = expression != null ? expression.trim() : "";
        List<EvaluateStep> steps = new ArrayList<>();
        Set<String> breakpointSet = normalizeBreakpoints(breakpoints);
        String ignorePauseOn = resumeFrom != null && !resumeFrom.isBlank() ? resumeFrom.trim() : null;

        if (trimmed.isBlank()) {
            return new EvaluateResult(false, expression, null, null, "Expression is blank", steps, false, null);
        }

        if (pauseIfNeeded("validate", breakpointSet, ignorePauseOn, steps)) {
            return paused(trimmed, steps, "validate");
        }
        try {
            BindingExpressionValidator.validateOrThrow(trimmed);
            steps.add(new EvaluateStep("validate", "ok", Map.of("expression", trimmed)));
        } catch (Exception | StackOverflowError e) {
            return failed("validate", objectPath, trimmed, steps, e);
        }

        if (pauseIfNeeded("load-object", breakpointSet, ignorePauseOn, steps)) {
            return paused(trimmed, steps, "load-object");
        }
        PlatformObject node;
        try {
            node = objectManager.require(objectPath);
            if (authentication != null) {
                node = readableVariablesOnly(node, authentication);
            }
            steps.add(new EvaluateStep("load-object", "ok", objectPath));
        } catch (Exception | StackOverflowError e) {
            return failed("load-object", objectPath, trimmed, steps, e);
        }

        if (pauseIfNeeded("variable-context", breakpointSet, ignorePauseOn, steps)) {
            return paused(trimmed, steps, "variable-context");
        }
        Map<String, Object> variableContext;
        try {
            variableContext = buildVariableContext(node);
        } catch (StackOverflowError e) {
            return failed("variable-context", objectPath, trimmed, steps, e);
        }
        steps.add(new EvaluateStep("variable-context", "ok", variableContext));

        Optional<PlatformBinding> platformBinding;
        try {
            platformBinding = PlatformBindingRegistry.find(trimmed);
        } catch (StackOverflowError e) {
            return failed("compile", objectPath, trimmed, steps, e);
        }
        if (platformBinding.isPresent()) {
            if (pauseIfNeeded("compile", breakpointSet, ignorePauseOn, steps)) {
                return paused(trimmed, steps, "compile");
            }
            steps.add(new EvaluateStep("compile", "ok", Map.of("engine", "platform-binding", "expression", trimmed)));
            if (pauseIfNeeded("platform-binding", breakpointSet, ignorePauseOn, steps)) {
                return paused(trimmed, steps, "platform-binding");
            }
            steps.add(new EvaluateStep("platform-binding", "ok", Map.of(
                    "binding", platformBinding.get().getClass().getSimpleName())));
        } else {
            if (pauseIfNeeded("compile-cel", breakpointSet, ignorePauseOn, steps)) {
                return paused(trimmed, steps, "compile-cel");
            }
            try {
                expressionEngine.validateCelCompile(trimmed);
                steps.add(new EvaluateStep("compile-cel", "ok", Map.of("engine", "cel", "expression", trimmed)));
            } catch (Exception | StackOverflowError e) {
                return failed("compile-cel", objectPath, trimmed, steps, e);
            }
            if (pauseIfNeeded("cel-bindings", breakpointSet, ignorePauseOn, steps)) {
                return paused(trimmed, steps, "cel-bindings");
            }
            Map<String, Object> celBindings;
            try {
                celBindings = expressionEngine.buildEvaluationBindings(node, Map.of());
            } catch (StackOverflowError e) {
                return failed("cel-bindings", objectPath, trimmed, steps, e);
            }
            steps.add(new EvaluateStep("cel-bindings", "ok", celBindings));
        }

        if (pauseIfNeeded("evaluate", breakpointSet, ignorePauseOn, steps)) {
            return paused(trimmed, steps, "evaluate");
        }
        try {
            Object rawResult = evaluateRaw(node, trimmed, targetVariable);
            String resultType = rawResult != null ? rawResult.getClass().getSimpleName() : "null";
            steps.add(new EvaluateStep("evaluate", "ok", rawResult));
            if (targetVariable != null && !targetVariable.isBlank()) {
                if (pauseIfNeeded("map-result", breakpointSet, ignorePauseOn, steps)) {
                    return paused(trimmed, steps, "map-result");
                }
                steps.add(new EvaluateStep("map-result", "ok", Map.of(
                        "targetVariable", targetVariable,
                        "resultType", resultType
                )));
            }
            return new EvaluateResult(true, trimmed, rawResult, resultType, null, steps, false, null);
        } catch (Exception | StackOverflowError e) {
            return failed("evaluate", objectPath, trimmed, steps, e);
        }
    }

    private static EvaluateResult failed(
            String phase,
            String objectPath,
            String expression,
            List<EvaluateStep> steps,
            Throwable e
    ) {
        String error = e.getMessage();
        if (e instanceof StackOverflowError) {
            log.warn("Stack overflow in expression step {} on {} (length {}, starts with \"{}\")",
                    phase, logPreview(String.valueOf(objectPath)), expression.length(), logPreview(expression));
            error = STACK_OVERFLOW_ERROR;
        }
        steps.add(new EvaluateStep(phase, "error", error));
        return new EvaluateResult(false, expression, null, null, error, steps, false, null);
    }

    static String logPreview(String expression) {
        String head = expression.length() > LOG_PREVIEW_CHARS
                ? expression.substring(0, LOG_PREVIEW_CHARS) + "..."
                : expression;
        return head.replaceAll("[\\r\\n]", " ").replaceAll("\\p{Cntrl}", "?");
    }

    private static Set<String> normalizeBreakpoints(List<String> breakpoints) {
        if (breakpoints == null || breakpoints.isEmpty()) {
            return Set.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String phase : breakpoints) {
            if (phase != null && !phase.isBlank()) {
                normalized.add(phase.trim());
            }
        }
        return normalized;
    }

    private static boolean pauseIfNeeded(
            String phase,
            Set<String> breakpoints,
            String ignorePauseOn,
            List<EvaluateStep> steps
    ) {
        if (!breakpoints.contains(phase)) {
            return false;
        }
        if (phase.equals(ignorePauseOn)) {
            return false;
        }
        steps.add(new EvaluateStep(phase, "paused", Map.of("reason", "breakpoint", "phase", phase)));
        return true;
    }

    private static EvaluateResult paused(String expression, List<EvaluateStep> steps, String pausedAt) {
        return new EvaluateResult(true, expression, null, null, null, steps, true, pausedAt);
    }

    private Object evaluateRaw(PlatformObject node, String expression, String targetVariable) {
        if (PlatformBindingRegistry.matches(expression)) {
            DataSchema schema = resolveTargetSchema(node, targetVariable);
            Optional<DataRecord> record = bindingEvaluator.evaluate(
                    node,
                    targetVariable != null ? targetVariable : "_expr",
                    expression,
                    schema,
                    bindingContext
            );
            return record.map(DataRecord::firstRow).orElse(null);
        }
        return expressionEngine.evaluate(expression, node);
    }

    private static DataSchema resolveTargetSchema(PlatformObject node, String targetVariable) {
        if (targetVariable != null && !targetVariable.isBlank()) {
            return node.getVariable(targetVariable)
                    .map(Variable::schema)
                    .orElse(GENERIC_RESULT_SCHEMA);
        }
        return GENERIC_RESULT_SCHEMA;
    }

    private static Map<String, Object> buildVariableContext(PlatformObject node) {
        Map<String, Object> context = new LinkedHashMap<>();
        for (Variable variable : node.variables().values()) {
            variable.value().ifPresent(record -> {
                if (record.rowCount() > 0) {
                    Map<String, Object> row = record.firstRow();
                    context.put(variable.name(), row.size() == 1 ? row.values().iterator().next() : row);
                }
            });
        }
        return context;
    }

    private PlatformObject readableVariablesOnly(PlatformObject node, Authentication authentication) {
        PlatformObject readable = new PlatformObject(
                node.id(),
                node.path(),
                node.type(),
                node.displayName(),
                node.description(),
                node.templateId().orElse(null),
                node.sortOrder()
        );
        variableMemberAccessService.filterReadable(
                node.path(),
                node.variables().values(),
                authentication
        ).forEach(readable::addVariable);
        return readable;
    }

    public record EvaluateStep(String phase, String status, Object detail) {
    }

    public record EvaluateResult(
            boolean valid,
            String expression,
            Object result,
            String resultType,
            String error,
            List<EvaluateStep> steps,
            boolean paused,
            String pausedAt
    ) {
    }
}
