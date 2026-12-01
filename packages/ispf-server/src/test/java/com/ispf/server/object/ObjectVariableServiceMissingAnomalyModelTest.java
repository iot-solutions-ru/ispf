package com.ispf.server.object;

import com.ispf.core.ml.AnomalyDetectionSpi;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.api.ObjectVariableController;
import com.ispf.server.api.dto.VariableDto;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.config.MlAnomalyProperties;
import com.ispf.server.correlator.EventCorrelatorService;
import com.ispf.expression.ExpressionEngine;
import com.ispf.server.eventfilter.EventFilterObjectService;
import com.ispf.server.expression.ExpressionFormalVerificationService;
import com.ispf.server.federation.FederationProxyService;
import com.ispf.server.ml.AnomalyAlertRuleEvaluator;
import com.ispf.server.security.PlatformUserService;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableMemberAccessService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ObjectVariableServiceMissingAnomalyModelTest {

    private static final String ALERT_PATH = "root.platform.alert-rules.anomaly-proof";
    private static final Authentication ADMIN = new UsernamePasswordAuthenticationToken(
            "admin",
            "N/A",
            List.of(new SimpleGrantedAuthority("ROLE_admin"))
    );

    @Mock
    private ObjectManager objectManager;

    @Mock
    private PlatformUserService platformUserService;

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
    private ObjectEditLeaseService editLeaseService;

    @Mock
    private AuditEventService auditEventService;

    @Mock
    private EventFilterObjectService eventFilterObjectService;

    @Mock
    private EventCorrelatorService eventCorrelatorService;

    @Mock
    private ExpressionEngine expressionEngine;

    @Mock
    private ExpressionFormalVerificationService formalVerificationService;

    @Spy
    private AnomalyAlertRuleEvaluator anomalyAlertRuleEvaluator = evaluator();

    @InjectMocks
    private ObjectVariableService variableService;

    @Test
    void unknownAnomalyModelVariableIsRejected() {
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alertNode());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(ALERT_PATH, "anomalyModelId", model("noSuchModel"), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Unknown anomalyModelId: noSuchModel", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(ALERT_PATH), eq("anomalyModelId"), any());
    }

    @Test
    void loadedAnomalyModelVariableReachesSetVariableValue() {
        PlatformObject alert = alertNode();
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alert);
        DataRecord loaded = model("noop");
        when(objectManager.setVariableValue(ALERT_PATH, "anomalyModelId", loaded))
                .thenReturn(alert.getVariable("anomalyModelId").orElseThrow());

        VariableDto result = controller().setVariable(
                ALERT_PATH,
                "anomalyModelId",
                loaded,
                ADMIN,
                HttpHeaders.EMPTY
        );

        assertEquals("anomalyModelId", result.name());
        verify(objectManager).setVariableValue(ALERT_PATH, "anomalyModelId", loaded);
    }

    @Test
    void nonStringAnomalyModelVariableIsRejected() {
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alertNode());
        DataSchema numberSchema = DataSchema.builder("anomalyModelId").field("value", FieldType.INTEGER).build();
        DataRecord number = DataRecord.single(numberSchema, Map.of("value", 7));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(ALERT_PATH, "anomalyModelId", number, ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("anomalyModelId must be a string", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(ALERT_PATH), eq("anomalyModelId"), any());
    }

    @Test
    void clearingAnomalyModelWithoutConditionIsRejected() {
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alertNode("", ""));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller().setVariable(ALERT_PATH, "anomalyModelId", model(""), ADMIN, HttpHeaders.EMPTY)
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("conditionExpr is required when anomalyModelId is empty", exception.getReason());
        verify(objectManager, never()).setVariableValue(eq(ALERT_PATH), eq("anomalyModelId"), any());
    }

    @Test
    void clearingAnomalyModelWithStoredConditionReachesSetVariableValue() {
        PlatformObject alert = alertNode("noop", "self.temp[\"value\"] > 1000");
        when(tenantVirtualRootService.toCanonical(ALERT_PATH, ADMIN)).thenReturn(ALERT_PATH);
        when(objectManager.require(ALERT_PATH)).thenReturn(alert);
        DataRecord cleared = model("");
        when(objectManager.setVariableValue(ALERT_PATH, "anomalyModelId", cleared))
                .thenReturn(alert.getVariable("anomalyModelId").orElseThrow());

        VariableDto result = controller().setVariable(
                ALERT_PATH,
                "anomalyModelId",
                cleared,
                ADMIN,
                HttpHeaders.EMPTY
        );

        assertEquals("anomalyModelId", result.name());
        verify(expressionEngine).requireBooleanAlertCondition("self.temp[\"value\"] > 1000");
        verify(objectManager).setVariableValue(ALERT_PATH, "anomalyModelId", cleared);
    }

    private ObjectVariableController controller() {
        return new ObjectVariableController(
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
    }

    private static AnomalyAlertRuleEvaluator evaluator() {
        AnomalyDetectionSpi spi = mock(AnomalyDetectionSpi.class);
        when(spi.modelId()).thenReturn("noop");
        return new AnomalyAlertRuleEvaluator(spi, new MlAnomalyProperties(), null, null);
    }

    private static PlatformObject alertNode() {
        return alertNode("", null);
    }

    private static PlatformObject alertNode(String modelId, String condition) {
        PlatformObject node = new PlatformObject(
                "anomaly-proof",
                ALERT_PATH,
                ObjectType.ALERT,
                "Anomaly",
                "",
                null
        );
        node.addVariable(new Variable("anomalyModelId", modelSchema(), true, true, model(modelId)));
        if (condition != null) {
            DataSchema conditionSchema = DataSchema.builder("conditionExpr").field("value", FieldType.STRING).build();
            node.addVariable(new Variable(
                    "conditionExpr",
                    conditionSchema,
                    true,
                    true,
                    DataRecord.single(conditionSchema, Map.of("value", condition))
            ));
        }
        return node;
    }

    private static DataRecord model(String value) {
        return DataRecord.single(modelSchema(), Map.of("value", value));
    }

    private static DataSchema modelSchema() {
        return DataSchema.builder("anomalyModelId").field("value", FieldType.STRING).build();
    }
}
