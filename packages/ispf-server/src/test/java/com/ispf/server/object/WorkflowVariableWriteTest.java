package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.plugin.workflow.WorkflowEngine;
import com.ispf.server.api.ObjectVariableController;
import com.ispf.server.api.WorkflowController;
import com.ispf.server.api.WorkflowController.UpdateOperatorAppRequest;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.correlator.EventCorrelatorService;
import com.ispf.server.eventfilter.EventFilterObjectService;
import com.ispf.server.federation.FederationProxyService;
import com.ispf.server.operator.OperatorAppObjectTreeService;
import com.ispf.server.operator.OperatorAppUiService;
import com.ispf.server.operator.OperatorAppUiStore;
import com.ispf.server.operator.OperatorAppUiStore.OperatorAppUiRecord;
import com.ispf.server.persistence.WorkflowInstanceRepository;
import com.ispf.server.security.PlatformUserService;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableMemberAccessService;
import com.ispf.server.spi.LeaderLock;
import com.ispf.server.spi.WorkflowConditionCheck;
import com.ispf.server.spi.WorkflowMetrics;
import com.ispf.server.spi.WorkflowObjectAccess;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import com.ispf.server.application.bundle.ApplicationBundleDeployService;
import com.ispf.server.application.data.ApplicationDataStore;
import com.ispf.server.application.uipack.HostedUiPackLinkEnricher;
import com.ispf.server.config.BootstrapProperties;
import com.ispf.server.config.ExpressionFormalVerificationProperties;
import com.ispf.server.expression.ExpressionFormalVerificationService;
import com.ispf.server.workflow.WorkflowConditionFactory;
import com.ispf.server.workflow.WorkflowDeadLetterService;
import com.ispf.server.workflow.WorkflowEventTriggerIndex;
import com.ispf.server.workflow.WorkflowInstanceStatePublisher;
import com.ispf.server.workflow.WorkflowInstanceStore;
import com.ispf.server.workflow.WorkflowRetryService;
import com.ispf.server.workflow.WorkflowService;
import com.ispf.server.workflow.WorkflowTaskExecutor;
import com.ispf.server.workflow.WorkflowTriggerIndexRefresh;
import com.ispf.server.workflow.WorkflowVariableConstraint;
import com.ispf.server.workflow.WorkflowWebhookIndex;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Workflow constraints run inside the variable write the controller uses, and on
 * {@code PUT /api/v1/workflows/by-path/operator-app}. A rejected write leaves the stored value.
 */
@ExtendWith(MockitoExtension.class)
class WorkflowVariableWriteTest {

    private static final DataSchema STRING = DataSchema.builder("text").field("value", FieldType.STRING).build();
    private static final String PATH = "root.platform.workflows.kit";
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
    private static final Authentication ADMIN = new UsernamePasswordAuthenticationToken(
            "admin",
            "n/a",
            List.of(new SimpleGrantedAuthority("ROLE_admin"))
    );
    private static final Authentication ACME = new UsernamePasswordAuthenticationToken(
            "acme-admin",
            "n/a",
            List.of(new SimpleGrantedAuthority("ROLE_tenant-admin"))
    );

    @Mock
    private ObjectManager objectManager;
    @Mock
    private ObjectAccessService objectAccessService;
    @Mock
    private VariableMemberAccessService variableMemberAccessService;
    @Mock
    private TenantScopeService tenantScopeService;
    @Mock
    private TenantVirtualRootService tenantVirtualRootService;
    @Mock
    private FederationProxyService federationProxyService;
    @Mock
    private PlatformUserService platformUserService;
    @Mock
    private ObjectEditLeaseService editLeaseService;
    @Mock
    private AuditEventService auditEventService;
    @Mock
    private EventFilterObjectService eventFilterObjectService;
    @Mock
    private EventCorrelatorService eventCorrelatorService;
    @Mock
    private OperatorAppUiStore operatorAppUiStore;
    @Mock
    private ApplicationDataStore applicationDataStore;
    @Mock
    private ApplicationBundleDeployService bundleDeployService;
    @Mock
    private OperatorAppObjectTreeService operatorAppObjectTreeService;
    @Mock
    private BootstrapProperties bootstrapProperties;

    private ObjectTree tree;
    private PlatformObject workflow;
    private ObjectVariableService variableService;
    private WorkflowService workflowService;

    @BeforeEach
    void setUp() {
        tree = new ObjectTree();
        workflow = new PlatformObject("kit", PATH, ObjectType.WORKFLOW, "kit", "", null);
        add(workflow, "retryMaxAttempts", "2");
        add(workflow, "status", "DRAFT");
        add(workflow, "operatorAppId", "platform");
        add(workflow, "bpmnXml", BPMN);
        add(workflow, "webhookSlug", "hook");
        tree.register(workflow);

        lenient().when(objectManager.tree()).thenReturn(tree);
        lenient().when(objectManager.require(anyString())).thenAnswer(invocation -> {
            String path = invocation.getArgument(0);
            return tree.findByPath(path).orElseThrow(() -> new ObjectNotFoundException(path));
        });
        ObjectManagerLockAnswers.install(objectManager);
        lenient().when(tenantVirtualRootService.toCanonical(anyString(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(federationProxyService.resolve(anyString())).thenReturn(Optional.empty());
        lenient().when(tenantScopeService.resolveTenantId(any())).thenAnswer(invocation -> {
            Authentication authentication = invocation.getArgument(0);
            return ACME.equals(authentication) ? Optional.of("acme") : Optional.empty();
        });
        lenient().when(operatorAppUiStore.findByAppId(anyString())).thenAnswer(invocation -> {
            String appId = invocation.getArgument(0);
            return Optional.ofNullable(switch (appId) {
                case "platform" -> app("platform");
                case "acme__desk" -> app("acme__desk");
                case "beta__desk" -> app("beta__desk");
                default -> null;
            });
        });

        OperatorAppUiService operatorApps = new OperatorAppUiService(
                operatorAppUiStore,
                applicationDataStore,
                bundleDeployService,
                operatorAppObjectTreeService,
                new ObjectMapper(),
                bootstrapProperties,
                tenantScopeService,
                mock(HostedUiPackLinkEnricher.class)
        );
        variableService = new ObjectVariableService(
                objectManager,
                null,
                mock(com.ispf.server.persistence.ObjectEntityMapper.class),
                null,
                null,
                new FunctionScriptValidator(new ObjectMapper()),
                null,
                null
        );
        variableService.setVariableConstraints(new ObjectVariableConstraintRegistry(List.of(
                new WorkflowVariableConstraint(
                        objectManager,
                        operatorApps,
                        new ExpressionFormalVerificationService(new ExpressionFormalVerificationProperties())
                )
        )));
        lenient().when(objectManager.setVariableValue(anyString(), anyString(), any(DataRecord.class)))
                .thenAnswer(invocation -> variableService.setVariableValue(
                        invocation.getArgument(0),
                        invocation.getArgument(1),
                        invocation.getArgument(2)
                ));

        WorkflowObjectAccess access = mock(WorkflowObjectAccess.class);
        lenient().when(access.require(PATH)).thenReturn(workflow);
        lenient().doAnswer(invocation -> {
            variableService.setVariableValue(
                    invocation.getArgument(0),
                    invocation.getArgument(1),
                    invocation.getArgument(2)
            );
            return null;
        }).when(access).setVariableValue(anyString(), anyString(), any());
        @SuppressWarnings("unchecked")
        ObjectProvider<WorkflowService> self = mock(ObjectProvider.class);
        workflowService = new WorkflowService(
                access,
                mock(WorkflowEngine.class),
                new ObjectMapper(),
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
                new WorkflowWebhookIndex(access, mock(LeaderLock.class)),
                mock(WorkflowRetryService.class),
                mock(WorkflowConditionCheck.class)
        );
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void directWriteOfInvalidWorkflowFieldsIsRejectedAndTheValueStays() {
        reject("retryMaxAttempts", "-1", "retryMaxAttempts must not be negative");
        reject("status", "NO_SUCH", "Unknown workflow status: NO_SUCH");
        reject("status", "  ", "workflow status is required");
        reject("operatorAppId", "missing-operator-app", "operatorAppId not found: missing-operator-app");
        reject("bpmnXml", "<not-xml>", "Invalid bpmnXml: Failed to parse BPMN XML");
        reject("webhookSlug", "bad slug", "webhookSlug must be a path token");

        assertThat(stored("retryMaxAttempts")).isEqualTo("2");
        assertThat(stored("status")).isEqualTo("DRAFT");
        assertThat(stored("operatorAppId")).isEqualTo("platform");
        assertThat(stored("bpmnXml")).isEqualTo(BPMN);
        assertThat(stored("webhookSlug")).isEqualTo("hook");
        verify(objectManager, never()).persistVariable(anyString(), any());
    }

    @Test
    void directWriteStoresAKnownOperatorApp() {
        SecurityContextHolder.getContext().setAuthentication(ADMIN);
        controller().setVariable(PATH, "operatorAppId", text(" platform "), ADMIN, HttpHeaders.EMPTY);

        assertThat(stored("operatorAppId")).isEqualTo("platform");
    }

    @Test
    void tenantShortIdIsStoredAndAnotherTenantsIdIsRejected() {
        SecurityContextHolder.getContext().setAuthentication(ACME);
        controller().setVariable(PATH, "operatorAppId", text("desk"), ACME, HttpHeaders.EMPTY);
        assertThat(stored("operatorAppId")).isEqualTo("acme__desk");

        assertThatThrownBy(() -> controller().setVariable(
                PATH,
                "operatorAppId",
                text("beta__desk"),
                ACME,
                HttpHeaders.EMPTY
        ))
                .isInstanceOfSatisfying(ResponseStatusException.class, exception -> {
                    assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(exception.getReason()).isEqualTo("operatorAppId not found: beta__desk");
                });
        assertThat(stored("operatorAppId")).isEqualTo("acme__desk");

        controller().setVariable(PATH, "operatorAppId", text("acme__desk"), ACME, HttpHeaders.EMPTY);
        assertThat(stored("operatorAppId")).isEqualTo("acme__desk");
    }

    @Test
    void putOperatorAppRejectsAMissingAppAndKeepsTheStoredId() {
        SecurityContextHolder.getContext().setAuthentication(ADMIN);
        WorkflowController workflows = new WorkflowController(workflowService, objectAccessService);

        assertThatThrownBy(() -> workflows.updateOperatorApp(
                PATH,
                new UpdateOperatorAppRequest("missing-operator-app"),
                ADMIN
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("operatorAppId not found: missing-operator-app");
        assertThat(stored("operatorAppId")).isEqualTo("platform");

        WorkflowService.WorkflowView saved = workflows.updateOperatorApp(
                PATH,
                new UpdateOperatorAppRequest("platform"),
                ADMIN
        );
        assertThat(saved.operatorAppId()).isEqualTo("platform");
        assertThat(stored("operatorAppId")).isEqualTo("platform");
    }

    private void reject(String name, String value, String message) {
        SecurityContextHolder.getContext().setAuthentication(ADMIN);
        assertThatThrownBy(() -> controller().setVariable(PATH, name, text(value), ADMIN, HttpHeaders.EMPTY))
                .isInstanceOfSatisfying(ResponseStatusException.class, exception -> {
                    assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(exception.getReason()).isEqualTo(message);
                });
    }

    private ObjectVariableController controller() {
        ObjectVariableController controller = new ObjectVariableController(
                objectManager,
                platformUserService,
                objectAccessService,
                variableMemberAccessService,
                tenantScopeService,
                tenantVirtualRootService,
                federationProxyService,
                new ObjectMapper(),
                editLeaseService,
                auditEventService,
                eventFilterObjectService,
                variableService,
                eventCorrelatorService
        );
        @SuppressWarnings("unchecked")
        ObjectProvider<WorkflowService> workflows = mock(ObjectProvider.class);
        lenient().when(workflows.getIfAvailable()).thenReturn(workflowService);
        // setWorkflowService is package-private; this test sits with the other variable-write tests.
        try {
            Method setter = ObjectVariableController.class.getDeclaredMethod(
                    "setWorkflowService",
                    ObjectProvider.class
            );
            setter.setAccessible(true);
            setter.invoke(controller, workflows);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
        return controller;
    }

    private static void add(PlatformObject node, String name, String value) {
        node.addVariable(new Variable(name, STRING, true, true, text(value)));
    }

    private String stored(String name) {
        return String.valueOf(workflow.getVariable(name).orElseThrow().value().orElseThrow().firstRow().get("value"));
    }

    private static DataRecord text(String value) {
        return DataRecord.single(STRING, Map.of("value", value));
    }

    private static OperatorAppUiRecord app(String appId) {
        return new OperatorAppUiRecord(appId, appId, "", "[]", null, Instant.EPOCH);
    }
}
