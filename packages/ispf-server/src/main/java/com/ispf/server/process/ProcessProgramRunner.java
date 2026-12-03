package com.ispf.server.process;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.config.ClusterProperties;
import com.ispf.server.expression.ExpressionEvaluationService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.PlatformLeaderLockService;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.security.acl.VariableMemberAccessService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Cyclic scheduler for PROCESS_PROGRAM objects (BL-172).
 * Evaluates {@code controlExpression} against {@code targetObjectPath} and writes the result
 * to {@code outputVariable} when the optional interlock passes.
 */
@Component
public class ProcessProgramRunner {

    private static final Logger log = LoggerFactory.getLogger(ProcessProgramRunner.class);

    private static final String LOCK_NAME = "process_program_runner";
    private static final Duration LOCK_TTL = Duration.ofSeconds(30);

    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final DataSchema BOOLEAN_VALUE = DataSchema.builder("booleanValue")
            .field("value", FieldType.BOOLEAN)
            .build();
    private static final DataSchema INTEGER_VALUE = DataSchema.builder("integerValue")
            .field("value", FieldType.INTEGER)
            .build();
    private static final DataSchema DOUBLE_VALUE = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();

    private final ProcessProgramObjectService processProgramObjectService;
    private final ExpressionEvaluationService expressionEvaluationService;
    private final ObjectManager objectManager;
    private final PlatformLeaderLockService leaderLockService;
    private final ClusterProperties clusterProperties;
    private ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver;
    private ObjectProvider<VariableMemberAccessService> variableMemberAccessService;
    private ObjectProvider<ObjectAccessService> objectAccessService;

    public ProcessProgramRunner(
            ProcessProgramObjectService processProgramObjectService,
            ExpressionEvaluationService expressionEvaluationService,
            ObjectManager objectManager,
            PlatformLeaderLockService leaderLockService,
            ClusterProperties clusterProperties
    ) {
        this.processProgramObjectService = processProgramObjectService;
        this.expressionEvaluationService = expressionEvaluationService;
        this.objectManager = objectManager;
        this.leaderLockService = leaderLockService;
        this.clusterProperties = clusterProperties;
    }

    @Autowired(required = false)
    void setSecurityProviders(
            ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver,
            ObjectProvider<VariableMemberAccessService> variableMemberAccessService,
            ObjectProvider<ObjectAccessService> objectAccessService
    ) {
        this.authorPrincipalResolver = authorPrincipalResolver;
        this.variableMemberAccessService = variableMemberAccessService;
        this.objectAccessService = objectAccessService;
    }

    @Scheduled(fixedDelayString = "${ispf.process-program.tick-ms:1000}")
    public void tick() {
        if (!clusterProperties.isSchedulerActive()) {
            return;
        }
        if (!objectManager.isInitialized()) {
            return;
        }
        leaderLockService.runIfLeader(
                LOCK_NAME,
                LOCK_TTL,
                () -> runDuePrograms(() -> leaderLockService.isHeld(LOCK_NAME))
        );
    }

    void runDuePrograms(BooleanSupplier stillLeader) {
        Instant now = Instant.now();
        for (ProcessProgramObjectService.ProcessProgramDefinition program : processProgramObjectService.listEnabled()) {
            if (!stillLeader.getAsBoolean()) {
                return;
            }
            if (program.lastCycleAt() != null
                    && program.lastCycleAt().plusMillis(program.cycleIntervalMs()).isAfter(now)) {
                continue;
            }
            runProgram(program, now);
        }
    }

    private void runProgram(ProcessProgramObjectService.ProcessProgramDefinition program, Instant now) {
        ObjectTreeTenantContext.runForOwnerPath(program.path(), () -> {
            String expression = program.controlExpression();
            if (expression == null || expression.isBlank()) {
                processProgramObjectService.recordCycle(program.path(), now, null);
                return;
            }
            String contextPath = program.targetObjectPath() != null && !program.targetObjectPath().isBlank()
                    ? program.targetObjectPath().trim()
                    : program.path();
            try {
                AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                        ? authorPrincipalResolver.getIfAvailable()
                        : null;
                if (resolver != null) {
                    resolver.runAsAuthor(program.owner(), contextPath, () ->
                            executeProgramAsAuthor(program, contextPath, now));
                } else {
                    executeProgramAsAuthor(program, contextPath, now);
                }
            } catch (ObjectNotFoundException ex) {
                log.warn("Process program {} missing object: {}", program.path(), ex.getMessage());
                processProgramObjectService.recordCycle(program.path(), now, ex.getMessage());
            } catch (Exception ex) {
                processProgramObjectService.recordCycle(program.path(), now, ex.getMessage());
            }
        });
    }

    private void executeProgramAsAuthor(
            ProcessProgramObjectService.ProcessProgramDefinition program,
            String contextPath,
            Instant now
    ) {
        if (!interlockAllows(program, contextPath)) {
            processProgramObjectService.recordCycle(program.path(), now, "interlock blocked");
            return;
        }
        ExpressionEvaluationService.EvaluateResult result = expressionEvaluationService.evaluate(
                contextPath,
                program.controlExpression(),
                null
        );
        if (!result.valid()) {
            processProgramObjectService.recordCycle(program.path(), now, result.error());
            return;
        }
        String output = stringify(result.result());
        if (program.outputVariable() != null && !program.outputVariable().isBlank()) {
            writeOutput(contextPath, program.outputVariable().trim(), result.result());
        }
        processProgramObjectService.recordCycle(program.path(), now, null, output);
    }

    private boolean interlockAllows(
            ProcessProgramObjectService.ProcessProgramDefinition program,
            String contextPath
    ) {
        String interlock = program.interlockExpression();
        if (interlock == null || interlock.isBlank()) {
            return true;
        }
        ExpressionEvaluationService.EvaluateResult result = expressionEvaluationService.evaluate(
                contextPath,
                interlock,
                null
        );
        if (!result.valid()) {
            throw new IllegalStateException("interlock error: " + result.error());
        }
        Object value = result.result();
        if (value instanceof Boolean bool) {
            return bool;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }

    private void writeOutput(String objectPath, String variableName, Object rawValue) {
        PlatformObject node = objectManager.require(objectPath);
        String canonical = node.path() != null ? node.path() : objectPath;
        if (VariableAclRequestContext.isMemberEnforced()) {
            if ("@bindingRules".equals(variableName) || "@bindings".equals(variableName)) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Process program cannot modify binding rules on " + canonical
                );
            }
            if ("owner".equals(variableName)
                    && node.type() != null
                    && (node.type() == ObjectType.WORKFLOW
                    || node.type() == ObjectType.CORRELATOR
                    || node.type() == ObjectType.SCHEDULE
                    || node.type() == ObjectType.PROCESS_PROGRAM)) {
                AuthorPrincipalResolver resolver = authorPrincipalResolver != null
                        ? authorPrincipalResolver.getIfAvailable()
                        : null;
                if (resolver == null || !resolver.isGlobalAdminCaller()) {
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            "Non-admin cannot modify owner on " + canonical
                    );
                }
            }
            Authentication auth = VariableAclRequestContext.requireAuthentication();
            VariableMemberAccessService memberAccess = variableMemberAccessService != null
                    ? variableMemberAccessService.getIfAvailable()
                    : null;
            ObjectAccessService access = objectAccessService != null
                    ? objectAccessService.getIfAvailable()
                    : null;
            var existing = node.getVariable(variableName);
            if (existing.isPresent() && memberAccess != null) {
                memberAccess.requireWrite(existing.get(), canonical, auth);
            } else if (access != null) {
                access.requireWrite(canonical, auth);
            }
        }
        DataSchema schema = node.getVariable(variableName)
                .map(Variable::schema)
                .orElse(STRING_VALUE);
        objectManager.setVariableValue(objectPath, variableName, toRecord(schema, rawValue));
    }

    private static DataRecord toRecord(DataSchema schema, Object rawValue) {
        FieldType type = schema.fields().isEmpty()
                ? FieldType.STRING
                : schema.fields().get(0).type();
        Object coerced = coerce(type, rawValue);
        String fieldName = schema.fields().isEmpty() ? "value" : schema.fields().get(0).name();
        DataSchema writeSchema = switch (type) {
            case BOOLEAN -> BOOLEAN_VALUE;
            case INTEGER -> INTEGER_VALUE;
            case LONG -> schema;
            case DOUBLE -> DOUBLE_VALUE;
            default -> schema.fields().isEmpty() ? STRING_VALUE : schema;
        };
        if (!schema.fields().isEmpty()
                && !writeSchema.fields().isEmpty()
                && writeSchema.fields().get(0).type() != type) {
            throw new IllegalArgumentException(
                    "Output schema does not match variable schema: expected " + type
                            + ", got " + writeSchema.fields().get(0).type()
            );
        }
        if (type == FieldType.STRING || schema.fields().isEmpty()) {
            return DataRecord.single(STRING_VALUE, Map.of("value", coerced == null ? "" : String.valueOf(coerced)));
        }
        return DataRecord.single(writeSchema, Map.of(fieldName, coerced));
    }

    private static Object coerce(FieldType type, Object rawValue) {
        if (rawValue == null) {
            return switch (type) {
                case BOOLEAN -> false;
                case INTEGER -> 0;
                case LONG -> 0L;
                case DOUBLE -> 0.0d;
                default -> "";
            };
        }
        return switch (type) {
            case BOOLEAN -> rawValue instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(rawValue));
            case INTEGER -> rawValue instanceof Number n ? n.intValue() : Integer.parseInt(String.valueOf(rawValue));
            case LONG -> rawValue instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(rawValue));
            case DOUBLE -> rawValue instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(rawValue));
            default -> String.valueOf(rawValue);
        };
    }

    private static String stringify(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
