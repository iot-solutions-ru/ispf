package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.EventLevel;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.function.java.JavaFunctionRuntimeService;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.schedule.ScheduleObjectService;
import com.ispf.server.schedule.ScheduleVariableConstraint;
import com.ispf.server.security.PlatformRoleService;
import com.ispf.server.security.PlatformRoleStore;
import com.ispf.server.security.PlatformUserObjectTreeService;
import com.ispf.server.security.PlatformUserStore;
import com.ispf.server.spi.DeviceTelemetryPolicy;
import com.ispf.server.tenant.TenantScopeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ObjectVariableWriteConstraintTest {

    private static final String PATH = "root.platform.schedules.constraint-proof";

    @Mock
    private ObjectManager objectManager;
    @Mock
    private ObjectVariableRepository variableRepository;
    @Mock
    private ObjectEntityMapper mapper;
    @Mock
    private DeviceTelemetryPolicy telemetryPolicyService;
    @Mock
    private JavaFunctionRuntimeService javaFunctionRuntimeService;
    @Mock
    private SystemObjectStructureService structureService;

    private ObjectTree objectTree;
    private PlatformObject schedule;
    private ObjectVariableService variableService;

    @BeforeEach
    void setUp() {
        objectTree = new ObjectTree();
        schedule = new PlatformObject("constraint-proof", PATH, ObjectType.SCHEDULE, "proof", "", null);
        DataSchema schema = DataSchema.builder("intervalMs").field("value", FieldType.INTEGER).build();
        schedule.addVariable(new Variable(
                "intervalMs",
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of("value", 60_000))
        ));
        objectTree.register(schedule);
        lenient().when(objectManager.tree()).thenReturn(objectTree);
        variableService = new ObjectVariableService(
                objectManager,
                variableRepository,
                mapper,
                telemetryPolicyService,
                javaFunctionRuntimeService,
                new FunctionScriptValidator(new ObjectMapper()),
                null,
                null
        );
        ScheduleObjectService schedules = new ScheduleObjectService(objectManager, structureService, new ObjectMapper());
        variableService.setVariableConstraints(new ObjectVariableConstraintRegistry(
                List.of(new ScheduleVariableConstraint(schedules))
        ));
    }

    @Test
    void directWriteRejectsANonPositiveIntervalBeforePersist() {
        DataSchema schema = DataSchema.builder("intervalMs").field("value", FieldType.INTEGER).build();

        assertThatThrownBy(() -> variableService.setVariableValue(
                PATH,
                "intervalMs",
                DataRecord.single(schema, Map.of("value", -3))
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("intervalMs must be positive");
        verify(objectManager, never()).persistVariable(eq(PATH), any());
        assertThat(schedule.getVariable("intervalMs").orElseThrow().value().orElseThrow().firstRow().get("value"))
                .isEqualTo(60_000);
    }

    @Test
    void directWriteStoresANumericStringAsTheCreateInteger() {
        when(mapper.auditDiff(any(), any())).thenReturn("{}");
        DataSchema schema = DataSchema.builder("intervalMs").field("value", FieldType.STRING).build();

        variableService.setVariableValue(PATH, "intervalMs", DataRecord.single(schema, Map.of("value", "120000")));

        assertThat(schedule.getVariable("intervalMs").orElseThrow().value().orElseThrow().firstRow().get("value"))
                .isEqualTo(120_000);
        verify(objectManager).persistVariable(eq(PATH), any());
    }

    @Test
    void systemWriteUsesTheSameIntervalRule() {
        DataSchema schema = DataSchema.builder("intervalMs").field("value", FieldType.INTEGER).build();

        assertThatThrownBy(() -> variableService.setSystemVariableValue(
                PATH,
                "intervalMs",
                DataRecord.single(schema, Map.of("value", 0))
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("intervalMs must be positive");
        verify(objectManager, never()).persistVariable(eq(PATH), any());
    }

    @Test
    void unknownInvokeRoleIsRejectedAndAStoredRoleIsKept() {
        PlatformRoleStore store = mock(PlatformRoleStore.class);
        when(store.findByName("admin")).thenReturn(Optional.of(role("admin")));
        when(store.findByName("noSuchRole")).thenReturn(Optional.empty());
        PlatformRoleService roles = new PlatformRoleService(
                store,
                mock(PlatformUserStore.class),
                mock(PlatformUserObjectTreeService.class),
                objectManager,
                new ObjectMapper(),
                mock(TenantScopeService.class)
        );
        @SuppressWarnings("unchecked")
        ObjectProvider<PlatformRoleService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(roles);
        variableService.setPlatformRoleService(provider);
        when(mapper.auditDiff(any(), any())).thenReturn("{}");

        FunctionDescriptor unknown = new FunctionDescriptor(
                "ping", "Ping", null, null, "expression", "1", null, "1", List.of("noSuchRole"));
        assertThatThrownBy(() -> variableService.upsertFunction(PATH, unknown))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown role: noSuchRole");
        verify(objectManager, never()).persistNodeConfig(any(), any(), any(), any());

        FunctionDescriptor saved = new FunctionDescriptor(
                "ping", "Ping", null, null, "expression", "1", null, "1", List.of("admin"));
        assertThat(variableService.upsertFunction(PATH, saved).invokeRoles()).containsExactly("admin");

        FunctionDescriptor kept = new FunctionDescriptor(
                "ping", "Ping", null, null, "expression", "1+1", null, "1", List.of("admin", "gone"));
        schedule.addFunction(new FunctionDescriptor(
                "ping", "Ping", null, null, "expression", "1", null, "1", List.of("gone")));
        assertThat(variableService.upsertFunction(PATH, kept).invokeRoles()).containsExactly("admin", "gone");

        EventDescriptor event = new EventDescriptor("alarm", "alarm", null, EventLevel.INFO, List.of("gone"));
        schedule.addEvent(event);
        assertThat(variableService.upsertEvent(PATH, event).invokeRoles()).containsExactly("gone");
    }

    private static PlatformRoleStore.PlatformRole role(String name) {
        Instant now = Instant.parse("2026-12-03T00:00:00Z");
        return new PlatformRoleStore.PlatformRole(name, name, "", true, null, now, now);
    }
}
