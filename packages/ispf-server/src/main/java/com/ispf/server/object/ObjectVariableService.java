package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldDefinition;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.BlueprintOwnedMember;
import com.ispf.plugin.blueprint.BlueprintCatalogMetadata;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.HistorySampleMode;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.core.object.VariableStorageMode;
import com.ispf.expression.BindingExpressionValidator;
import com.ispf.expression.ExpressionEngine;
import com.ispf.expression.ExpressionException;
import com.ispf.server.alert.AlertRuleService;
import com.ispf.server.expression.ExpressionFormalVerificationService;
import com.ispf.server.application.function.ApplicationFunctionHandler;
import com.ispf.server.application.function.ApplicationFunctionStore;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.config.IspfRoles;
import com.ispf.server.function.FunctionExpressionBody;
import com.ispf.server.function.FunctionInvokeAccessService;
import com.ispf.server.function.PulseVariableFunctionHandler;
import com.ispf.server.ml.AnomalyAlertRuleEvaluator;
import com.ispf.server.report.ReportService;
import com.ispf.server.query.oq.ObjectQuerySpecParser;
import com.ispf.server.history.VariableHistoryService;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.security.acl.VariableMemberAccessService;
import com.ispf.server.workflow.WorkflowCronDue;
import com.ispf.server.workflow.WorkflowStoredJson;
import com.ispf.server.spi.DeviceTelemetryPolicy;
import com.ispf.server.function.java.JavaFunctionRuntimeService;
import com.ispf.server.workflow.WorkflowRuntimeFields;
import com.ispf.server.workflow.WorkflowService;
import com.ispf.server.workflow.WorkflowWebhookIndex;
import com.ispf.server.workflow.WorkflowWebhookIndexUnavailableException;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.persistence.ObjectNodeRepository;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.persistence.entity.ObjectNodeEntity;
import com.ispf.server.persistence.entity.ObjectVariableEntity;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Variable / function / event config ops used widely across the platform.
 * Extracted from {@link ObjectManager} (ADR-0048 Wave 4). Hot-path driver telemetry stays elsewhere.
 */
@Service
public class ObjectVariableService {

    /** Driver bookkeeping and the object icon. Schema stays with the platform. */
    private static final Set<String> SCHEMA_LOCKED = Set.of(
            "driverId",
            "driverPollIntervalMs",
            "driverConfigJson",
            "driverPointMappingsJson",
            "driverStatus",
            "driverAutoStart",
            "uiIcon"
    );

    private final ObjectManager objectManager;
    private final ObjectVariableRepository variableRepository;
    private final ObjectEntityMapper mapper;
    private final DeviceTelemetryPolicy telemetryPolicyService;
    private final JavaFunctionRuntimeService javaFunctionRuntimeService;
    private final FunctionScriptValidator scriptValidator;
    private final BlueprintRegistry blueprintRegistry;
    private final VariableHistoryService variableHistoryService;
    private final ExpressionEngine expressionEngine;
    private final ExpressionFormalVerificationService formalVerificationService;
    private final AnomalyAlertRuleEvaluator anomalyAlertRuleEvaluator;
    private final ObjectQuerySpecParser objectQuerySpecParser = new ObjectQuerySpecParser(new ObjectMapper());
    private ObjectProvider<WorkflowService> workflowService;
    private ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolverProvider;
    private ObjectProvider<FunctionInvokeAccessService> invokeAccessServiceProvider;
    private ObjectProvider<ApplicationFunctionStore> applicationFunctionStoreProvider;
    private ObjectProvider<VariableMemberAccessService> variableMemberAccessServiceProvider;
    private ObjectVariableConstraintRegistry variableConstraints;
    private ObjectProvider<com.ispf.server.security.PlatformRoleService> platformRoleService;
    private ObjectNodeRepository nodeRepository;

    private static final Set<ObjectType> OWNED_AUTOMATION_TYPES = Set.of(
            ObjectType.WORKFLOW,
            ObjectType.CORRELATOR,
            ObjectType.SCHEDULE,
            ObjectType.PROCESS_PROGRAM
    );

    /** Caller-supplied names for {@link #applyPreparedVariableValues}. Owner is added by the stamp. */
    private static final Set<String> SCHEDULE_ACTION_PAIR = Set.of("actionType", "actionJson");

    private static final Set<String> OWNED_RUNTIME_VARIABLES = Set.of(
            "instanceState",
            "lastRunAt",
            "lastTriggeredAt",
            "lastActionError",
            "lastStatus",
            "lastCycleAt",
            "lastError",
            "lastOutput"
    );

    public ObjectVariableService(
            @Lazy ObjectManager objectManager,
            ObjectVariableRepository variableRepository,
            ObjectEntityMapper mapper,
            @Lazy DeviceTelemetryPolicy telemetryPolicyService,
            JavaFunctionRuntimeService javaFunctionRuntimeService,
            FunctionScriptValidator scriptValidator,
            @Lazy BlueprintRegistry blueprintRegistry,
            @Lazy VariableHistoryService variableHistoryService
    ) {
        this(
                objectManager,
                variableRepository,
                mapper,
                telemetryPolicyService,
                javaFunctionRuntimeService,
                scriptValidator,
                blueprintRegistry,
                variableHistoryService,
                null,
                null
        );
    }

    public ObjectVariableService(
            @Lazy ObjectManager objectManager,
            ObjectVariableRepository variableRepository,
            ObjectEntityMapper mapper,
            @Lazy DeviceTelemetryPolicy telemetryPolicyService,
            JavaFunctionRuntimeService javaFunctionRuntimeService,
            FunctionScriptValidator scriptValidator,
            @Lazy BlueprintRegistry blueprintRegistry,
            @Lazy VariableHistoryService variableHistoryService,
            ExpressionEngine expressionEngine,
            ExpressionFormalVerificationService formalVerificationService
    ) {
        this(
                objectManager,
                variableRepository,
                mapper,
                telemetryPolicyService,
                javaFunctionRuntimeService,
                scriptValidator,
                blueprintRegistry,
                variableHistoryService,
                expressionEngine,
                formalVerificationService,
                null
        );
    }

    @Autowired
    public ObjectVariableService(
            @Lazy ObjectManager objectManager,
            ObjectVariableRepository variableRepository,
            ObjectEntityMapper mapper,
            @Lazy DeviceTelemetryPolicy telemetryPolicyService,
            JavaFunctionRuntimeService javaFunctionRuntimeService,
            FunctionScriptValidator scriptValidator,
            @Lazy BlueprintRegistry blueprintRegistry,
            @Lazy VariableHistoryService variableHistoryService,
            ExpressionEngine expressionEngine,
            ExpressionFormalVerificationService formalVerificationService,
            @Lazy AnomalyAlertRuleEvaluator anomalyAlertRuleEvaluator
    ) {
        this.objectManager = objectManager;
        this.variableRepository = variableRepository;
        this.mapper = mapper;
        this.telemetryPolicyService = telemetryPolicyService;
        this.javaFunctionRuntimeService = javaFunctionRuntimeService;
        this.scriptValidator = scriptValidator;
        this.blueprintRegistry = blueprintRegistry;
        this.variableHistoryService = variableHistoryService;
        this.expressionEngine = expressionEngine;
        this.formalVerificationService = formalVerificationService;
        this.anomalyAlertRuleEvaluator = anomalyAlertRuleEvaluator;
    }

    @Transactional
    public Variable setVariableValue(String path, String name, DataRecord value) {
        return setVariableValue(path, name, value, null);
    }

    @Autowired(required = false)
    void setWorkflowService(ObjectProvider<WorkflowService> workflowService) {
        this.workflowService = workflowService;
    }

    @Autowired(required = false)
    void setVariableConstraints(ObjectVariableConstraintRegistry variableConstraints) {
        this.variableConstraints = variableConstraints;
    }

    @Autowired(required = false)
    void setNodeRepository(ObjectNodeRepository nodeRepository) {
        this.nodeRepository = nodeRepository;
    }

    /**
     * Optional so a context that is still constructing {@code ObjectManager} can start.
     * When present, only invoke roles that are not already stored are checked.
     */
    @Autowired(required = false)
    void setPlatformRoleService(ObjectProvider<com.ispf.server.security.PlatformRoleService> platformRoleService) {
        this.platformRoleService = platformRoleService;
    }

    /**
     * Runs the shared constraint registry. Callers that already normalized a value get it back unchanged.
     */
    public DataRecord normalizeExternalValue(PlatformObject node, String name, DataRecord value) {
        if (variableConstraints == null || node == null || name == null || value == null) {
            return value;
        }
        return variableConstraints.normalize(node, name, value);
    }

    @Autowired(required = false)
    void setFunctionSecurityProviders(
            ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolverProvider,
            ObjectProvider<FunctionInvokeAccessService> invokeAccessServiceProvider,
            ObjectProvider<ApplicationFunctionStore> applicationFunctionStoreProvider,
            ObjectProvider<VariableMemberAccessService> variableMemberAccessServiceProvider
    ) {
        this.authorPrincipalResolverProvider = authorPrincipalResolverProvider;
        this.invokeAccessServiceProvider = invokeAccessServiceProvider;
        this.applicationFunctionStoreProvider = applicationFunctionStoreProvider;
        this.variableMemberAccessServiceProvider = variableMemberAccessServiceProvider;
    }

    // Backwards-compatible setter overload if tests call 3-arg variant directly.
    void setFunctionSecurityProviders(
            ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolverProvider,
            ObjectProvider<FunctionInvokeAccessService> invokeAccessServiceProvider,
            ObjectProvider<ApplicationFunctionStore> applicationFunctionStoreProvider
    ) {
        setFunctionSecurityProviders(
                authorPrincipalResolverProvider,
                invokeAccessServiceProvider,
                applicationFunctionStoreProvider,
                null
        );
    }

    /**
     * Runs {@code write} under the workflow webhook-slug guard when it changes a workflow's {@code webhookSlug} or
     * {@code status}, whatever the caller (REST, agent tools, refs, binding rules, scripts, bundles); any other
     * write runs as is. Refused with 503 when the workflow service is missing, so the check cannot be skipped.
     */
    public <T> T guardWorkflowWrite(PlatformObject node, String name, DataRecord value, Supplier<T> write) {
        if (!WorkflowService.guardsExternalVariableWrite(node, name)
                || WorkflowWebhookIndex.isGuardedWriteInProgress(node.path())) {
            return write.get();
        }
        WorkflowService workflows = workflowService != null ? workflowService.getIfAvailable() : null;
        if (workflows == null) {
            throw new WorkflowWebhookIndexUnavailableException(
                    "Workflow service unavailable; " + name + " writes on workflows are refused", null);
        }
        return workflows.applyExternalVariableWrite(node, name, value, write);
    }

    @Transactional
    public Variable setVariableValue(String path, String name, DataRecord value, Instant observedAt) {
        assertUserVariable(name);
        PlatformObject node = objectManager.tree().require(path);
        if (WorkflowService.guardsExternalVariableWrite(node, name)
                && !WorkflowWebhookIndex.isGuardedWriteInProgress(node.path())) {
            return guardWorkflowWrite(node, name, value, () -> setVariableValue(path, name, value, observedAt));
        }
        String canonicalPath = canonicalPathOf(node, path);
        Variable[] written = new Variable[1];
        runWithWriteLocks(canonicalPath, node, name, () ->
                written[0] = setVariableValueUnderLock(path, name, value, observedAt));
        return written[0];
    }

    private Variable setVariableValueUnderLock(String path, String name, DataRecord value, Instant observedAt) {
        PlatformObject node = objectManager.tree().require(path);
        DataRecord normalized = normalizeExternalValue(node, name, value);
        String canonicalPath = canonicalPathOf(node, path);
        objectManager.assertExpectedRevision(canonicalPath);
        boolean runtimeOnly = OWNED_RUNTIME_VARIABLES.contains(name);
        guardOwnedObjectVariableEdit(node, canonicalPath, name, runtimeOnly);
        rejectNonPositiveRefreshInterval(node, name, normalized);
        rejectNonPositiveCycleInterval(node, name, normalized);
        WorkflowStoredJson.rejectUnreadable(node, name, normalized);
        rejectInvalidWorkflowCron(node, name, normalized);
        rejectInvalidWorkflowRuntimeFields(node, name, normalized);
        rejectInvalidProcessProgramExpression(node, name, normalized);
        rejectMissingProcessProgramTarget(node, name, normalized);
        rejectInvalidReportQuery(node, name, normalized);
        rejectNonPositiveReportMaxRows(node, name, normalized);
        long revisionBefore = node.revision();
        DataRecord before = node.getVariable(name).flatMap(Variable::value).orElse(null);
        node.setVariableValue(name, normalized);
        Variable variable = node.getVariable(name).orElseThrow();
        objectManager.persistVariable(canonicalPath, variable);
        if (!runtimeOnly && !"owner".equals(name)) {
            stampOwnedObjectAuthorIfAuthenticated(node, canonicalPath);
        }
        objectManager.bumpRevision(node);
        objectManager.recordAudit(
                canonicalPath,
                "SET_VARIABLE_VALUE",
                name,
                revisionBefore,
                node.revision(),
                mapper.auditDiff(before, normalized)
        );
        objectManager.publishConfigChange(
                ObjectChangeEvent.variableUpdated(
                        canonicalPath,
                        name,
                        false,
                        true,
                        observedAt,
                        normalized,
                        variable.includePreviousValueInEvent() ? before : null
                ),
                node
        );
        return variable;
    }

    @Transactional
    public void deleteVariable(String path, String name) {
        if (BlueprintCatalogMetadata.isCatalogVariable(name)) {
            throw new IllegalArgumentException("Cannot delete catalog variable: " + name);
        }
        assertUserVariable(name);
        PlatformObject node = objectManager.tree().require(path);
        String canonicalPath = canonicalPathOf(node, path);
        runWithWriteLocks(canonicalPath, node, name, () -> deleteVariableUnderLock(path, name));
    }

    private void deleteVariableUnderLock(String path, String name) {
        PlatformObject node = objectManager.tree().require(path);
        String canonicalPath = canonicalPathOf(node, path);
        objectManager.assertExpectedRevision(canonicalPath);
        if (CatalogSchemaVariables.isIntrinsicSchemaVariable(node, name, blueprintRegistry)) {
            throw new IllegalArgumentException("Cannot delete catalog variable: " + name);
        }
        BlueprintOwnedMember.assertDeletableVariable(node, name);
        Optional<Variable> existing = node.getVariable(name);
        if (existing.isEmpty()) {
            return;
        }
        guardOwnedObjectVariableEdit(node, canonicalPath, name, false);
        guardVariableAclEdit(canonicalPath, existing.get(), true);
        long revisionBefore = node.revision();
        Map<String, Object> before = variableSnapshot(existing.get());
        node.removeVariable(name);
        if (variableHistoryService != null) {
            variableHistoryService.forgetVariable(canonicalPath, name);
        }
        variableRepository.deleteByObjectPathAndName(canonicalPath, name);
        objectManager.bumpRevision(node);
        objectManager.recordAudit(
                canonicalPath,
                "DELETE_VARIABLE",
                name,
                revisionBefore,
                node.revision(),
                mapper.auditDiff(before, null)
        );
        objectManager.publishConfigChange(ObjectChangeEvent.variableUpdated(canonicalPath, name), node);
    }

    @Transactional
    public Variable createVariable(
            String path,
            String name,
            DataSchema schema,
            boolean readable,
            boolean writable,
            DataRecord initialValue,
            boolean historyEnabled,
            Integer historyRetentionDays
    ) {
        return createVariable(
                path,
                name,
                schema,
                readable,
                writable,
                initialValue,
                historyEnabled,
                historyRetentionDays,
                List.of(),
                List.of()
        );
    }

    @Transactional
    public Variable createVariable(
            String path,
            String name,
            DataSchema schema,
            boolean readable,
            boolean writable,
            DataRecord initialValue,
            boolean historyEnabled,
            Integer historyRetentionDays,
            List<String> readRoles,
            List<String> writeRoles
    ) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Variable name is required");
        }
        StoredTextLimits.requireAtMost(name, StoredTextLimits.VARIABLE_NAME, "variable name");
        if (ObjectUiIconService.UI_ICON_VARIABLE.equals(name) || BindingStateVariables.isReserved(name)) {
            throw new IllegalArgumentException("Reserved variable name: " + name);
        }
        PlatformObject node = objectManager.tree().require(path);
        if (initialValue != null && WorkflowService.guardsExternalVariableWrite(node, name)
                && !WorkflowWebhookIndex.isGuardedWriteInProgress(node.path())) {
            return guardWorkflowWrite(node, name, initialValue, () -> createVariable(
                    path, name, schema, readable, writable, initialValue, historyEnabled, historyRetentionDays,
                    readRoles, writeRoles));
        }
        String canonicalPath = canonicalPathOf(node, path);
        Variable[] created = new Variable[1];
        runWithWriteLocks(canonicalPath, node, name, () ->
                created[0] = createVariableUnderLock(
                        path, name, schema, readable, writable, initialValue, historyEnabled, historyRetentionDays,
                        readRoles, writeRoles));
        return created[0];
    }

    private Variable createVariableUnderLock(
            String path,
            String name,
            DataSchema schema,
            boolean readable,
            boolean writable,
            DataRecord initialValue,
            boolean historyEnabled,
            Integer historyRetentionDays,
            List<String> readRoles,
            List<String> writeRoles
    ) {
        PlatformObject node = objectManager.tree().require(path);
        String canonicalPath = canonicalPathOf(node, path);
        if (node.getVariable(name).isPresent()) {
            throw new IllegalArgumentException("Variable already exists: " + name);
        }
        validateNewInvokeRoles(readRoles, List.of());
        validateNewInvokeRoles(writeRoles, List.of());
        DataRecord normalized = initialValue == null ? null : normalizeExternalValue(node, name, initialValue);
        objectManager.assertExpectedRevision(canonicalPath);
        guardOwnedObjectVariableEdit(node, canonicalPath, name, false);
        long revisionBefore = node.revision();
        Variable variable = new Variable(
                name,
                schema,
                readable,
                writable,
                normalized,
                historyEnabled,
                historyRetentionDays,
                readRoles,
                writeRoles
        );
        node.addVariable(variable);
        objectManager.persistVariable(canonicalPath, variable);
        if (variableHistoryService != null) {
            variableHistoryService.forgetVariable(canonicalPath, name);
        }
        objectManager.bumpRevision(node);
        objectManager.recordAudit(
                canonicalPath,
                "CREATE_VARIABLE",
                name,
                revisionBefore,
                node.revision(),
                mapper.auditDiff(null, variableSnapshot(variable))
        );
        objectManager.publishConfigChange(ObjectChangeEvent.variableUpdated(canonicalPath, name), node);
        return node.getVariable(name).orElseThrow();
    }

    @Transactional
    public Variable updateVariableDefinition(
            String path,
            String name,
            Boolean readable,
            Boolean writable
    ) {
        return updateVariableDefinition(path, name, readable, writable, null, null, null);
    }

    @Transactional
    public Variable updateVariableDefinition(
            String path,
            String name,
            Boolean readable,
            Boolean writable,
            List<String> readRoles,
            List<String> writeRoles
    ) {
        return updateVariableDefinition(path, name, readable, writable, readRoles, writeRoles, null);
    }

    @Transactional
    public Variable updateVariableDefinition(
            String path,
            String name,
            Boolean readable,
            Boolean writable,
            List<String> readRoles,
            List<String> writeRoles,
            DataSchema schema
    ) {
        PlatformObject node = objectManager.tree().require(path);
        String canonicalPath = canonicalPathOf(node, path);
        objectManager.assertExpectedRevision(canonicalPath);
        long revisionBefore = node.revision();
        Variable variable = node.getVariable(name)
                .orElseThrow(() -> new IllegalArgumentException("Unknown variable: " + name));
        if (ObjectUiIconService.UI_ICON_VARIABLE.equals(name) || BindingStateVariables.isReserved(name)) {
            throw new IllegalArgumentException("Cannot modify reserved variable: " + name);
        }
        guardOwnedObjectVariableEdit(node, canonicalPath, name, false);
        guardVariableAclEdit(canonicalPath, variable, readRoles != null);
        validateNewInvokeRoles(readRoles, variable.readRoles());
        validateNewInvokeRoles(writeRoles, variable.writeRoles());
        Map<String, Object> before = variableDefinitionSnapshot(variable);
        boolean nextReadable = readable != null ? readable : variable.readable();
        boolean nextWritable = writable != null ? writable : variable.writable();
        List<String> nextReadRoles = readRoles != null ? readRoles : variable.readRoles();
        List<String> nextWriteRoles = writeRoles != null ? writeRoles : variable.writeRoles();
        Variable updated;
        if (schema == null) {
            updated = variable.withDefinition(
                    nextReadable,
                    nextWritable,
                    variable.historyEnabled(),
                    variable.historyRetentionDays().orElse(null),
                    nextReadRoles,
                    nextWriteRoles
            );
        } else {
            assertSchemaEditable(node, name);
            DataSchema named = normalizeSchema(name, schema);
            DataRecord aligned = alignRecord(variable.value().orElse(null), variable.schema(), named);
            updated = new Variable(
                    name,
                    named,
                    nextReadable,
                    nextWritable,
                    aligned,
                    variable.historyEnabled(),
                    variable.historyRetentionDays().orElse(null),
                    variable.historySampleMode(),
                    variable.includePreviousValueInEvent(),
                    variable.storageMode(),
                    variable.telemetryPublishModeOverride().orElse(null),
                    nextReadRoles,
                    nextWriteRoles
            );
        }
        node.addVariable(updated);
        objectManager.persistVariable(canonicalPath, updated);
        objectManager.bumpRevision(node);
        objectManager.recordAudit(
                canonicalPath,
                "UPDATE_VARIABLE",
                name,
                revisionBefore,
                node.revision(),
                mapper.auditDiff(before, variableDefinitionSnapshot(updated))
        );
        objectManager.publishConfigChange(ObjectChangeEvent.variableUpdated(canonicalPath, name), node);
        return updated;
    }

    @Transactional
    public FunctionDescriptor upsertFunction(String path, FunctionDescriptor function) {
        if (function == null || function.name() == null || function.name().isBlank()) {
            throw new IllegalArgumentException("Function name is required");
        }
        StoredTextLimits.requireAtMost(function.name(), StoredTextLimits.FUNCTION_NAME, "function name");
        PlatformObject node = objectManager.tree().require(path);
        String canonicalPath = canonicalPathOf(node, path);
        FunctionDescriptor before = node.functions().get(function.name());

        AuthorPrincipalResolver resolver = authorPrincipalResolverProvider != null
                ? authorPrincipalResolverProvider.getIfAvailable()
                : null;
        FunctionInvokeAccessService invokeAccess = invokeAccessServiceProvider != null
                ? invokeAccessServiceProvider.getIfAvailable()
                : null;
        Authentication caller = resolver != null ? resolver.currentAuthentication() : null;
        boolean authenticatedCaller = resolver != null && resolver.isAuthenticated(caller);
        boolean globalAdmin = authenticatedCaller && IspfRoles.isGlobalAdmin(caller);
        if (authenticatedCaller && !globalAdmin) {
            if (function.runAs()) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Only global admin may set runAs on function " + function.name()
                );
            }
            assertNonAdminCanModifyFunction(canonicalPath, function.name(), before, caller, resolver, invokeAccess, "modify");
        }

        String sourceType;
        try {
            sourceType = canonicalSourceType(function.sourceType());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Function " + function.name() + ": " + ex.getMessage(), ex);
        }
        if (!java.util.Objects.equals(sourceType, function.sourceType())) {
            function = new FunctionDescriptor(
                    function.name(),
                    function.description(),
                    function.inputSchema(),
                    function.outputSchema(),
                    sourceType,
                    function.sourceBody(),
                    function.dataSourcePath(),
                    function.version(),
                    function.invokeRoles(),
                    function.owner(),
                    function.runAs()
            );
        }
        FunctionDescriptor toSave = function;
        if (function.hasScriptBody()) {
            try {
                String normalized = scriptValidator.normalizeAliases(function.sourceBody());
                if (normalized != null && !normalized.equals(function.sourceBody())) {
                    toSave = new FunctionDescriptor(
                            function.name(),
                            function.description(),
                            function.inputSchema(),
                            function.outputSchema(),
                            function.sourceType(),
                            normalized,
                            function.dataSourcePath(),
                            function.version(),
                            function.invokeRoles(),
                            function.owner(),
                            function.runAs()
                    );
                }
                scriptValidator.validate(toSave.sourceBody());
                FunctionScriptValidator.InvokeTargetAccessChecker targetAccessChecker =
                        (authenticatedCaller && !globalAdmin && invokeAccess != null)
                                ? (targetPath, targetFn) -> invokeAccess.requireAuthorCanTarget(targetPath, targetFn, caller)
                                : null;
                scriptValidator.validateResolvedTargets(
                        toSave.sourceBody(),
                        canonicalPath,
                        objectManager,
                        targetAccessChecker
                );
                if (scriptValidator.containsSqlStep(toSave.sourceBody())) {
                    String canonicalDs = requireSqlDataSource(toSave.dataSourcePath());
                    // Rebuild when trimmed/omitted form differs (incl. whitespace-only → null).
                    if (!Objects.equals(canonicalDs, toSave.dataSourcePath())) {
                        toSave = new FunctionDescriptor(
                                toSave.name(),
                                toSave.description(),
                                toSave.inputSchema(),
                                toSave.outputSchema(),
                                toSave.sourceType(),
                                toSave.sourceBody(),
                                canonicalDs,
                                toSave.version(),
                                toSave.invokeRoles(),
                                toSave.owner(),
                                toSave.runAs()
                        );
                    }
                }
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Function " + function.name() + ": " + ex.getMessage(), ex);
            }
        }
        if (function.sourceType() != null && "expression".equalsIgnoreCase(function.sourceType().trim())) {
            try {
                FunctionExpressionBody.parse(function.sourceBody());
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Function " + function.name() + ": " + ex.getMessage(), ex);
            }
        }
        PulseVariableFunctionHandler.PulseConfig pulseConfig = null;
        if (function.sourceType() != null && "pulse".equalsIgnoreCase(function.sourceType().trim())) {
            try {
                pulseConfig = PulseVariableFunctionHandler.parseConfig(new ObjectMapper(), function.sourceBody());
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Function " + function.name() + ": " + ex.getMessage(), ex);
            }
        }
        if (function.sourceType() != null && "object-query".equalsIgnoreCase(function.sourceType().trim())) {
            try {
                var spec = objectQuerySpecParser.parse(function.sourceBody());
                if (spec.from() == null
                        || spec.from().sourcePathPattern() == null
                        || spec.from().sourcePathPattern().isBlank()) {
                    throw new IllegalArgumentException("from.sourcePathPattern is required");
                }
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Function " + function.name() + ": " + ex.getMessage(), ex);
            }
        }
        objectManager.assertExpectedRevision(canonicalPath);
        if (pulseConfig != null) {
            String targetPath = pulseConfig.objectPath() != null && !pulseConfig.objectPath().isBlank()
                    ? pulseConfig.objectPath()
                    : canonicalPath;
            PlatformObject target = targetPath.equals(canonicalPath)
                    ? node
                    : objectManager.tree().findByPath(targetPath).orElseThrow(
                            () -> new IllegalArgumentException("Unknown object: " + targetPath));
            if (target.getVariable(pulseConfig.variable()).isEmpty()) {
                throw new IllegalArgumentException(
                        "Function " + function.name() + ": Unknown variable: " + pulseConfig.variable());
            }
        }
        if (authenticatedCaller) {
            toSave = toSave.withAuthz(resolver.ownerForWrite(null), globalAdmin && toSave.runAs());
        } else {
            String existingOwner = before != null ? before.owner() : null;
            toSave = toSave.withAuthz(
                    resolver != null ? resolver.ownerForWrite(existingOwner) : existingOwner,
                    toSave.runAs()
            );
        }
        validateNewInvokeRoles(toSave.invokeRoles(), before != null ? before.invokeRoles() : List.of());
        long revisionBefore = node.revision();
        javaFunctionRuntimeService.syncOnSave(canonicalPath, toSave, before);
        node.addFunction(toSave);
        objectManager.persistNodeConfig(
                node,
                "UPSERT_FUNCTION",
                toSave.name(),
                mapper.auditDiff(before, toSave)
        );
        objectManager.publishConfigChange(ObjectChangeType.UPDATED, canonicalPath, revisionBefore);
        return toSave;
    }

    /**
     * Blank {@code dataSourcePath} is valid — SQL runs on the platform catalog at invoke time.
     * A non-blank path must name an existing {@link ObjectType#DATA_SOURCE}.
     *
     * @return trimmed canonical path, or {@code null} when omitted
     */
    private String requireSqlDataSource(String dataSourcePath) {
        if (dataSourcePath == null || dataSourcePath.isBlank()) {
            return null;
        }
        String path = dataSourcePath.trim();
        PlatformObject source = objectManager.tree().findByPath(path)
                .orElseThrow(() -> new IllegalArgumentException("Unknown data source: " + path));
        if (source.type() != ObjectType.DATA_SOURCE) {
            throw new IllegalArgumentException("Not a data source: " + path + " (type " + source.type() + ")");
        }
        return canonicalPathOf(source, path);
    }

    private static String canonicalSourceType(String sourceType) {
        if (sourceType == null) {
            return null;
        }
        String trimmed = sourceType.trim();
        if (trimmed.isEmpty()) {
            // Blank type with a script body is treated as script (same as FunctionDescriptor.hasScriptBody / bundle validator).
            return null;
        }
        if ("script".equalsIgnoreCase(trimmed)) {
            return "script";
        }
        if ("expression".equalsIgnoreCase(trimmed)) {
            return "expression";
        }
        if ("object-query".equalsIgnoreCase(trimmed)) {
            return "object-query";
        }
        if ("pulse".equalsIgnoreCase(trimmed)) {
            return "pulse";
        }
        if ("java".equalsIgnoreCase(trimmed)) {
            return "java";
        }
        throw new IllegalArgumentException("Unknown source type: " + sourceType);
    }

    @Transactional
    public void deleteFunction(String path, String name) {
        PlatformObject node = objectManager.tree().require(path);
        String canonicalPath = canonicalPathOf(node, path);
        objectManager.assertExpectedRevision(canonicalPath);
        BlueprintOwnedMember.assertDeletableFunction(node, name);
        FunctionDescriptor before = node.functions().get(name);
        if (before == null) {
            return;
        }
        AuthorPrincipalResolver resolver = authorPrincipalResolverProvider != null
                ? authorPrincipalResolverProvider.getIfAvailable()
                : null;
        FunctionInvokeAccessService invokeAccess = invokeAccessServiceProvider != null
                ? invokeAccessServiceProvider.getIfAvailable()
                : null;
        Authentication caller = resolver != null ? resolver.currentAuthentication() : null;
        if (resolver != null && resolver.isAuthenticated(caller) && !IspfRoles.isGlobalAdmin(caller)) {
            assertNonAdminCanModifyFunction(canonicalPath, name, before, caller, resolver, invokeAccess, "delete");
        }
        long revisionBefore = node.revision();
        node.removeFunction(name);
        javaFunctionRuntimeService.unregister(canonicalPath, name);
        objectManager.persistNodeConfig(node, "DELETE_FUNCTION", name, mapper.auditDiff(before, null));
        objectManager.publishConfigChange(ObjectChangeType.UPDATED, canonicalPath, revisionBefore);
    }

    private void assertNonAdminCanModifyFunction(
            String canonicalPath,
            String functionName,
            FunctionDescriptor before,
            Authentication caller,
            AuthorPrincipalResolver resolver,
            FunctionInvokeAccessService invokeAccess,
            String action
    ) {
        if (before != null) {
            if (before.runAs()) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Non-admin cannot " + action + " elevated runAs function: " + functionName
                );
            }
            if (invokeAccess != null
                    && !invokeAccess.canInvoke(canonicalPath, before.name(), before.invokeRoles(), caller)) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Non-admin cannot " + action + " function they cannot invoke: " + functionName
                );
            }
        }
        ApplicationFunctionStore store = applicationFunctionStoreProvider != null
                ? applicationFunctionStoreProvider.getIfAvailable()
                : null;
        if (store != null) {
            ApplicationFunctionHandler.DeployedFunction deployed =
                    store.findLatest(canonicalPath, functionName).orElse(null);
            if (deployed != null) {
                if (deployed.runAs()) {
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            "Non-admin cannot " + action + " elevated runAs deployed function: " + functionName
                    );
                }
                String callerName = resolver != null ? resolver.authorName(caller) : null;
                boolean adminOwned = resolver != null && resolver.isAdminOwner(deployed.owner());
                boolean shadowsOtherOwner = before == null
                        && (deployed.owner() == null
                                || deployed.owner().isBlank()
                                || callerName == null
                                || !deployed.owner().equalsIgnoreCase(callerName));
                if (adminOwned || shadowsOtherOwner) {
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            "Non-admin cannot " + action + " deployed function: " + functionName
                    );
                }
                List<String> effectiveRoles = before != null ? before.invokeRoles() : List.of();
                if (invokeAccess != null && !invokeAccess.canInvoke(canonicalPath, functionName, effectiveRoles, caller)) {
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            "Non-admin cannot " + action + " deployed function they cannot invoke: " + functionName
                    );
                }
            }
        }
    }

    @Transactional
    public EventDescriptor upsertEvent(String path, EventDescriptor event) {
        if (event == null || event.name() == null || event.name().isBlank()) {
            throw new IllegalArgumentException("Event name is required");
        }
        PlatformObject node = objectManager.tree().require(path);
        String canonicalPath = canonicalPathOf(node, path);
        objectManager.assertExpectedRevision(canonicalPath);
        long revisionBefore = node.revision();
        EventDescriptor before = node.events().get(event.name());
        validateNewInvokeRoles(event.invokeRoles(), before != null ? before.invokeRoles() : List.of());
        node.addEvent(event);
        objectManager.persistNodeConfig(node, "UPSERT_EVENT", event.name(), mapper.auditDiff(before, event));
        objectManager.publishConfigChange(ObjectChangeType.UPDATED, canonicalPath, revisionBefore);
        return event;
    }

    @Transactional
    public void deleteEvent(String path, String name) {
        PlatformObject node = objectManager.tree().require(path);
        String canonicalPath = canonicalPathOf(node, path);
        objectManager.assertExpectedRevision(canonicalPath);
        BlueprintOwnedMember.assertDeletableEvent(node, name);
        EventDescriptor before = node.events().get(name);
        if (before == null) {
            return;
        }
        long revisionBefore = node.revision();
        node.removeEvent(name);
        objectManager.persistNodeConfig(node, "DELETE_EVENT", name, mapper.auditDiff(before, null));
        objectManager.publishConfigChange(ObjectChangeType.UPDATED, canonicalPath, revisionBefore);
    }

    @Transactional
    public Variable updateVariableHistory(
            String path,
            String name,
            boolean historyEnabled,
            Integer historyRetentionDays,
            String telemetryPublishMode
    ) {
        return updateVariableHistory(
                path,
                name,
                historyEnabled,
                historyRetentionDays,
                telemetryPublishMode,
                null,
                null,
                null
        );
    }

    @Transactional
    public Variable updateVariableHistory(
            String path,
            String name,
            boolean historyEnabled,
            Integer historyRetentionDays,
            String telemetryPublishMode,
            HistorySampleMode historySampleMode,
            Boolean includePreviousValueInEvent,
            VariableStorageMode storageMode
    ) {
        telemetryPolicyService.validatePublishModeOverride(telemetryPublishMode);
        PlatformObject node = objectManager.tree().require(path);
        String canonicalPath = canonicalPathOf(node, path);
        objectManager.assertExpectedRevision(canonicalPath);
        long revisionBefore = node.revision();
        Variable variable = node.getVariable(name)
                .orElseThrow(() -> new IllegalArgumentException("Unknown variable: " + name));
        guardOwnedObjectVariableEdit(node, canonicalPath, name, false);
        guardVariableAclEdit(canonicalPath, variable, false);
        Map<String, Object> before = variableHistorySnapshot(variable);
        Variable updated = variable.withPolicySettings(
                historyEnabled,
                historyRetentionDays,
                historySampleMode != null ? historySampleMode : variable.historySampleMode(),
                includePreviousValueInEvent != null
                        ? includePreviousValueInEvent
                        : variable.includePreviousValueInEvent(),
                storageMode != null ? storageMode : variable.storageMode(),
                telemetryPublishMode
        );
        node.addVariable(updated);
        objectManager.persistVariable(canonicalPath, updated);
        objectManager.bumpRevision(node);
        telemetryPolicyService.invalidateVariable(canonicalPath, name);
        if (variableHistoryService != null) {
            variableHistoryService.refreshSamplingPolicy(canonicalPath, name);
        }
        objectManager.recordAudit(
                canonicalPath,
                "UPDATE_VARIABLE_HISTORY",
                name,
                revisionBefore,
                node.revision(),
                mapper.auditDiff(before, variableHistorySnapshot(updated))
        );
        objectManager.publishConfigChange(ObjectChangeEvent.variableUpdated(canonicalPath, name), node);
        return updated;
    }

    @Transactional
    public Variable setSystemVariableValue(String path, String name, DataRecord value) {
        PlatformObject node = objectManager.tree().require(path);
        String canonicalPath = canonicalPathOf(node, path);
        Variable[] written = new Variable[1];
        runWithWriteLocks(canonicalPath, node, name, () ->
                written[0] = setSystemVariableValueUnderLock(path, name, value));
        return written[0];
    }

    private Variable setSystemVariableValueUnderLock(String path, String name, DataRecord value) {
        PlatformObject node = objectManager.tree().require(path);
        String canonicalPath = canonicalPathOf(node, path);
        DataRecord normalized = normalizeExternalValue(node, name, value);
        Variable variable = node.getVariable(name)
                .orElseThrow(() -> new IllegalArgumentException("Unknown variable: " + name));
        if (variable.writable()) {
            variable.setValue(normalized);
        } else {
            variable.setComputedValue(normalized);
        }
        objectManager.persistVariable(canonicalPath, variable);
        objectManager.publish(ObjectChangeEvent.variableUpdated(canonicalPath, name));
        return variable;
    }

    /**
     * Schedule action pair only. Not a general variable write: the caller map may contain
     * {@code actionType} and {@code actionJson}. A read-only variable is refused before any row
     * is saved. {@code stampOwner} adds {@code owner} in the same write.
     * <p>
     * Both rows and the node revision are flushed before the live node changes. A failure from
     * that flush leaves the in-memory node as it was. The surrounding transaction rolls the
     * database back.
     */
    @Transactional
    void applyPreparedVariableValues(String path, Map<String, DataRecord> values, boolean stampOwner) {
        if (values == null || values.isEmpty()) {
            return;
        }
        PlatformObject node = objectManager.tree().require(path);
        String canonicalPath = canonicalPathOf(node, path);
        LinkedHashMap<String, DataRecord> requested = new LinkedHashMap<>();
        for (Map.Entry<String, DataRecord> entry : values.entrySet()) {
            if (!SCHEDULE_ACTION_PAIR.contains(entry.getKey())) {
                throw new IllegalArgumentException(
                        "Prepared write only accepts a schedule action pair: " + entry.getKey());
            }
            requested.put(entry.getKey(), entry.getValue());
        }
        withVariableLocks(canonicalPath, scheduleActionLockNames(stampOwner), () -> {
            // reloadFromDatabase can replace the node while this write waits for the locks.
            PlatformObject live = objectManager.tree().require(canonicalPath);
            for (Map.Entry<String, DataRecord> entry : requested.entrySet()) {
                guardPreparedVariable(live, canonicalPath, entry.getKey(), entry.getValue());
            }
            LinkedHashMap<String, DataRecord> normalized = new LinkedHashMap<>();
            for (Map.Entry<String, DataRecord> entry : requested.entrySet()) {
                normalized.put(entry.getKey(), normalizeExternalValue(live, entry.getKey(), entry.getValue()));
            }
            DataRecord ownerRecord = stampOwner ? ownerStampRecord(live) : null;
            if (ownerRecord != null) {
                normalized.putIfAbsent("owner", ownerRecord);
            }
            applyPreparedUnderLock(live, canonicalPath, normalized, ownerRecord != null);
        });
    }

    private void applyPreparedUnderLock(
            PlatformObject node,
            String canonicalPath,
            Map<String, DataRecord> normalized,
            boolean stampOwner
    ) {
        // After the variable locks: a concurrent edit that landed while we waited is visible here.
        objectManager.assertExpectedRevision(canonicalPath);
        Map<String, DataRecord> before = new LinkedHashMap<>();
        List<Variable> detached = new ArrayList<>();
        for (Map.Entry<String, DataRecord> entry : normalized.entrySet()) {
            Variable live = node.getVariable(entry.getKey())
                    .orElseThrow(() -> new IllegalArgumentException("Unknown variable: " + entry.getKey()));
            if (!live.writable() && !("owner".equals(entry.getKey()) && stampOwner)) {
                throw new IllegalStateException("Variable is read-only: " + entry.getKey());
            }
            before.put(entry.getKey(), live.value().orElse(null));
            detached.add(detachedWithValue(live, entry.getValue()));
        }
        long revisionBefore = node.revision();
        String changedByBefore = node.lastChangedBy();
        Instant changedAtBefore = node.lastChangedAt();
        long nextRevision = revisionBefore + 1;
        String actor = ObjectRevisionContext.actor();
        Instant now = Instant.now();
        PreparedRows rows = writePreparedRows(canonicalPath, detached, nextRevision, actor, now);
        Map<String, Variable> previousVariables = new LinkedHashMap<>();
        for (String name : normalized.keySet()) {
            node.getVariable(name).ifPresent(live -> previousVariables.put(name, snapshotVariable(live)));
        }
        node.getVariable("owner").ifPresent(live -> previousVariables.putIfAbsent("owner", snapshotVariable(live)));
        try {
            for (Variable copy : detached) {
                if (rows.storedNames().contains(copy.name())) {
                    applyDetached(node, copy);
                }
            }
            if (rows.revisionStored()) {
                node.setRevision(nextRevision);
                node.setLastChangedBy(actor);
                node.setLastChangedAt(now);
            } else {
                objectManager.bumpRevision(node);
            }
            if (rows.deferOwnerStamp()) {
                stampOwnedObjectAuthorIfAuthenticated(node, canonicalPath);
            }
            for (Map.Entry<String, DataRecord> entry : normalized.entrySet()) {
                if (!rows.storedNames().contains(entry.getKey())) {
                    continue;
                }
                Variable live = node.getVariable(entry.getKey()).orElseThrow();
                DataRecord stored = live.value().orElse(null);
                if (!"owner".equals(entry.getKey())) {
                    objectManager.recordAudit(
                            canonicalPath,
                            "SET_VARIABLE_VALUE",
                            entry.getKey(),
                            revisionBefore,
                            node.revision(),
                            mapper.auditDiff(before.get(entry.getKey()), stored)
                    );
                }
                objectManager.publishConfigChange(
                        ObjectChangeEvent.variableUpdated(
                                canonicalPath,
                                entry.getKey(),
                                false,
                                true,
                                null,
                                stored,
                                live.includePreviousValueInEvent() ? before.get(entry.getKey()) : null
                        ),
                        node
                );
            }
        } catch (RuntimeException ex) {
            previousVariables.values().forEach(node::addVariable);
            node.setRevision(revisionBefore);
            node.setLastChangedBy(changedByBefore);
            node.setLastChangedAt(changedAtBefore);
            rows.restore().run();
            throw ex;
        }
    }

    /**
     * Same pre-write checks as {@link #setVariableValue} for one already-normalized schedule field.
     * Workflow slug and status stay on the single-variable path so this write cannot skip that index.
     */
    private void guardPreparedVariable(PlatformObject node, String canonicalPath, String name, DataRecord value) {
        assertUserVariable(name);
        if (WorkflowService.guardsExternalVariableWrite(node, name)) {
            throw new IllegalArgumentException("Prepared write cannot change " + name);
        }
        boolean runtimeOnly = OWNED_RUNTIME_VARIABLES.contains(name);
        guardOwnedObjectVariableEdit(node, canonicalPath, name, runtimeOnly);
        rejectNonPositiveRefreshInterval(node, name, value);
        rejectNonPositiveCycleInterval(node, name, value);
        WorkflowStoredJson.rejectUnreadable(node, name, value);
        rejectInvalidWorkflowCron(node, name, value);
        rejectInvalidWorkflowRuntimeFields(node, name, value);
        rejectInvalidProcessProgramExpression(node, name, value);
        rejectMissingProcessProgramTarget(node, name, value);
        rejectInvalidReportQuery(node, name, value);
        rejectNonPositiveReportMaxRows(node, name, value);
    }

    @Transactional
    public Variable upsertSystemVariable(
            String path,
            String name,
            DataSchema schema,
            DataRecord value
    ) {
        PlatformObject node = objectManager.tree().require(path);
        String canonicalPath = canonicalPathOf(node, path);
        Variable[] written = new Variable[1];
        runWithWriteLocks(canonicalPath, node, name, () ->
                written[0] = upsertSystemVariableUnderLock(canonicalPath, name, schema, value));
        return written[0];
    }

    private Variable upsertSystemVariableUnderLock(
            String canonicalPath,
            String name,
            DataSchema schema,
            DataRecord value
    ) {
        PlatformObject node = objectManager.tree().require(canonicalPath);
        if (node.getVariable(name).isPresent()) {
            return setSystemVariableValue(canonicalPath, name, value);
        }
        Optional<ObjectVariableEntity> persisted = variableRepository.findByObjectPathAndName(canonicalPath, name);
        if (persisted.isPresent()) {
            ObjectVariableEntity entity = persisted.get();
            node.addVariable(mapper.toVariable(entity));
            return setSystemVariableValue(canonicalPath, name, value);
        }
        DataRecord normalized = normalizeExternalValue(node, name, value);
        Variable created = new Variable(name, schema, false, false, normalized);
        node.addVariable(created);
        // Do not catch DataIntegrityViolationException here: after a failed IDENTITY insert
        // Hibernate marks the session unusable; continuing poisons ApplicationReady bootstrap.
        objectManager.persistVariable(canonicalPath, created);
        objectManager.publish(ObjectChangeEvent.variableUpdated(canonicalPath, name));
        return created;
    }

    boolean canRestoreRoles(List<String> readRoles, List<String> writeRoles) {
        try {
            validateNewInvokeRoles(readRoles, List.of());
            validateNewInvokeRoles(writeRoles, List.of());
            return true;
        } catch (IllegalArgumentException unavailableRole) {
            return false;
        }
    }

    private void validateNewInvokeRoles(List<String> incoming, List<String> stored) {
        com.ispf.server.security.PlatformRoleService roles = platformRoleService != null
                ? platformRoleService.getIfAvailable()
                : null;
        if (roles == null) {
            return;
        }
        roles.validateOptionalRoleNames(com.ispf.server.security.PlatformRoleService.rolesNotAlreadyStored(incoming, stored));
    }

    private static String canonicalPathOf(PlatformObject node, String fallback) {
        return node != null && node.path() != null ? node.path() : fallback;
    }

    /** Import must leave platform-owned schemas and access flags under platform control. */
    public static boolean isPlatformDefined(PlatformObject node, String name, BlueprintRegistry registry) {
        return name.startsWith("@") || SCHEMA_LOCKED.contains(name)
                || CatalogSchemaVariables.isIntrinsicSchemaVariable(node, name, registry);
    }

    private void assertSchemaEditable(PlatformObject node, String name) {
        if (isPlatformDefined(node, name, blueprintRegistry)) {
            throw new IllegalArgumentException("Cannot change schema of system variable: " + name);
        }
    }

    private static DataSchema normalizeSchema(String variableName, DataSchema schema) {
        if (schema.fields().isEmpty()) {
            throw new IllegalArgumentException("Variable schema requires at least one field");
        }
        for (FieldDefinition field : schema.fields()) {
            if (field.name().isBlank()) {
                throw new IllegalArgumentException("Schema field name is required");
            }
        }
        if (variableName.equals(schema.name())) {
            return schema;
        }
        return new DataSchema(variableName, schema.fields());
    }

    /**
     * Keeps cell values whose field name and type still match. Other cells become empty.
     * Historian samples are left as stored.
     */
    static DataRecord alignRecord(DataRecord current, DataSchema previous, DataSchema next) {
        if (current == null || current.rows().isEmpty()) {
            return DataRecord.empty(next);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> row : current.rows()) {
            Map<String, Object> aligned = new LinkedHashMap<>();
            for (FieldDefinition field : next.fields()) {
                FieldDefinition old = previous == null ? null : previous.field(field.name()).orElse(null);
                if (sameShape(old, field) && row.containsKey(field.name())) {
                    aligned.put(field.name(), row.get(field.name()));
                }
            }
            rows.add(aligned);
        }
        return new DataRecord(next, rows);
    }

    private static boolean sameShape(FieldDefinition previous, FieldDefinition next) {
        if (previous == null || previous.type() != next.type()) {
            return false;
        }
        if (next.type() == FieldType.RECORD || next.type() == FieldType.RECORD_LIST) {
            DataSchema previousNested = previous.nestedSchema();
            DataSchema nextNested = next.nestedSchema();
            if (previousNested == null || nextNested == null) {
                return previousNested == nextNested;
            }
            return previousNested.isCompatibleWith(nextNested);
        }
        return true;
    }

    private static void rejectInvalidWorkflowCron(PlatformObject node, String name, DataRecord value) {
        if (node.type() != ObjectType.WORKFLOW || !"cronExpression".equals(name) || value == null || value.rowCount() == 0) {
            return;
        }
        Object raw = value.firstRow().get("value");
        if (!(raw instanceof String text)) {
            return;
        }
        WorkflowCronDue.requireValid(text);
    }

    private static void rejectInvalidWorkflowRuntimeFields(PlatformObject node, String name, DataRecord value) {
        if (node.type() != ObjectType.WORKFLOW || value == null || value.rowCount() == 0) {
            return;
        }
        if (!"instanceState".equals(name) && !"lastRunAt".equals(name)) {
            return;
        }
        Object raw = value.firstRow().get("value");
        if (!(raw instanceof String text)) {
            return;
        }
        WorkflowRuntimeFields.requireReadable(name, text);
    }

    private static void rejectInvalidReportQuery(PlatformObject node, String name, DataRecord value) {
        if (node.type() != ObjectType.REPORT
                || !"query".equals(name)
                || value == null
                || value.rowCount() == 0) {
            return;
        }
        Object raw = value.firstRow().get("value");
        if (!(raw instanceof String text) || text.isBlank()) {
            return;
        }
        ReportService.requireSelectQuery(text.trim());
    }

    /**
     * Rule checks for a direct write on an alert: timing ({@code delaySeconds},
     * {@code pollIntervalMs}, {@code deactivateDelaySeconds}, {@code rateLimitSeconds}),
     * {@code conditionExpr}, {@code deactivateExpr}, {@code triggerMessage},
     * {@code targetObjectPath}, {@code watchVariable} or {@code anomalyModelId}. Rule create,
     * update, and legacy restore write these fields themselves after their own checks and must not
     * pass through this method. {@code rateLimitSeconds} uses the same rule as rule save: a negative
     * integer is rejected, zero stays allowed, and a value that is not an integer is rejected.
     * {@code watchVariable} uses the same lookup as rule save: a blank name is rejected, a
     * non-string is rejected, and a name must exist on the target object. {@code anomalyModelId}
     * uses the same lookup as rule save: a non-string is rejected, a blank id stays only when the
     * stored condition is a safe boolean expression, and a non-blank id must be the loaded model.
     */
    public void validateExternalAlertVariable(PlatformObject node, String name, DataRecord value) {
        AlertRuleService.validateExternalTiming(node, name, value);
        if (node == null
                || node.type() != ObjectType.ALERT
                || value == null
                || value.rowCount() == 0
                || (!"conditionExpr".equals(name)
                && !"deactivateExpr".equals(name)
                && !"triggerMessage".equals(name)
                && !"targetObjectPath".equals(name)
                && !"watchVariable".equals(name)
                && !"rateLimitSeconds".equals(name)
                && !"anomalyModelId".equals(name))) {
            return;
        }
        Object raw = value.firstRow().get("value");
        if ("rateLimitSeconds".equals(name)) {
            Integer rateLimit = readAlertTiming(raw);
            if (raw != null && rateLimit == null) {
                throw new IllegalArgumentException("rateLimitSeconds must be an integer");
            }
            if (rateLimit != null && rateLimit < 0) {
                throw new IllegalArgumentException("rateLimitSeconds must not be negative");
            }
            return;
        }
        if ("targetObjectPath".equals(name)) {
            if (!(raw instanceof String path)) {
                throw new IllegalArgumentException("targetObjectPath must be a string");
            }
            objectManager.require(path);
            return;
        }
        if ("watchVariable".equals(name)) {
            if (raw == null || (raw instanceof String blank && blank.isBlank())) {
                throw new IllegalArgumentException("watchVariable is required");
            }
            if (!(raw instanceof String text)) {
                throw new IllegalArgumentException("watchVariable must be a string");
            }
            PlatformObject target = objectManager.require(alertTargetPath(node));
            if (target.getVariable(text).isEmpty()) {
                throw new IllegalArgumentException("Unknown watchVariable: " + text);
            }
            return;
        }
        if ("anomalyModelId".equals(name)) {
            if (!(raw instanceof String text)) {
                throw new IllegalArgumentException("anomalyModelId must be a string");
            }
            if (text.isBlank()) {
                requireStoredConditionWhenModelCleared(node);
                return;
            }
            if (anomalyAlertRuleEvaluator == null) {
                throw new IllegalStateException("Alert anomaly checks are not configured");
            }
            anomalyAlertRuleEvaluator.requireKnownModel(text);
            return;
        }
        if (!(raw instanceof String text)) {
            return;
        }
        if ("triggerMessage".equals(name)) {
            if (text.isBlank()) {
                return;
            }
            if (expressionEngine == null) {
                throw new IllegalStateException("Alert condition checks are not configured");
            }
            try {
                expressionEngine.validateCelCompile(text);
            } catch (ExpressionException ex) {
                throw new IllegalArgumentException("triggerMessage: " + ex.getMessage(), ex);
            }
            return;
        }
        if ("deactivateExpr".equals(name)) {
            if (text.isBlank()) {
                return;
            }
            requireAlertEngines();
            expressionEngine.requireBooleanAlertDeactivate(text);
            formalVerificationService.requireSafeConditionForApply(text);
            return;
        }
        if (hasAnomalyModel(node)) {
            return;
        }
        if (text.isBlank()) {
            throw new IllegalArgumentException("conditionExpr is required when anomalyModelId is empty");
        }
        requireAlertEngines();
        expressionEngine.requireBooleanAlertCondition(text);
        formalVerificationService.requireSafeConditionForApply(text);
    }

    private void requireStoredConditionWhenModelCleared(PlatformObject node) {
        Object stored = node.getVariable("conditionExpr")
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .orElse(null);
        if (!(stored instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException("conditionExpr is required when anomalyModelId is empty");
        }
        requireAlertEngines();
        expressionEngine.requireBooleanAlertCondition(text);
        formalVerificationService.requireSafeConditionForApply(text);
    }

    private static Integer readAlertTiming(Object raw) {
        if (raw instanceof Integer number) {
            return number;
        }
        if (raw instanceof Long number && number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE) {
            return number.intValue();
        }
        if (raw instanceof String text && !text.isBlank()) {
            try {
                return Integer.valueOf(text.trim());
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        return null;
    }

    private static String alertTargetPath(PlatformObject node) {
        return node.getVariable("targetObjectPath")
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString)
                .orElse("");
    }

    private void requireAlertEngines() {
        if (expressionEngine == null || formalVerificationService == null) {
            throw new IllegalStateException("Alert condition checks are not configured");
        }
    }

    private static boolean hasAnomalyModel(PlatformObject node) {
        Optional<Variable> variable = node.getVariable("anomalyModelId");
        if (variable == null || variable.isEmpty()) {
            return false;
        }
        return variable.flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString)
                .filter(text -> !text.isBlank())
                .isPresent();
    }

    private static void rejectNonPositiveReportMaxRows(PlatformObject node, String name, DataRecord value) {
        if (node.type() != ObjectType.REPORT
                || !"maxRows".equals(name)
                || value == null
                || value.rowCount() == 0) {
            return;
        }
        Object raw = value.firstRow().get("value");
        Integer maxRows = parseReportInteger(raw);
        if (maxRows == null) {
            return;
        }
        ReportService.requirePositiveMaxRows(maxRows);
    }

    /** Same shape as {@code ReportService.readInteger}: numbers and decimal strings. */
    private static Integer parseReportInteger(Object raw) {
        if (raw instanceof Number number) {
            long value = number.longValue();
            if (value > Integer.MAX_VALUE || value < Integer.MIN_VALUE) {
                throw new IllegalArgumentException("Report maxRows must be at least 1");
            }
            return (int) value;
        }
        if (raw instanceof CharSequence text) {
            String trimmed = text.toString().trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            try {
                return Integer.parseInt(trimmed);
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("Report maxRows must be at least 1", ex);
            }
        }
        return null;
    }

    private static void rejectInvalidProcessProgramExpression(PlatformObject node, String name, DataRecord value) {
        if (node.type() != ObjectType.PROCESS_PROGRAM
                || (!"controlExpression".equals(name) && !"interlockExpression".equals(name))
                || value == null
                || value.rowCount() == 0) {
            return;
        }
        Object raw = value.firstRow().get("value");
        if (!(raw instanceof String text) || text.isBlank()) {
            return;
        }
        try {
            BindingExpressionValidator.validateOrThrow(text);
        } catch (ExpressionException ex) {
            throw new IllegalArgumentException(name + ": " + ex.getMessage(), ex);
        }
    }

    private static void rejectNonPositiveRefreshInterval(PlatformObject node, String name, DataRecord value) {
        ObjectType type = node.type();
        if ((type != ObjectType.DASHBOARD && type != ObjectType.MIMIC && type != ObjectType.REPORT)
                || !"refreshIntervalMs".equals(name)
                || value == null
                || value.rowCount() == 0) {
            return;
        }
        Object raw = value.firstRow().get("value");
        Long interval = parsePositiveIntervalMs(raw);
        if (interval == null) {
            return;
        }
        if (interval <= 0 || interval > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("refreshIntervalMs must be positive");
        }
    }

    private static Long parsePositiveIntervalMs(Object raw) {
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw instanceof CharSequence text) {
            String trimmed = text.toString().trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            try {
                return Long.parseLong(trimmed);
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("refreshIntervalMs must be positive", ex);
            }
        }
        return null;
    }

    private static void rejectNonPositiveCycleInterval(PlatformObject node, String name, DataRecord value) {
        if (node.type() != ObjectType.PROCESS_PROGRAM
                || !"cycleIntervalMs".equals(name)
                || value == null
                || value.rowCount() == 0) {
            return;
        }
        Object raw = value.firstRow().get("value");
        if (!(raw instanceof Number number)) {
            return;
        }
        if (number.longValue() <= 0) {
            throw new IllegalArgumentException("cycleIntervalMs must be positive");
        }
    }

    private void rejectMissingProcessProgramTarget(PlatformObject node, String name, DataRecord value) {
        if (node.type() != ObjectType.PROCESS_PROGRAM || !"targetObjectPath".equals(name)) {
            return;
        }
        if (value == null || value.rowCount() == 0) {
            return;
        }
        Object raw = value.firstRow().get("value");
        if (raw == null) {
            return;
        }
        if (!(raw instanceof String text)) {
            throw new IllegalArgumentException("targetObjectPath must be a string");
        }
        if (text.isBlank()) {
            return;
        }
        String requested = text.trim();
        if (objectManager.tree().findByPath(requested).isEmpty()) {
            throw new IllegalArgumentException("Unknown object: " + requested);
        }
        // Do not re-check stored outputVariable against the new target: the console saves
        // targetObjectPath and outputVariable in separate PUTs, so a paired retarget would 400.
    }

    private void guardOwnedObjectVariableEdit(
            PlatformObject node,
            String canonicalPath,
            String variableName,
            boolean runtimeOnly
    ) {
        if (node.type() == null || !OWNED_AUTOMATION_TYPES.contains(node.type())) {
            return;
        }
        AuthorPrincipalResolver resolver = authorPrincipalResolverProvider != null
                ? authorPrincipalResolverProvider.getIfAvailable()
                : null;
        if (resolver == null) {
            return;
        }
        Authentication caller = resolver.currentAuthentication();
        if (!resolver.isCallerAuthEnforced(caller) || !resolver.isAuthenticated(caller)) {
            return;
        }
        if ("owner".equals(variableName) && !IspfRoles.isGlobalAdmin(caller)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Non-admin cannot modify owner on " + canonicalPath
            );
        }
        if (runtimeOnly) {
            return;
        }
        String existingOwner = node.getVariable("owner")
                .flatMap(Variable::value)
                .map(r -> r.firstRow().get("value"))
                .map(Object::toString)
                .filter(v -> !v.isBlank())
                .orElse(null);
        resolver.requireCanModifyOwned(existingOwner, node.type().name().toLowerCase(java.util.Locale.ROOT), canonicalPath);
    }

    private DataRecord ownerStampRecord(PlatformObject node) {
        if (node.type() == null || !OWNED_AUTOMATION_TYPES.contains(node.type())) {
            return null;
        }
        AuthorPrincipalResolver resolver = authorPrincipalResolverProvider != null
                ? authorPrincipalResolverProvider.getIfAvailable()
                : null;
        if (resolver == null) {
            return null;
        }
        String callerName = resolver.currentAuthorName();
        if (callerName == null || callerName.isBlank()) {
            return null;
        }
        Variable ownerVar = node.getVariable("owner").orElse(null);
        if (ownerVar == null) {
            return null;
        }
        DataSchema ownerSchema = ownerVar.schema() != null
                ? ownerVar.schema()
                : DataSchema.builder("stringValue").field("value", FieldType.STRING).build();
        return DataRecord.single(ownerSchema, Map.of("value", callerName));
    }

    private void stampOwnedObjectAuthorIfAuthenticated(PlatformObject node, String canonicalPath) {
        DataRecord ownerRecord = ownerStampRecord(node);
        if (ownerRecord == null) {
            return;
        }
        objectManager.setSystemVariableValue(canonicalPath, "owner", ownerRecord);
    }

    private PreparedRows writePreparedRows(
            String path,
            List<Variable> variables,
            long revision,
            String actor,
            Instant changedAt
    ) {
        List<Variable> storing = new ArrayList<>();
        List<ObjectVariableEntity> managed = new ArrayList<>();
        List<VariableRowSnapshot> before = new ArrayList<>();
        boolean deferOwner = false;
        for (Variable variable : variables) {
            Optional<ObjectVariableEntity> found = variableRepository.findByObjectPathAndName(path, variable.name());
            if (found == null || found.isEmpty()) {
                if ("owner".equals(variable.name())) {
                    deferOwner = true;
                    continue;
                }
                throw new IllegalStateException("Variable is not stored: " + path + " " + variable.name());
            }
            ObjectVariableEntity entity = found.get();
            managed.add(entity);
            before.add(VariableRowSnapshot.capture(entity));
            storing.add(variable);
        }
        for (int i = 0; i < managed.size(); i++) {
            mapper.copyVariableFields(managed.get(i), path, storing.get(i));
        }
        ObjectNodeEntity nodeEntity = null;
        NodeRowSnapshot nodeBefore = null;
        if (nodeRepository != null) {
            Optional<ObjectNodeEntity> nodeFound = nodeRepository.findByPath(path);
            nodeEntity = nodeFound == null ? null : nodeFound.orElse(null);
            if (nodeEntity != null) {
                nodeBefore = NodeRowSnapshot.capture(nodeEntity);
                nodeEntity.setRevision(revision);
                nodeEntity.setLastChangedBy(actor);
                nodeEntity.setLastChangedAt(changedAt);
            }
        }
        ObjectNodeEntity nodeRow = nodeEntity;
        NodeRowSnapshot nodeSnapshot = nodeBefore;
        try {
            if (!managed.isEmpty()) {
                variableRepository.saveAll(managed);
            }
            if (nodeRow != null) {
                nodeRepository.save(nodeRow);
            }
            // save() queues SQL. Flush now so a constraint or connection failure is thrown
            // before the live node is updated. One flush covers the shared persistence context.
            variableRepository.flush();
        } catch (RuntimeException ex) {
            for (int i = 0; i < managed.size(); i++) {
                before.get(i).restore(managed.get(i));
            }
            if (nodeRow != null && nodeSnapshot != null) {
                nodeSnapshot.restore(nodeRow);
            }
            throw ex;
        }
        LinkedHashSet<String> storedNames = new LinkedHashSet<>();
        for (Variable variable : storing) {
            storedNames.add(variable.name());
        }
        List<ObjectVariableEntity> rows = List.copyOf(managed);
        List<VariableRowSnapshot> snapshots = List.copyOf(before);
        return new PreparedRows(
                () -> {
                    for (int i = 0; i < rows.size(); i++) {
                        snapshots.get(i).restore(rows.get(i));
                    }
                    if (nodeRow != null && nodeSnapshot != null) {
                        nodeSnapshot.restore(nodeRow);
                    }
                },
                nodeRow != null,
                deferOwner,
                storedNames
        );
    }

    /**
     * Both schedule action fields, in sorted order, so a write of either field waits for the other.
     * {@code owner} is last when the pair write stamps it, matching a single-field write that stamps
     * {@code owner} only after it already holds the action locks.
     */
    void runWithScheduleActionLocks(String path, Runnable body) {
        withVariableLocks(path, scheduleActionLockNames(false), body);
    }

    void runWithWriteLocks(String path, PlatformObject node, String name, Runnable body) {
        withVariableLocks(path, lockNames(node, name), body);
    }

    private static List<String> scheduleActionLockNames(boolean includeOwner) {
        List<String> names = new ArrayList<>(SCHEDULE_ACTION_PAIR);
        if (includeOwner) {
            names.add("owner");
        }
        return names;
    }

    private static List<String> lockNames(PlatformObject node, String name) {
        if (node != null && node.type() == ObjectType.SCHEDULE && SCHEDULE_ACTION_PAIR.contains(name)) {
            return scheduleActionLockNames(false);
        }
        return List.of(name);
    }

    private void withVariableLocks(String path, List<String> names, Runnable body) {
        List<String> ordered = new ArrayList<>(new LinkedHashSet<>(names));
        ordered.sort(String::compareTo);
        runLocked(path, ordered, 0, body);
    }

    private void runLocked(String path, List<String> names, int index, Runnable body) {
        if (index >= names.size()) {
            body.run();
            return;
        }
        Object lock = objectManager.lockForVariable(path, names.get(index));
        synchronized (lock) {
            runLocked(path, names, index + 1, body);
        }
    }

    private static Variable snapshotVariable(Variable live) {
        return live.withDefinition(
                live.readable(),
                live.writable(),
                live.historyEnabled(),
                live.historyRetentionDays().orElse(null),
                live.historySampleMode(),
                live.includePreviousValueInEvent(),
                live.storageMode(),
                live.telemetryPublishModeOverride().orElse(null),
                live.readRoles(),
                live.writeRoles()
        );
    }

    private static Variable detachedWithValue(Variable live, DataRecord value) {
        Variable copy = snapshotVariable(live);
        if (copy.writable()) {
            copy.setValue(value);
        } else {
            copy.setComputedValue(value);
        }
        return copy;
    }

    private static void applyDetached(PlatformObject node, Variable copy) {
        Variable live = node.getVariable(copy.name()).orElseThrow();
        DataRecord stored = copy.value().orElse(null);
        if (live.writable()) {
            live.setValue(stored);
        } else {
            live.setComputedValue(stored);
        }
    }

    private record PreparedRows(
            Runnable restore,
            boolean revisionStored,
            boolean deferOwnerStamp,
            Set<String> storedNames
    ) {
    }

    private static final class VariableRowSnapshot {
        private final String objectPath;
        private final String name;
        private final String schemaJson;
        private final String valueJson;
        private final boolean readable;
        private final boolean writable;
        private final Instant updatedAt;
        private final boolean historyEnabled;
        private final Integer historyRetentionDays;
        private final String telemetryPublishMode;
        private final String historySampleMode;
        private final boolean includePreviousValueInEvent;
        private final String storageMode;
        private final String readRolesJson;
        private final String writeRolesJson;

        private VariableRowSnapshot(
                String objectPath,
                String name,
                String schemaJson,
                String valueJson,
                boolean readable,
                boolean writable,
                Instant updatedAt,
                boolean historyEnabled,
                Integer historyRetentionDays,
                String telemetryPublishMode,
                String historySampleMode,
                boolean includePreviousValueInEvent,
                String storageMode,
                String readRolesJson,
                String writeRolesJson
        ) {
            this.objectPath = objectPath;
            this.name = name;
            this.schemaJson = schemaJson;
            this.valueJson = valueJson;
            this.readable = readable;
            this.writable = writable;
            this.updatedAt = updatedAt;
            this.historyEnabled = historyEnabled;
            this.historyRetentionDays = historyRetentionDays;
            this.telemetryPublishMode = telemetryPublishMode;
            this.historySampleMode = historySampleMode;
            this.includePreviousValueInEvent = includePreviousValueInEvent;
            this.storageMode = storageMode;
            this.readRolesJson = readRolesJson;
            this.writeRolesJson = writeRolesJson;
        }

        private static VariableRowSnapshot capture(ObjectVariableEntity entity) {
            return new VariableRowSnapshot(
                    entity.getObjectPath(),
                    entity.getName(),
                    entity.getSchemaJson(),
                    entity.getValueJson(),
                    entity.isReadable(),
                    entity.isWritable(),
                    entity.getUpdatedAt(),
                    entity.isHistoryEnabled(),
                    entity.getHistoryRetentionDays(),
                    entity.getTelemetryPublishMode(),
                    entity.getHistorySampleMode(),
                    entity.isIncludePreviousValueInEvent(),
                    entity.getStorageMode(),
                    entity.getReadRolesJson(),
                    entity.getWriteRolesJson()
            );
        }

        private void restore(ObjectVariableEntity entity) {
            entity.setObjectPath(objectPath);
            entity.setName(name);
            entity.setSchemaJson(schemaJson);
            entity.setValueJson(valueJson);
            entity.setReadable(readable);
            entity.setWritable(writable);
            entity.setUpdatedAt(updatedAt);
            entity.setHistoryEnabled(historyEnabled);
            entity.setHistoryRetentionDays(historyRetentionDays);
            entity.setTelemetryPublishMode(telemetryPublishMode);
            entity.setHistorySampleMode(historySampleMode);
            entity.setIncludePreviousValueInEvent(includePreviousValueInEvent);
            entity.setStorageMode(storageMode);
            entity.setReadRolesJson(readRolesJson);
            entity.setWriteRolesJson(writeRolesJson);
        }
    }

    private static final class NodeRowSnapshot {
        private final long revision;
        private final String lastChangedBy;
        private final Instant lastChangedAt;

        private NodeRowSnapshot(long revision, String lastChangedBy, Instant lastChangedAt) {
            this.revision = revision;
            this.lastChangedBy = lastChangedBy;
            this.lastChangedAt = lastChangedAt;
        }

        private static NodeRowSnapshot capture(ObjectNodeEntity entity) {
            return new NodeRowSnapshot(entity.getRevision(), entity.getLastChangedBy(), entity.getLastChangedAt());
        }

        private void restore(ObjectNodeEntity entity) {
            entity.setRevision(revision);
            entity.setLastChangedBy(lastChangedBy);
            entity.setLastChangedAt(lastChangedAt);
        }
    }

    private void guardVariableAclEdit(String canonicalPath, Variable variable, boolean checkRead) {
        AuthorPrincipalResolver resolver = authorPrincipalResolverProvider != null
                ? authorPrincipalResolverProvider.getIfAvailable()
                : null;
        if (resolver == null) {
            return;
        }
        Authentication caller = resolver.currentAuthentication();
        if (!resolver.isCallerAuthEnforced(caller) || !resolver.isAuthenticated(caller) || IspfRoles.isGlobalAdmin(caller)) {
            return;
        }
        VariableMemberAccessService memberAccess = variableMemberAccessServiceProvider != null
                ? variableMemberAccessServiceProvider.getIfAvailable()
                : null;
        if (memberAccess != null && !memberAccess.canWrite(variable, canonicalPath, caller)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Cannot modify or delete protected variable: " + variable.name()
            );
        }
        if (checkRead && !variable.readRoles().isEmpty() && memberAccess != null
                && !memberAccess.canRead(canonicalPath, variable.name(), caller)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Cannot modify readRoles of unreadable variable: " + variable.name()
            );
        }
    }

    private static void assertUserVariable(String name) {
        if (BindingStateVariables.isReserved(name)) {
            throw new IllegalArgumentException("Cannot modify reserved variable: " + name);
        }
    }

    private static Map<String, Object> variableSnapshot(Variable variable) {
        Map<String, Object> snapshot = new HashMap<>(variableDefinitionSnapshot(variable));
        snapshot.put("historyEnabled", variable.historyEnabled());
        variable.historyRetentionDays().ifPresent(days -> snapshot.put("historyRetentionDays", days));
        variable.value().ifPresent(value -> snapshot.put("value", value));
        return snapshot;
    }

    private static Map<String, Object> variableDefinitionSnapshot(Variable variable) {
        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("readable", variable.readable());
        snapshot.put("writable", variable.writable());
        if (!variable.readRoles().isEmpty()) {
            snapshot.put("readRoles", variable.readRoles());
        }
        if (!variable.writeRoles().isEmpty()) {
            snapshot.put("writeRoles", variable.writeRoles());
        }
        return snapshot;
    }

    private static Map<String, Object> variableHistorySnapshot(Variable variable) {
        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("historyEnabled", variable.historyEnabled());
        variable.historyRetentionDays().ifPresent(days -> snapshot.put("historyRetentionDays", days));
        snapshot.put("historySampleMode", variable.historySampleMode().name());
        snapshot.put("includePreviousValueInEvent", variable.includePreviousValueInEvent());
        snapshot.put("storageMode", variable.storageMode().name());
        variable.telemetryPublishModeOverride().ifPresent(mode -> snapshot.put("telemetryPublishMode", mode));
        return snapshot;
    }
}
