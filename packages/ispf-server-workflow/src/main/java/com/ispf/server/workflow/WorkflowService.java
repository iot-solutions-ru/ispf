package com.ispf.server.workflow;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.Variable;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.server.spi.WorkflowObjectAccess;
import com.ispf.plugin.workflow.BpmnProcess;
import com.ispf.plugin.workflow.InstanceStatus;
import com.ispf.plugin.workflow.SequenceFlowDefinition;
import com.ispf.plugin.workflow.UserTaskDefinition;
import com.ispf.plugin.workflow.WorkflowActionType;
import com.ispf.plugin.workflow.WorkflowConditionEvaluator;
import com.ispf.plugin.workflow.WorkflowEngine;
import com.ispf.plugin.workflow.WorkflowException;
import com.ispf.plugin.workflow.WorkflowInstance;
import com.ispf.plugin.workflow.WorkflowLifecycleStatus;
import jakarta.annotation.PostConstruct;
import com.ispf.server.spi.AuthorInvocationScope;
import com.ispf.server.spi.WorkflowConditionCheck;
import com.ispf.server.spi.WorkflowMetrics;
import com.ispf.server.spi.WorkflowStartTrigger;
import com.ispf.server.persistence.WorkflowInstanceRepository;
import com.ispf.server.persistence.entity.WorkflowDeadLetterEntity;
import com.ispf.server.persistence.entity.WorkflowInstanceEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class WorkflowService {

    private static final Logger log = LoggerFactory.getLogger(WorkflowService.class);

    private static final DataSchema STRING_VALUE = WorkflowTaskExecutor.STRING_VALUE;
    private static final ThreadLocal<Boolean> FORCE_WORKFLOW_AUTHOR = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private final WorkflowObjectAccess objects;
    private final WorkflowEngine workflowEngine;
    private final ObjectMapper objectMapper;
    private final WorkflowInstanceStore instanceStore;
    private final WorkflowConditionFactory conditionFactory;
    private final WorkflowTaskExecutor taskExecutor;
    private final WorkflowInstanceStatePublisher statePublisher;
    private final WorkflowInstanceRepository instanceRepository;
    private final WorkflowEventTriggerIndex eventTriggerIndex;
    private final WorkflowMetrics automationMetricsRecorder;
    private final WorkflowTriggerIndexRefresh triggerIndexRefresh;
    private final ObjectProvider<WorkflowService> self;
    private final WorkflowDeadLetterService deadLetterService;
    private final WorkflowWebhookIndex webhookIndex;
    private final WorkflowRetryService retryService;
    private final WorkflowConditionCheck formalVerificationService;
    private final WorkflowInstanceControl instanceControl;
    private ObjectProvider<AuthorInvocationScope> authorScope;

    public WorkflowService(
            WorkflowObjectAccess objects,
            WorkflowEngine workflowEngine,
            ObjectMapper objectMapper,
            WorkflowInstanceStore instanceStore,
            WorkflowConditionFactory conditionFactory,
            WorkflowTaskExecutor taskExecutor,
            WorkflowInstanceStatePublisher statePublisher,
            WorkflowInstanceRepository instanceRepository,
            WorkflowEventTriggerIndex eventTriggerIndex,
            WorkflowMetrics automationMetricsRecorder,
            WorkflowTriggerIndexRefresh triggerIndexRefresh,
            ObjectProvider<WorkflowService> self,
            WorkflowDeadLetterService deadLetterService,
            WorkflowWebhookIndex webhookIndex,
            WorkflowRetryService retryService,
            WorkflowConditionCheck formalVerificationService
    ) {
        this.objects = objects;
        this.workflowEngine = workflowEngine;
        this.objectMapper = objectMapper;
        this.instanceStore = instanceStore;
        this.conditionFactory = conditionFactory;
        this.taskExecutor = taskExecutor;
        this.statePublisher = statePublisher;
        this.instanceRepository = instanceRepository;
        this.eventTriggerIndex = eventTriggerIndex;
        this.automationMetricsRecorder = automationMetricsRecorder;
        this.triggerIndexRefresh = triggerIndexRefresh;
        this.self = self;
        this.deadLetterService = deadLetterService;
        this.webhookIndex = webhookIndex;
        this.retryService = retryService;
        this.formalVerificationService = formalVerificationService;
        this.instanceControl = new WorkflowInstanceControl(
                this,
                objects,
                workflowEngine,
                instanceStore,
                taskExecutor,
                conditionFactory,
                instanceRepository
        );
    }

    @Autowired(required = false)
    void setAuthorScope(ObjectProvider<AuthorInvocationScope> authorScope) {
        this.authorScope = authorScope;
    }

    @PostConstruct
    void wireCallActivityExecutor() {
        workflowEngine.setCallActivityExecutor(taskExecutor::executeCallActivity);
    }

    @Transactional
    public void ensureWorkflowStructure(String path) {
        PlatformObject node = objects.require(path);
        if (node.type() != ObjectType.WORKFLOW) {
            throw new IllegalArgumentException("Not a workflow object: " + path);
        }
        String canonical = node.path() != null ? node.path() : path;
        objects.ensureWorkflowStructure(canonical);
        stampInitialOwnerIfAuthenticated(canonical);
    }

    public WorkflowView getWorkflow(String path) {
        PlatformObject node = objects.require(path);
        if (node.type() != ObjectType.WORKFLOW) {
            throw new IllegalArgumentException("Not a workflow object: " + path);
        }
        String canonical = node.path() != null ? node.path() : path;
        return new WorkflowView(
                canonical,
                readString(node, "title").orElse(node.displayName()),
                readLifecycleStatus(node),
                readString(node, "bpmnXml").orElse(""),
                readString(node, "triggerJson").orElse("{}"),
                readString(node, "operatorAppId").orElse(null),
                readString(node, "instanceState").orElse("{}"),
                readString(node, "lastRunAt").orElse(null),
                readString(node, "inputSchemaJson").orElse("{}"),
                readString(node, "outputSchemaJson").orElse("{}"),
                readString(node, "toolDescription").orElse(""),
                readString(node, "sideEffectClass").orElse("WRITE"),
                readString(node, "webhookSlug").orElse(""),
                readString(node, "cronExpression").orElse("")
        );
    }

    public String resolveOperatorAppIdForPath(String workflowPath) {
        if (workflowPath == null || workflowPath.isBlank()) {
            return null;
        }
        try {
            PlatformObject node = objects.require(workflowPath);
            return readString(node, "operatorAppId").orElse(null);
        } catch (Exception ignored) {
            return null;
        }
    }

    @Transactional
    public WorkflowView saveBpmn(String path, String bpmnXml) throws WorkflowException {
        PlatformObject node = objects.require(path);
        String canonical = node.path() != null ? node.path() : path;
        guardAndStampOwner(canonical, node);
        BpmnProcess process = workflowEngine.parse(bpmnXml);
        verifySequenceFlowConditions(process);
        objects.setVariableValue(
                canonical,
                "bpmnXml",
                DataRecord.single(STRING_VALUE, Map.of("value", bpmnXml))
        );
        return getWorkflow(canonical);
    }

    @Transactional
    public WorkflowView updateStatus(String path, WorkflowLifecycleStatus status) {
        PlatformObject node = objects.require(path);
        String canonical = node.path() != null ? node.path() : path;
        guardAndStampOwner(canonical, node);
        if (status == WorkflowLifecycleStatus.ACTIVE) {
            String bpmnXml = readString(node, "bpmnXml").orElse("");
            if (!bpmnXml.isBlank()) {
                try {
                    verifySequenceFlowConditions(workflowEngine.parse(bpmnXml));
                } catch (WorkflowException ex) {
                    throw new IllegalArgumentException("Cannot activate workflow with invalid BPMN: " + ex.getMessage(), ex);
                }
            }
            WorkflowEventTriggerIndex.parseTrigger(
                    canonical,
                    readString(node, "triggerJson").orElse("{}"),
                    objectMapper
            );
        }
        webhookIndex.guardedWrite(
                canonical,
                () -> status == WorkflowLifecycleStatus.ACTIVE
                        ? readString(objects.require(canonical), "webhookSlug").orElse("")
                        : "",
                () -> objects.setVariableValue(
                        canonical,
                        "status",
                        DataRecord.single(STRING_VALUE, Map.of("value", status.name()))
                )
        );
        triggerIndexRefresh.scheduleFullRebuild();
        return getWorkflow(canonical);
    }

    private void verifySequenceFlowConditions(BpmnProcess process) {
        for (SequenceFlowDefinition flow : process.sequenceFlows()) {
            String condition = flow.conditionExpression();
            if (condition == null || condition.isBlank()) {
                continue;
            }
            try {
                formalVerificationService.requireSafeCondition(condition.trim());
            } catch (RuntimeException ex) {
                throw new IllegalArgumentException(
                        "Formal verification rejected sequence flow '"
                                + flow.id()
                                + "' condition: "
                                + ex.getMessage(),
                        ex
                );
            }
        }
    }

    @Transactional
    public WorkflowView updateOperatorAppId(String path, String operatorAppId) {
        PlatformObject node = objects.require(path);
        String canonical = node.path() != null ? node.path() : path;
        guardAndStampOwner(canonical, node);
        String normalized = operatorAppId != null ? operatorAppId.trim() : "";
        objects.setVariableValue(
                canonical,
                "operatorAppId",
                DataRecord.single(STRING_VALUE, Map.of("value", normalized))
        );
        return getWorkflow(canonical);
    }

    /**
     * Apply ADR-0049 tool-contract fields from an application bundle (null/blank = leave unchanged).
     */
    @Transactional
    public void applyExcellenceContract(
            String path,
            String title,
            String inputSchemaJson,
            String outputSchemaJson,
            String toolDescription,
            String sideEffectClass,
            String webhookSlug
    ) {
        PlatformObject node = objects.require(path);
        String canonical = node.path() != null ? node.path() : path;
        ensureWorkflowStructure(canonical);
        guardAndStampOwner(canonical, node);
        setStringVarIfPresent(canonical, "title", title);
        setStringVarIfPresent(canonical, "inputSchemaJson", inputSchemaJson);
        setStringVarIfPresent(canonical, "outputSchemaJson", outputSchemaJson);
        setStringVarIfPresent(canonical, "toolDescription", toolDescription);
        setStringVarIfPresent(canonical, "sideEffectClass", sideEffectClass);
        if (webhookSlug == null || webhookSlug.isBlank()) {
            return;
        }
        webhookIndex.guardedWrite(
                canonical,
                () -> isActive(objects.require(canonical)) ? webhookSlug.trim() : "",
                () -> setStringVarIfPresent(canonical, "webhookSlug", webhookSlug)
        );
    }

    /**
     * Direct variable write on a workflow ({@code PUT /by-path/variables}). A change of {@code webhookSlug} or
     * {@code status} that would leave an ACTIVE workflow with a slug owned by another workflow is rejected. The
     * other of the two values is re-read under the index lock, so the check and the write are atomic with every
     * other slug or status change; the webhook index follows the write.
     */
    public <T> T applyExternalVariableWrite(PlatformObject node, String name, DataRecord value, java.util.function.Supplier<T> write) {
        if (!guardsExternalVariableWrite(node, name)) {
            return write.get();
        }
        String path = node.path();
        String incoming = value == null || value.rowCount() == 0 || value.firstRow().get("value") == null
                ? ""
                : value.firstRow().get("value").toString().trim();
        java.util.concurrent.atomic.AtomicReference<T> result = new java.util.concurrent.atomic.AtomicReference<>();
        webhookIndex.guardedWrite(
                path,
                () -> {
                    PlatformObject current = objects.require(path);
                    String slug = "webhookSlug".equals(name) ? incoming : readString(current, "webhookSlug").orElse("");
                    String status = "status".equals(name) ? incoming : readString(current, "status").orElse("DRAFT");
                    return "ACTIVE".equalsIgnoreCase(status) ? slug : "";
                },
                () -> result.set(write.get())
        );
        return result.get();
    }

    private static boolean isActive(PlatformObject node) {
        return "ACTIVE".equalsIgnoreCase(readString(node, "status").orElse("DRAFT"));
    }

    /** Whether a direct write of {@code name} on {@code node} must go through {@link #applyExternalVariableWrite}. */
    public static boolean guardsExternalVariableWrite(PlatformObject node, String name) {
        return node != null && node.type() == ObjectType.WORKFLOW
                && ("webhookSlug".equals(name) || "status".equals(name));
    }

    private void setStringVarIfPresent(String path, String variableName, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        objects.setVariableValue(
                path,
                variableName,
                DataRecord.single(STRING_VALUE, Map.of("value", value))
        );
    }

    @Transactional
    public WorkflowView runWorkflow(String path) throws WorkflowException {
        return runWorkflow(path, null, WorkflowStartTrigger.MANUAL);
    }

    @Transactional
    public WorkflowView runWorkflow(String path, String triggerObjectPath) throws WorkflowException {
        return runWorkflow(path, triggerObjectPath, WorkflowStartTrigger.MANUAL);
    }

    @Transactional
    public WorkflowView runWorkflow(
            String path,
            String triggerObjectPath,
            WorkflowStartTrigger trigger
    ) throws WorkflowException {
        return runWorkflow(path, triggerObjectPath, trigger, Map.of());
    }

    @Transactional
    public WorkflowView runWorkflow(
            String path,
            String triggerObjectPath,
            WorkflowStartTrigger trigger,
            Map<String, String> input
    ) throws WorkflowException {
        runWorkflowInstance(path, triggerObjectPath, trigger, input);
        return getWorkflow(path);
    }

    @Transactional
    public WorkflowView runWorkflowAsOwner(
            String path,
            String triggerObjectPath,
            WorkflowStartTrigger trigger,
            Map<String, String> input
    ) throws WorkflowException {
        Boolean previous = FORCE_WORKFLOW_AUTHOR.get();
        FORCE_WORKFLOW_AUTHOR.set(Boolean.TRUE);
        try {
            return runWorkflow(path, triggerObjectPath, trigger, input);
        } finally {
            if (Boolean.TRUE.equals(previous)) {
                FORCE_WORKFLOW_AUTHOR.set(Boolean.TRUE);
            } else {
                FORCE_WORKFLOW_AUTHOR.remove();
            }
        }
    }

    /**
     * Starts a workflow and returns the runtime instance (used by callActivity and tests).
     */
    @Transactional
    public WorkflowInstance runWorkflowInstance(
            String path,
            String triggerObjectPath,
            WorkflowStartTrigger trigger,
            Map<String, String> input
    ) throws WorkflowException {
        automationMetricsRecorder.recordWorkflowStart(trigger);
        PlatformObject node = objects.require(path);
        String canonical = node.path() != null ? node.path() : path;
        boolean forceOwner = Boolean.TRUE.equals(FORCE_WORKFLOW_AUTHOR.get());
        FORCE_WORKFLOW_AUTHOR.remove();
        String owner = readString(node, "owner").orElse(null);
        return callInWorkflowAuthScope(canonical, owner, trigger, forceOwner, () -> {
            String effectiveTriggerPath = triggerObjectPath;
            if (effectiveTriggerPath != null && !effectiveTriggerPath.isBlank()) {
                if (!ObjectTreeTenantContext.current().isUnscoped()) {
                    if (!ObjectTreeTenantContext.isValidPath(effectiveTriggerPath)) {
                        throw new ObjectNotFoundException(effectiveTriggerPath);
                    }
                    String canonicalTrigger = ObjectTreeTenantContext.canonicalizeInputPath(effectiveTriggerPath);
                    if (!ObjectTreeTenantContext.isCanonicalVisible(canonicalTrigger)) {
                        throw new ObjectNotFoundException(effectiveTriggerPath);
                    }
                    effectiveTriggerPath = canonicalTrigger;
                }
            }
            objects.ensureWorkflowStructure(canonical);
            String bpmnXml = readString(node, "bpmnXml").orElseThrow(() ->
                    new WorkflowException("Workflow BPMN is empty: " + canonical));
            try {
                WorkflowToolContract.validateInput(
                        objectMapper,
                        readString(node, "inputSchemaJson").orElse("{}"),
                        input
                );
            } catch (WorkflowToolContract.WorkflowToolContractException e) {
                throw new WorkflowException(e.getMessage(), e);
            }
            BpmnProcess process = workflowEngine.parse(bpmnXml);
            WorkflowInstance instance = workflowEngine.start(canonical, process);
            if (effectiveTriggerPath != null) {
                instance.setVariable("triggerObjectPath", effectiveTriggerPath);
            }
            if (input != null) {
                input.forEach(instance::setVariable);
            }

            WorkflowConditionEvaluator evaluator = conditionFactory.forTriggerObjectPath(effectiveTriggerPath);
            workflowEngine.runToCompletion(
                    instance,
                    process,
                    taskExecutor::executeServiceTask,
                    taskExecutor::executeMessageTask,
                    evaluator
            );
            finishStep(effectiveTriggerPath, instance, process, input);
            return instance;
        });
    }

    @Transactional
    public Map<String, Object> invokeWorkflowTool(String path, Map<String, String> input) throws WorkflowException {
        PlatformObject node = objects.require(path);
        if (node.type() != ObjectType.WORKFLOW) {
            throw new WorkflowException("Not a workflow: " + path);
        }
        String canonical = node.path() != null ? node.path() : path;
        String owner = readString(node, "owner").orElse(null);
        return callInWorkflowAuthScope(canonical, owner, WorkflowStartTrigger.MANUAL, false, () -> {
            objects.ensureWorkflowStructure(canonical);
            if (readLifecycleStatus(node) != WorkflowLifecycleStatus.ACTIVE) {
                throw new WorkflowException("Workflow tool requires ACTIVE status: " + canonical);
            }
            WorkflowView view = runWorkflow(
                    canonical,
                    null,
                    WorkflowStartTrigger.MANUAL,
                    input == null ? Map.of() : input
            );
            Map<String, String> variables = variablesFromInstanceState(
                    objectMapper, canonical, view.instanceState());
            Map<String, String> output = WorkflowToolContract.extractOutput(
                    objectMapper,
                    view.outputSchemaJson(),
                    variables
            );
            Map<String, Object> result = new HashMap<>();
            result.put("status", "OK");
            result.put("workflow", view);
            result.put("output", output);
            result.put("sideEffectClass", view.sideEffectClass());
            return result;
        });
    }

    /**
     * ACTIVE workflows with non-blank {@code toolDescription} are published as MCP tools (ADR-0049).
     */
    @Transactional(readOnly = true)
    public List<PublishedWorkflowTool> listPublishedWorkflowTools() {
        List<PublishedWorkflowTool> tools = new ArrayList<>();
        Set<String> usedNames = new HashSet<>();
        for (PlatformObject node : objects.all()) {
            if (node.type() != ObjectType.WORKFLOW) {
                continue;
            }
            if (readLifecycleStatus(node) != WorkflowLifecycleStatus.ACTIVE) {
                continue;
            }
            String description = readString(node, "toolDescription").orElse("");
            if (description.isBlank()) {
                continue;
            }
            String toolName = mcpToolName(node.path(), usedNames);
            tools.add(new PublishedWorkflowTool(
                    toolName,
                    node.path(),
                    description,
                    readString(node, "inputSchemaJson").orElse("{}")
            ));
        }
        return List.copyOf(tools);
    }

    @Transactional(readOnly = true)
    public Optional<PublishedWorkflowTool> findPublishedWorkflowTool(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return Optional.empty();
        }
        return listPublishedWorkflowTools().stream()
                .filter(tool -> tool.toolName().equals(toolName))
                .findFirst();
    }

    private static String mcpToolName(String path, Set<String> usedNames) {
        String last = path.contains(".") ? path.substring(path.lastIndexOf('.') + 1) : path;
        String base = "wf_" + last.replaceAll("[^a-zA-Z0-9_]", "_").toLowerCase(Locale.ROOT);
        if (base.length() > 48) {
            base = base.substring(0, 48);
        }
        String candidate = base;
        if (!usedNames.add(candidate)) {
            String suffix = "_" + Integer.toHexString(path.hashCode());
            candidate = base.length() + suffix.length() > 64
                    ? base.substring(0, Math.max(1, 64 - suffix.length())) + suffix
                    : base + suffix;
            usedNames.add(candidate);
        }
        return candidate;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listRuns(String path) {
        String lookupPath = resolveVisibleWorkflowPathIfScoped(path);
        return instanceStore.listRuns(lookupPath).stream().map(entity -> {
            Map<String, Object> row = new HashMap<>();
            row.put("instanceId", entity.getId());
            row.put("status", entity.getStatus());
            row.put("currentNodeId", entity.getCurrentNodeId());
            row.put("startedAt", entity.getStartedAt() == null ? null : entity.getStartedAt().toString());
            row.put("completedAt", entity.getCompletedAt() == null ? null : entity.getCompletedAt().toString());
            row.put("assignee", entity.getAssignee());
            return row;
        }).toList();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listSteps(String instanceId) {
        if (!instanceStore.exists(instanceId)) {
            throw new WorkflowInstanceNotFoundException(instanceId);
        }
        if (!ObjectTreeTenantContext.current().isUnscoped()) {
            try {
                String workflowPath = instanceStore.load(instanceId).instance().workflowPath();
                objects.require(workflowPath);
            } catch (WorkflowException | ObjectNotFoundException ex) {
                throw new WorkflowInstanceNotFoundException(instanceId);
            }
        }
        return instanceStore.listSteps(instanceId).stream().map(step -> {
            Map<String, Object> row = new HashMap<>();
            row.put("id", step.getId());
            row.put("seq", step.getSeq());
            row.put("tokenId", step.getTokenId());
            row.put("nodeId", step.getNodeId());
            row.put("nodeType", step.getNodeType());
            row.put("status", step.getStatus());
            row.put("attempt", step.getAttempt());
            row.put("startedAt", step.getStartedAt() == null ? null : step.getStartedAt().toString());
            row.put("endedAt", step.getEndedAt() == null ? null : step.getEndedAt().toString());
            row.put("inputJson", step.getInputJson());
            row.put("outputJson", step.getOutputJson());
            row.put("errorJson", step.getErrorJson());
            return row;
        }).toList();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listDeadLetters(String path, boolean unresolvedOnly) {
        String lookupPath = resolveVisibleWorkflowPathIfScoped(path);
        var rows = unresolvedOnly
                ? deadLetterService.listUnresolvedByPath(lookupPath)
                : deadLetterService.listByPath(lookupPath);
        return rows.stream().map(this::toDeadLetterRow).toList();
    }

    private String resolveVisibleWorkflowPathIfScoped(String path) {
        if (ObjectTreeTenantContext.current().isUnscoped()) {
            return path;
        }
        PlatformObject node = objects.require(path);
        return node.path() != null ? node.path() : path;
    }

    @Transactional(readOnly = true)
    public Optional<String> findWorkflowPathForInstance(String instanceId) {
        if (instanceId == null || instanceId.isBlank() || instanceRepository == null) {
            return Optional.empty();
        }
        return instanceRepository.findById(instanceId).map(WorkflowInstanceEntity::getWorkflowPath);
    }

    @Transactional(readOnly = true)
    public Optional<String> findDeadLetterWorkflowPath(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return deadLetterService.findById(id).map(WorkflowDeadLetterEntity::getWorkflowPath);
    }

    @Transactional
    public Map<String, Object> resolveDeadLetter(String id) {
        WorkflowDeadLetterEntity existing = deadLetterService.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Dead letter not found: " + id));
        if (!ObjectTreeTenantContext.current().isUnscoped()) {
            try {
                objects.require(existing.getWorkflowPath());
            } catch (ObjectNotFoundException ex) {
                throw new IllegalArgumentException("Dead letter not found: " + id);
            }
        }
        return toDeadLetterRow(deadLetterService.resolve(id));
    }

    private Map<String, Object> toDeadLetterRow(WorkflowDeadLetterEntity entity) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", entity.getId());
        row.put("instanceId", entity.getInstanceId());
        row.put("workflowPath", entity.getWorkflowPath());
        row.put("attemptCount", entity.getAttemptCount());
        row.put("lastError", entity.getLastError());
        row.put("payloadJson", entity.getPayloadJson());
        row.put("createdAt", entity.getCreatedAt() == null ? null : entity.getCreatedAt().toString());
        if (entity.getResolvedAt() != null) {
            row.put("resolvedAt", entity.getResolvedAt().toString());
        }
        return row;
    }

    private void handleFailure(String path, WorkflowInstance instance, Map<String, String> input) {
        PlatformObject node = objects.require(path);
        int attempt;
        int maxAttempts;
        int backoffSeconds;
        try {
            attempt = WorkflowTaskExecutor.parseInt(instance.variables().getOrDefault("_retryAttempt", "0"), 0) + 1;
            maxAttempts = WorkflowTaskExecutor.parseInt(readString(node, "retryMaxAttempts").orElse("0"), 0);
            backoffSeconds = Math.max(0, WorkflowTaskExecutor.parseInt(readString(node, "retryBackoffSeconds").orElse("30"), 30));
        } catch (WorkflowException e) {
            String primary = instance.errorMessage() == null ? "" : instance.errorMessage();
            instance.fail(primary.isBlank() ? e.getMessage() : primary + ". " + e.getMessage());
            statePublisher.publish(path, instance);
            return;
        }
        if (maxAttempts > 0 && attempt < maxAttempts) {
            Map<String, String> retryInput = new HashMap<>(input == null ? Map.of() : input);
            retryInput.put("_retryAttempt", String.valueOf(attempt));
            Instant dueAt = Instant.now().plusSeconds(backoffSeconds);
            retryService.schedule(
                    path,
                    instance.instanceId(),
                    attempt,
                    dueAt,
                    retryInput,
                    instance.errorMessage()
            );
            log.info("Scheduled async retry for {} attempt {}/{} due {}", path, attempt + 1, maxAttempts, dueAt);
            return;
        }
        String payload;
        try {
            payload = objectMapper.writeValueAsString(Map.of(
                    "variables", instance.variables(),
                    "input", input == null ? Map.of() : input,
                    "error", instance.errorMessage() == null ? "" : instance.errorMessage(),
                    "retryMaxAttempts", String.valueOf(maxAttempts),
                    "attempt", String.valueOf(attempt)
            ));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize workflow dead letter", e);
        }
        deadLetterService.record(
                instance.instanceId(),
                path,
                attempt,
                instance.errorMessage(),
                payload
        );
        String errorWorkflow = readString(node, "errorWorkflowPath").orElse("");
        if (!errorWorkflow.isBlank() && !errorWorkflow.equals(path)) {
            try {
                self.getObject().runWorkflow(
                        errorWorkflow,
                        path,
                        WorkflowStartTrigger.EVENT,
                        Map.of(
                                "failedWorkflowPath", path,
                                "failedInstanceId", instance.instanceId(),
                                "errorMessage", instance.errorMessage() == null ? "" : instance.errorMessage()
                        )
                );
            } catch (Exception e) {
                recordErrorPathFailure(path, instance, errorWorkflow, e);
            }
        }
    }

    private void recordErrorPathFailure(
            String failedWorkflowPath,
            WorkflowInstance instance,
            String errorWorkflow,
            Exception error
    ) {
        String message = "Workflow error path failed: " + errorWorkflow + ": " + error.getMessage();
        deadLetterService.recordCommitted(
                instance.instanceId(),
                errorWorkflow,
                1,
                message,
                "{\"failedWorkflowPath\":\"" + escapeJson(failedWorkflowPath) + "\"}"
        );
        String primary = instance.errorMessage() == null ? "" : instance.errorMessage();
        instance.fail(primary.isBlank() ? message : primary + ". " + message);
        statePublisher.publish(failedWorkflowPath, instance);
    }

    @Transactional
    public void claimInstance(String instanceId, String operatorId) throws WorkflowException {
        instanceControl.claimInstance(instanceId, operatorId);
    }

    @Transactional
    public WorkflowView completeUserTask(String instanceId, String operatorId) throws WorkflowException {
        return completeUserTask(instanceId, null, operatorId);
    }

    @Transactional
    public WorkflowView completeUserTask(String instanceId, String taskNodeId, String operatorId) throws WorkflowException {
        return instanceControl.completeUserTask(instanceId, taskNodeId, operatorId);
    }

    @Transactional
    public Map<String, Object> deliverSignal(String instanceId, String signalName, String operatorId)
            throws WorkflowException {
        return instanceControl.deliverSignal(instanceId, signalName, operatorId);
    }

    @Transactional
    public Map<String, Object> deliverMessage(String instanceId, String messageName, String operatorId)
            throws WorkflowException {
        return instanceControl.deliverMessage(instanceId, messageName, operatorId);
    }

    @Transactional
    public Map<String, Object> fireDueTimers(String instanceId, String operatorId) throws WorkflowException {
        return instanceControl.fireDueTimers(instanceId, operatorId);
    }

    @Transactional
    public Map<String, Object> deliverSignalByWorkflowPath(String workflowPath, String signalName, String operatorId)
            throws WorkflowException {
        return instanceControl.deliverSignalByWorkflowPath(workflowPath, signalName, operatorId);
    }

    @Transactional
    public Map<String, Object> deliverMessageByWorkflowPath(String workflowPath, String messageName, String operatorId)
            throws WorkflowException {
        return instanceControl.deliverMessageByWorkflowPath(workflowPath, messageName, operatorId);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void handleVariableTrigger(String objectPath, String variableName) {
        List<String> failures = new ArrayList<>();
        for (String workflowPath : eventTriggerIndex.findVariableWorkflows(objectPath, variableName)) {
            ObjectTreeTenantContext.runForOwnerPath(workflowPath, () -> {
                PlatformObject node;
                try {
                    node = objects.require(workflowPath);
                } catch (ObjectNotFoundException ex) {
                    log.warn("Skipping variable trigger for missing workflow {}: {}", workflowPath, ex.getMessage());
                    eventTriggerIndex.removeWorkflow(workflowPath);
                    return;
                }
                if (readLifecycleStatus(node) != WorkflowLifecycleStatus.ACTIVE) {
                    return;
                }
                String resolvedObjectPath = node != null && !ObjectTreeTenantContext.current().isUnscoped()
                        ? ObjectTreeTenantContext.canonicalizeInputPath(objectPath)
                        : objectPath;
                if (!isTriggerConditionMet(node, resolvedObjectPath, variableName)) {
                    return;
                }
                startTriggeredWorkflow(workflowPath, resolvedObjectPath, WorkflowStartTrigger.VARIABLE, "variable", failures);
            });
        }
        failTriggerStart(failures);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void handleEventTrigger(String objectPath, String eventName) {
        List<String> failures = new ArrayList<>();
        for (String workflowPath : eventTriggerIndex.findEventWorkflows(objectPath, eventName)) {
            ObjectTreeTenantContext.runForOwnerPath(workflowPath, () -> {
                PlatformObject node;
                try {
                    node = objects.require(workflowPath);
                } catch (ObjectNotFoundException ex) {
                    log.warn("Skipping event trigger for missing workflow {}: {}", workflowPath, ex.getMessage());
                    eventTriggerIndex.removeWorkflow(workflowPath);
                    return;
                }
                if (readLifecycleStatus(node) != WorkflowLifecycleStatus.ACTIVE) {
                    return;
                }
                String resolvedObjectPath = !ObjectTreeTenantContext.current().isUnscoped()
                        ? ObjectTreeTenantContext.canonicalizeInputPath(objectPath)
                        : objectPath;
                startTriggeredWorkflow(workflowPath, resolvedObjectPath, WorkflowStartTrigger.EVENT, "event", failures);
            });
        }
        failTriggerStart(failures);
    }

    /**
     * One triggered start per transaction. Must be called through {@code self} so a failing
     * sibling cannot roll back a workflow that already started (and ran its side effects).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void runTriggeredWorkflow(
            String workflowPath,
            String sourcePath,
            WorkflowStartTrigger trigger
    ) throws WorkflowException {
        Boolean previous = FORCE_WORKFLOW_AUTHOR.get();
        FORCE_WORKFLOW_AUTHOR.set(Boolean.TRUE);
        try {
            runWorkflow(workflowPath, sourcePath, trigger);
        } finally {
            if (Boolean.TRUE.equals(previous)) {
                FORCE_WORKFLOW_AUTHOR.set(Boolean.TRUE);
            } else {
                FORCE_WORKFLOW_AUTHOR.remove();
            }
        }
    }

    private void startTriggeredWorkflow(
            String workflowPath,
            String sourcePath,
            WorkflowStartTrigger trigger,
            String triggerKind,
            List<String> failures
    ) {
        try {
            self.getObject().runTriggeredWorkflow(workflowPath, sourcePath, trigger);
        } catch (WorkflowException | RuntimeException e) {
            String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            recordTriggerStartFailure(workflowPath, triggerKind, sourcePath, message);
            failures.add(workflowPath + ": " + message);
        }
    }

    private void recordTriggerStartFailure(
            String workflowPath,
            String triggerKind,
            String sourcePath,
            String message
    ) {
        deadLetterService.recordCommitted(
                "trigger-start",
                workflowPath,
                1,
                message,
                "{\"trigger\":\"" + triggerKind + "\",\"sourcePath\":\"" + escapeJson(sourcePath) + "\"}"
        );
    }

    private static void failTriggerStart(List<String> failures) {
        if (!failures.isEmpty()) {
            throw new IllegalStateException("Workflow trigger start failed: " + String.join("; ", failures));
        }
    }

    private static String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private void notifyCallActivityParents(WorkflowInstance child) {
        if (child.status() != InstanceStatus.COMPLETED && child.status() != InstanceStatus.FAILED) {
            return;
        }
        String parentId = child.variables().get("__callParentInstanceId");
        if (parentId == null || parentId.isBlank()) {
            return;
        }
        try {
            self.getObject().resumeParentCallActivity(
                    parentId,
                    child.instanceId(),
                    child.status() == InstanceStatus.FAILED ? child.errorMessage() : null,
                    child.variables()
            );
        } catch (WorkflowException e) {
            log.debug(
                    "callActivity parent {} not resumed for child {}: {}",
                    parentId,
                    child.instanceId(),
                    e.getMessage()
            );
        }
    }

    /**
     * Resumes a parent instance waiting on {@code childInstanceId} (BPMN callActivity).
     * No-op when the parent is not waiting on that child (sync child completion path).
     */
    @Transactional
    public void resumeParentCallActivity(
            String parentInstanceId,
            String childInstanceId,
            String childFailedMessage,
            Map<String, String> childVariables
    ) throws WorkflowException {
        instanceControl.resumeParentCallActivity(parentInstanceId, childInstanceId, childFailedMessage, childVariables);
    }

    /**
     * Post-step commit shared by every entry point that advances an instance: store the runtime
     * state, project it onto the WORKFLOW object, publish the transition, route failures to
     * retry / dead-letter, and wake a parent callActivity that may be waiting on this instance.
     */
    void finishStep(
            String triggerObjectPath,
            WorkflowInstance instance,
            BpmnProcess process,
            Map<String, String> failureInput
    ) {
        UserTaskDefinition nextPending = instance.pendingUserTaskId()
                .map(id -> process.userTasks().get(id))
                .orElse(null);
        instanceStore.save(instance, process, triggerObjectPath, nextPending);
        String workflowPath = instance.workflowPath();
        statePublisher.publish(workflowPath, instance);
        if (instance.status() == InstanceStatus.FAILED) {
            handleFailure(workflowPath, instance, failureInput);
        }
        notifyCallActivityParents(instance);
    }

    BpmnProcess parseProcess(String workflowPath) throws WorkflowException {
        return workflowEngine.parse(
                readString(objects.require(workflowPath), "bpmnXml")
                        .orElseThrow(() -> new WorkflowException("BPMN missing"))
        );
    }

    private boolean isTriggerConditionMet(PlatformObject workflow, String objectPath, String variableName) {
        try {
            String triggerJson = readString(workflow, "triggerJson").orElse("{}");
            Optional<WorkflowEventTriggerIndex.TriggerBinding> binding =
                    WorkflowEventTriggerIndex.parseTrigger(workflow.path(), triggerJson, objectMapper);
            if (binding.isEmpty() || binding.get().triggerType() != WorkflowEventTriggerIndex.TriggerType.VARIABLE) {
                return false;
            }
            JsonNode trigger = objectMapper.readTree(triggerJson);
            String valueField = trigger.path("valueField").asText("value");
            JsonNode expected = trigger.get("expectedValue");
            if (expected == null || expected.isNull()) {
                return true;
            }

            PlatformObject source = objects.require(objectPath);
            Optional<Variable> variable = source.getVariable(variableName);
            if (variable.isEmpty() || variable.get().value().isEmpty()) {
                return false;
            }
            Object actual = variable.get().value().get().firstRow().get(valueField);
            if (expected.isBoolean()) {
                return Boolean.TRUE.equals(actual) || "true".equals(String.valueOf(actual));
            }
            return expected.asText().equals(String.valueOf(actual));
        } catch (Exception e) {
            log.debug("Trigger condition check failed for {}: {}", workflow.path(), e.getMessage());
            return false;
        }
    }

    private static WorkflowLifecycleStatus readLifecycleStatus(PlatformObject node) {
        return readString(node, "status")
                .map(WorkflowLifecycleStatus::valueOf)
                .orElse(WorkflowLifecycleStatus.DRAFT);
    }

    /**
     * Tool output is projected from {@code instanceState.variables}. Unreadable JSON is a failed
     * tool call, not an empty success.
     */
    static Map<String, String> variablesFromInstanceState(
            ObjectMapper objectMapper,
            String workflowPath,
            String instanceState
    ) throws WorkflowException {
        String json = instanceState == null || instanceState.isBlank() ? "{}" : instanceState;
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> state = objectMapper.readValue(json, Map.class);
            Object vars = state.get("variables");
            if (!(vars instanceof Map<?, ?> map)) {
                return Map.of();
            }
            Map<String, String> parsed = new HashMap<>();
            map.forEach((key, value) -> {
                if (key != null) {
                    parsed.put(key.toString(), value == null ? "" : value.toString());
                }
            });
            return parsed;
        } catch (RuntimeException ex) {
            throw new WorkflowException(
                    "Workflow instance state is not readable at " + workflowPath + ": " + ex.getMessage(),
                    ex
            );
        }
    }

    static Optional<String> readString(PlatformObject node, String variableName) {
        return node.getVariable(variableName)
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString)
                .filter(value -> !value.isBlank());
    }

    private void stampInitialOwnerIfAuthenticated(String canonical) {
        AuthorInvocationScope scope = authorScope != null ? authorScope.getIfAvailable() : null;
        if (scope == null) {
            return;
        }
        String caller = scope.currentAuthorName();
        if (caller == null || caller.isBlank()) {
            return;
        }
        PlatformObject node = objects.require(canonical);
        if (readString(node, "owner").isEmpty()) {
            objects.ensureWorkflowStructure(canonical);
            objects.setSystemVariableValue(
                    canonical,
                    "owner",
                    DataRecord.single(STRING_VALUE, Map.of("value", caller))
            );
        }
    }

    private void guardAndStampOwner(String canonical, PlatformObject node) {
        AuthorInvocationScope scope = authorScope != null ? authorScope.getIfAvailable() : null;
        if (scope == null) {
            return;
        }
        String existingOwner = readString(node, "owner").orElse(null);
        scope.requireCanModifyOwned(existingOwner, "workflow", canonical);
        String caller = scope.currentAuthorName();
        if (caller != null && !caller.isBlank()) {
            objects.ensureWorkflowStructure(canonical);
            objects.setSystemVariableValue(
                    canonical,
                    "owner",
                    DataRecord.single(STRING_VALUE, Map.of("value", caller))
            );
        }
    }

    <T> T callInWorkflowScope(
            String workflowPath,
            WorkflowStartTrigger trigger,
            WorkflowCallable<T> action
    ) throws WorkflowException {
        String owner = null;
        String canonical = workflowPath;
        try {
            PlatformObject node = objects.require(workflowPath);
            canonical = node.path() != null ? node.path() : workflowPath;
            owner = readString(node, "owner").orElse(null);
        } catch (RuntimeException ignored) {
            // Missing workflow is reported by action / downstream checks.
        }
        return callInWorkflowAuthScope(canonical, owner, trigger, false, action);
    }

    private <T> T callInWorkflowAuthScope(
            String ownerPath,
            String owner,
            WorkflowStartTrigger trigger,
            boolean forceOwner,
            WorkflowCallable<T> action
    ) throws WorkflowException {
        AuthorInvocationScope scope = authorScope != null ? authorScope.getIfAvailable() : null;
        try {
            return ObjectTreeTenantContext.callForOwnerPath(ownerPath, () -> {
                try {
                    if (scope == null) {
                        return action.call();
                    }
                    boolean useAuthorOnly = forceOwner
                            || (trigger != WorkflowStartTrigger.MANUAL
                            && owner != null
                            && !owner.isBlank()
                            && scope.isGlobalAdminCaller()
                            && !scope.isAdminOwner(owner));
                    if (useAuthorOnly) {
                        return scope.callAsAuthor(owner, ownerPath, action::call);
                    }
                    return scope.callAsCallerOrAuthor(owner, ownerPath, action::call);
                } catch (WorkflowException | RuntimeException ex) {
                    if (ex instanceof WorkflowException wfEx) {
                        throw new UncheckedWorkflowException(wfEx);
                    }
                    throw (RuntimeException) ex;
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            });
        } catch (UncheckedWorkflowException ex) {
            throw ex.getCause();
        }
    }

    @FunctionalInterface
    interface WorkflowCallable<T> {
        T call() throws WorkflowException;
    }

    private static final class UncheckedWorkflowException extends RuntimeException {
        private UncheckedWorkflowException(WorkflowException cause) {
            super(cause);
        }

        @Override
        public synchronized WorkflowException getCause() {
            return (WorkflowException) super.getCause();
        }
    }

    public record WorkflowView(
            String path,
            String title,
            WorkflowLifecycleStatus status,
            String bpmnXml,
            String triggerJson,
            String operatorAppId,
            String instanceState,
            String lastRunAt,
            String inputSchemaJson,
            String outputSchemaJson,
            String toolDescription,
            String sideEffectClass,
            String webhookSlug,
            String cronExpression
    ) {
    }

    public record PublishedWorkflowTool(
            String toolName,
            String path,
            String description,
            String inputSchemaJson
    ) {
    }
}
