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
import com.ispf.server.persistence.ObjectNodeRepository;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.persistence.entity.ObjectNodeEntity;
import com.ispf.server.persistence.entity.ObjectVariableEntity;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.schedule.ScheduleObjectService;
import com.ispf.server.schedule.ScheduleVariableConstraint;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.security.PlatformRoleService;
import com.ispf.server.security.PlatformRoleStore;
import com.ispf.server.security.PlatformUserObjectTreeService;
import com.ispf.server.security.PlatformUserStore;
import com.ispf.server.spi.DeviceTelemetryPolicy;
import com.ispf.server.tenant.TenantScopeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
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
    private ObjectNodeRepository nodeRepository;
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
        ObjectManagerLockAnswers.install(objectManager);
        lenient().doAnswer(invocation -> {
            Runnable body = invocation.getArgument(1);
            body.run();
            return null;
        }).when(objectManager).runWithScheduleActionLocks(any(), any());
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
    void writePointPayloadIsRejectedUntilTheTypeMatches() {
        when(mapper.auditDiff(any(), any())).thenReturn("{}");
        DataSchema schema = DataSchema.builder("text").field("value", FieldType.STRING).build();
        String writePoint = "{\"objectPath\":\"root.platform.devices.demo\",\"pointId\":\"cmd\",\"fields\":{\"command\":\"show\"}}";
        schedule.addVariable(new Variable(
                "actionType", schema, true, true,
                DataRecord.single(schema, Map.of("value", "invoke_function"))));
        schedule.addVariable(new Variable(
                "actionJson", schema, true, true,
                DataRecord.single(schema, Map.of("value", "{}"))));

        assertThatThrownBy(() -> variableService.setVariableValue(
                PATH, "actionJson", DataRecord.single(schema, Map.of("value", writePoint))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("actionJson write_point does not match actionType invoke_function");
        assertThat(stored("actionType")).isEqualTo("invoke_function");
        assertThat(stored("actionJson")).isEqualTo("{}");

        variableService.setVariableValue(PATH, "actionType", DataRecord.single(schema, Map.of("value", "write_point")));
        variableService.setVariableValue(PATH, "actionJson", DataRecord.single(schema, Map.of("value", writePoint)));
        assertThat(stored("actionType")).isEqualTo("write_point");
        assertThat(stored("actionJson")).isEqualTo(writePoint);

        assertThatThrownBy(() -> variableService.setVariableValue(
                PATH, "actionType", DataRecord.single(schema, Map.of("value", "invoke_function"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("actionType invoke_function does not match actionJson");
        assertThat(stored("actionType")).isEqualTo("write_point");
    }

    @Test
    void directWriteStoresANumericStringAsTheCreateInteger() {
        when(mapper.auditDiff(any(), any())).thenReturn("{}");
        DataSchema schema = DataSchema.builder("intervalMs").field("value", FieldType.STRING).build();

        variableService.setVariableValue(PATH, "intervalMs", DataRecord.single(schema, Map.of("value", "120000")));

        assertThat(schedule.getVariable("intervalMs").orElseThrow().value().orElseThrow().firstRow().get("value"))
                .isEqualTo(120_000);
        verify(objectManager).persistVariable(eq(PATH), any());
        ArgumentCaptor<DataRecord> audited = ArgumentCaptor.forClass(DataRecord.class);
        verify(mapper).auditDiff(any(), audited.capture());
        assertThat(audited.getValue().firstRow().get("value")).isEqualTo(120_000);
    }

    @Test
    void creatingATimeZoneVariableRejectsAnInvalidZone() {
        PlatformObject device = new PlatformObject(
                "pump", "root.platform.devices.pump", ObjectType.DEVICE, "pump", "", null);
        PlatformObject folder = new PlatformObject(
                "devices", "root.platform.devices", ObjectType.DEVICES, "devices", "", null);
        objectTree.register(folder);
        objectTree.register(device);
        DataSchema schema = DataSchema.builder("timeZone").field("value", FieldType.STRING).build();
        DataRecord invalid = DataRecord.single(schema, Map.of("value", "Not/AZone"));
        variableService.setVariableConstraints(new ObjectVariableConstraintRegistry(List.of(
                new com.ispf.server.platform.time.TimeZoneVariableConstraint(),
                new ScheduleVariableConstraint(new ScheduleObjectService(objectManager, structureService, new ObjectMapper()))
        )));

        assertThatThrownBy(() -> variableService.createVariable(
                device.path(), "timeZone", schema, true, true, invalid, false, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid IANA timeZone: Not/AZone");
        assertThatThrownBy(() -> variableService.createVariable(
                folder.path(), "timeZone", schema, true, true, invalid, false, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid IANA timeZone: Not/AZone");
        verify(objectManager, never()).persistVariable(any(), any());
    }

    @Test
    void upsertSystemVariableCreateRejectsAnInvalidZone() {
        PlatformObject device = new PlatformObject(
                "pump", "root.platform.devices.pump", ObjectType.DEVICE, "pump", "", null);
        objectTree.register(device);
        DataSchema schema = DataSchema.builder("timeZone").field("value", FieldType.STRING).build();
        when(objectManager.lockForVariable(device.path(), "timeZone")).thenReturn(new Object());
        when(variableRepository.findByObjectPathAndName(device.path(), "timeZone")).thenReturn(Optional.empty());
        variableService.setVariableConstraints(new ObjectVariableConstraintRegistry(List.of(
                new com.ispf.server.platform.time.TimeZoneVariableConstraint()
        )));

        assertThatThrownBy(() -> variableService.upsertSystemVariable(
                device.path(),
                "timeZone",
                schema,
                DataRecord.single(schema, Map.of("value", "Not/AZone"))
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid IANA timeZone: Not/AZone");
        verify(objectManager, never()).persistVariable(any(), any());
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

    @Test
    void aDifferentUsersFailedPairWriteLeavesOwnerActionAndRevisionUnchanged() {
        schedule.addVariable(textVariable("actionType", ScheduleObjectService.ACTION_INVOKE_FUNCTION));
        schedule.addVariable(textVariable("actionJson", "{}"));
        schedule.addVariable(textVariable("owner", "kept-owner"));
        schedule.setRevision(7);
        schedule.setLastChangedBy("earlier");
        Instant changedAt = Instant.parse("2020-01-01T00:00:00Z");
        schedule.setLastChangedAt(changedAt);
        Instant ownerUpdatedAt = schedule.getVariable("owner").orElseThrow().updatedAt().orElseThrow();

        ObjectEntityMapper realMapper = new ObjectEntityMapper(new ObjectMapper());
        ObjectVariableEntity typeRow = storedRow(realMapper, "actionType");
        ObjectVariableEntity jsonRow = storedRow(realMapper, "actionJson");
        ObjectVariableEntity ownerRow = storedRow(realMapper, "owner");
        String typeJson = typeRow.getValueJson();
        String actionJson = jsonRow.getValueJson();
        String ownerJson = ownerRow.getValueJson();
        ObjectNodeEntity nodeRow = new ObjectNodeEntity();
        nodeRow.setId(schedule.id());
        nodeRow.setPath(PATH);
        nodeRow.setRevision(7);
        nodeRow.setLastChangedBy("earlier");
        nodeRow.setLastChangedAt(changedAt);

        ObjectVariableService writer = writer(realMapper);
        AuthorPrincipalResolver resolver = mock(AuthorPrincipalResolver.class);
        when(resolver.currentAuthorName()).thenReturn("editor");
        @SuppressWarnings("unchecked")
        ObjectProvider<AuthorPrincipalResolver> authors = mock(ObjectProvider.class);
        when(authors.getIfAvailable()).thenReturn(resolver);
        writer.setFunctionSecurityProviders(authors, null, null);
        writer.setNodeRepository(nodeRepository);
        when(variableRepository.findByObjectPathAndName(eq(PATH), any())).thenAnswer(invocation -> {
            String name = invocation.getArgument(1);
            if ("actionType".equals(name)) {
                return Optional.of(typeRow);
            }
            if ("actionJson".equals(name)) {
                return Optional.of(jsonRow);
            }
            if ("owner".equals(name)) {
                return Optional.of(ownerRow);
            }
            return Optional.empty();
        });
        when(nodeRepository.findByPath(PATH)).thenReturn(Optional.of(nodeRow));
        String[] stagedOwnerDuringWrite = new String[1];
        String[] liveOwnerDuringWrite = new String[1];
        String[] typeDuringWrite = new String[1];
        String[] jsonDuringWrite = new String[1];
        long[] liveRevisionDuringWrite = new long[1];
        long[] storedRevisionDuringWrite = new long[1];
        when(variableRepository.saveAll(any())).thenAnswer(invocation -> {
            stagedOwnerDuringWrite[0] = ownerRow.getValueJson();
            liveOwnerDuringWrite[0] = String.valueOf(stored("owner"));
            typeDuringWrite[0] = typeRow.getValueJson();
            jsonDuringWrite[0] = jsonRow.getValueJson();
            liveRevisionDuringWrite[0] = schedule.revision();
            storedRevisionDuringWrite[0] = nodeRow.getRevision();
            throw new IllegalStateException("actionJson failed");
        });
        when(objectManager.require(PATH)).thenReturn(schedule);
        doAnswer(invocation -> {
            writer.applyPreparedVariableValues(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
            return null;
        }).when(objectManager).applyPreparedVariableValues(eq(PATH), any(), eq(true));
        ObjectRevisionContext.setActor("editor");
        try {
            ScheduleObjectService schedules = new ScheduleObjectService(objectManager, structureService, new ObjectMapper());
            assertThatThrownBy(() -> schedules.storeActionPair(
                    PATH,
                    ScheduleObjectService.ACTION_WRITE_POINT,
                    "{\"objectPath\":\"root.platform.devices.demo\",\"pointId\":\"cmd\",\"fields\":{\"command\":\"show\"}}"
            ))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("actionJson failed");
        } finally {
            ObjectRevisionContext.clear();
        }

        assertThat(stagedOwnerDuringWrite[0]).contains("editor");
        assertThat(liveOwnerDuringWrite[0]).isEqualTo("kept-owner");
        assertThat(typeDuringWrite[0]).contains("write_point");
        assertThat(jsonDuringWrite[0]).contains("pointId");
        assertThat(liveRevisionDuringWrite[0]).isEqualTo(7);
        assertThat(storedRevisionDuringWrite[0]).isEqualTo(8);
        assertThat(stored("owner")).isEqualTo("kept-owner");
        assertThat(stored("actionType")).isEqualTo(ScheduleObjectService.ACTION_INVOKE_FUNCTION);
        assertThat(stored("actionJson")).isEqualTo("{}");
        assertThat(schedule.revision()).isEqualTo(7);
        assertThat(schedule.lastChangedBy()).isEqualTo("earlier");
        assertThat(schedule.lastChangedAt()).isEqualTo(changedAt);
        assertThat(schedule.getVariable("owner").orElseThrow().updatedAt()).contains(ownerUpdatedAt);
        assertThat(typeRow.getValueJson()).isEqualTo(typeJson);
        assertThat(jsonRow.getValueJson()).isEqualTo(actionJson);
        assertThat(ownerRow.getValueJson()).isEqualTo(ownerJson);
        assertThat(nodeRow.getRevision()).isEqualTo(7);
        assertThat(nodeRow.getLastChangedBy()).isEqualTo("earlier");
        assertThat(nodeRow.getLastChangedAt()).isEqualTo(changedAt);
        verify(nodeRepository, never()).save(any());
        verify(objectManager, never()).bumpRevision(any());
        verify(objectManager, never()).persistVariable(any(), any());
        verify(objectManager, never()).setSystemVariableValue(any(), any(), any());
        verify(objectManager, never()).publish(any());
    }

    @Test
    void aDifferentUsersPairWriteStoresOwnerActionAndRevisionTogether() {
        schedule.addVariable(textVariable("actionType", ScheduleObjectService.ACTION_INVOKE_FUNCTION));
        schedule.addVariable(textVariable("actionJson", "{}"));
        schedule.addVariable(textVariable("owner", "kept-owner"));
        schedule.setRevision(7);
        schedule.setLastChangedBy("earlier");

        ObjectEntityMapper realMapper = new ObjectEntityMapper(new ObjectMapper());
        ObjectVariableEntity typeRow = storedRow(realMapper, "actionType");
        ObjectVariableEntity jsonRow = storedRow(realMapper, "actionJson");
        ObjectVariableEntity ownerRow = storedRow(realMapper, "owner");
        ObjectNodeEntity nodeRow = new ObjectNodeEntity();
        nodeRow.setId(schedule.id());
        nodeRow.setPath(PATH);
        nodeRow.setRevision(7);
        nodeRow.setLastChangedBy("earlier");

        ObjectVariableService writer = writer(realMapper);
        AuthorPrincipalResolver resolver = mock(AuthorPrincipalResolver.class);
        when(resolver.currentAuthorName()).thenReturn("editor");
        @SuppressWarnings("unchecked")
        ObjectProvider<AuthorPrincipalResolver> authors = mock(ObjectProvider.class);
        when(authors.getIfAvailable()).thenReturn(resolver);
        writer.setFunctionSecurityProviders(authors, null, null);
        writer.setNodeRepository(nodeRepository);
        when(variableRepository.findByObjectPathAndName(eq(PATH), any())).thenAnswer(invocation -> switch (invocation.getArgument(1).toString()) {
            case "actionType" -> Optional.of(typeRow);
            case "actionJson" -> Optional.of(jsonRow);
            case "owner" -> Optional.of(ownerRow);
            default -> Optional.empty();
        });
        when(nodeRepository.findByPath(PATH)).thenReturn(Optional.of(nodeRow));
        when(variableRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(nodeRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(objectManager.require(PATH)).thenReturn(schedule);
        doAnswer(invocation -> {
            writer.applyPreparedVariableValues(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
            return null;
        }).when(objectManager).applyPreparedVariableValues(eq(PATH), any(), eq(true));
        ObjectRevisionContext.setActor("editor");
        try {
            ScheduleObjectService schedules = new ScheduleObjectService(objectManager, structureService, new ObjectMapper());
            schedules.storeActionPair(
                    PATH,
                    ScheduleObjectService.ACTION_WRITE_POINT,
                    "{\"objectPath\":\"root.platform.devices.demo\",\"pointId\":\"cmd\",\"fields\":{\"command\":\"show\"}}"
            );
        } finally {
            ObjectRevisionContext.clear();
        }

        assertThat(stored("owner")).isEqualTo("editor");
        assertThat(stored("actionType")).isEqualTo(ScheduleObjectService.ACTION_WRITE_POINT);
        assertThat(String.valueOf(stored("actionJson"))).contains("pointId");
        assertThat(schedule.revision()).isEqualTo(8);
        assertThat(schedule.lastChangedBy()).isEqualTo("editor");
        assertThat(typeRow.getValueJson()).contains("write_point");
        assertThat(jsonRow.getValueJson()).contains("pointId");
        assertThat(ownerRow.getValueJson()).contains("editor");
        assertThat(nodeRow.getRevision()).isEqualTo(8);
        assertThat(nodeRow.getLastChangedBy()).isEqualTo("editor");
        verify(objectManager, never()).bumpRevision(any());
        verify(objectManager, never()).setVariableValue(any(), any(), any());
        verify(variableRepository).saveAll(any());
        verify(variableRepository).flush();
        verify(nodeRepository).save(nodeRow);
    }

    @Test
    void aFlushFailureLeavesTheLiveNodeAndStoredRowsUnchanged() {
        schedule.addVariable(textVariable("actionType", ScheduleObjectService.ACTION_INVOKE_FUNCTION));
        schedule.addVariable(textVariable("actionJson", "{}"));
        schedule.addVariable(textVariable("owner", "kept-owner"));
        schedule.setRevision(7);
        schedule.setLastChangedBy("earlier");
        Instant changedAt = Instant.parse("2020-01-01T00:00:00Z");
        schedule.setLastChangedAt(changedAt);

        ObjectEntityMapper realMapper = new ObjectEntityMapper(new ObjectMapper());
        ObjectVariableEntity typeRow = storedRow(realMapper, "actionType");
        ObjectVariableEntity jsonRow = storedRow(realMapper, "actionJson");
        ObjectVariableEntity ownerRow = storedRow(realMapper, "owner");
        String typeJson = typeRow.getValueJson();
        String actionJson = jsonRow.getValueJson();
        String ownerJson = ownerRow.getValueJson();
        ObjectNodeEntity nodeRow = new ObjectNodeEntity();
        nodeRow.setId(schedule.id());
        nodeRow.setPath(PATH);
        nodeRow.setRevision(7);
        nodeRow.setLastChangedBy("earlier");
        nodeRow.setLastChangedAt(changedAt);

        ObjectVariableService writer = writer(realMapper);
        AuthorPrincipalResolver resolver = mock(AuthorPrincipalResolver.class);
        when(resolver.currentAuthorName()).thenReturn("editor");
        @SuppressWarnings("unchecked")
        ObjectProvider<AuthorPrincipalResolver> authors = mock(ObjectProvider.class);
        when(authors.getIfAvailable()).thenReturn(resolver);
        writer.setFunctionSecurityProviders(authors, null, null);
        writer.setNodeRepository(nodeRepository);
        when(variableRepository.findByObjectPathAndName(eq(PATH), any())).thenAnswer(invocation -> switch (invocation.getArgument(1).toString()) {
            case "actionType" -> Optional.of(typeRow);
            case "actionJson" -> Optional.of(jsonRow);
            case "owner" -> Optional.of(ownerRow);
            default -> Optional.empty();
        });
        when(nodeRepository.findByPath(PATH)).thenReturn(Optional.of(nodeRow));
        when(variableRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(nodeRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        String[] liveOwnerDuringFlush = new String[1];
        long[] liveRevisionDuringFlush = new long[1];
        doAnswer(invocation -> {
            liveOwnerDuringFlush[0] = String.valueOf(stored("owner"));
            liveRevisionDuringFlush[0] = schedule.revision();
            throw new IllegalStateException("flush failed");
        }).when(variableRepository).flush();
        when(objectManager.require(PATH)).thenReturn(schedule);
        doAnswer(invocation -> {
            writer.applyPreparedVariableValues(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
            return null;
        }).when(objectManager).applyPreparedVariableValues(eq(PATH), any(), eq(true));

        ScheduleObjectService schedules = new ScheduleObjectService(objectManager, structureService, new ObjectMapper());
        assertThatThrownBy(() -> schedules.storeActionPair(
                PATH,
                ScheduleObjectService.ACTION_WRITE_POINT,
                "{\"objectPath\":\"root.platform.devices.demo\",\"pointId\":\"cmd\",\"fields\":{\"command\":\"show\"}}"
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("flush failed");

        assertThat(liveOwnerDuringFlush[0]).isEqualTo("kept-owner");
        assertThat(liveRevisionDuringFlush[0]).isEqualTo(7);
        assertThat(stored("owner")).isEqualTo("kept-owner");
        assertThat(stored("actionType")).isEqualTo(ScheduleObjectService.ACTION_INVOKE_FUNCTION);
        assertThat(stored("actionJson")).isEqualTo("{}");
        assertThat(schedule.revision()).isEqualTo(7);
        assertThat(schedule.lastChangedBy()).isEqualTo("earlier");
        assertThat(schedule.lastChangedAt()).isEqualTo(changedAt);
        assertThat(typeRow.getValueJson()).isEqualTo(typeJson);
        assertThat(jsonRow.getValueJson()).isEqualTo(actionJson);
        assertThat(ownerRow.getValueJson()).isEqualTo(ownerJson);
        assertThat(nodeRow.getRevision()).isEqualTo(7);
        assertThat(nodeRow.getLastChangedBy()).isEqualTo("earlier");
        verify(variableRepository).saveAll(any());
        verify(variableRepository).flush();
        verify(nodeRepository).save(nodeRow);
        verify(objectManager, never()).publish(any());
        verify(objectManager, never()).bumpRevision(any());
    }

    @Test
    void aPreparedWriteChecksTheOwnerOnTheNodeLoadedAfterTheLocks() {
        schedule.addVariable(textVariable("actionType", ScheduleObjectService.ACTION_INVOKE_FUNCTION));
        schedule.addVariable(textVariable("actionJson", "{}"));
        schedule.addVariable(textVariable("owner", "developer"));
        Object lock = new Object();
        boolean[] replaced = {false};
        lenient().doAnswer(invocation -> {
            if (!replaced[0]) {
                replaced[0] = true;
                objectTree.delete(PATH);
                PlatformObject replacement = new PlatformObject(
                        "replacement", PATH, ObjectType.SCHEDULE, "proof", "", null);
                replacement.addVariable(textVariable("actionType", ScheduleObjectService.ACTION_INVOKE_FUNCTION));
                replacement.addVariable(textVariable("actionJson", "{}"));
                replacement.addVariable(textVariable("owner", "keeper"));
                objectTree.register(replacement);
            }
            return lock;
        }).when(objectManager).lockForVariable(any(), any());
        AuthorPrincipalResolver resolver = mock(AuthorPrincipalResolver.class);
        when(resolver.currentAuthentication()).thenReturn(mock(Authentication.class));
        when(resolver.isCallerAuthEnforced(any())).thenReturn(true);
        when(resolver.isAuthenticated(any())).thenReturn(true);
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "blocked-keeper"))
                .when(resolver).requireCanModifyOwned(eq("keeper"), any(), any());
        @SuppressWarnings("unchecked")
        ObjectProvider<AuthorPrincipalResolver> providers = mock(ObjectProvider.class);
        doReturn(resolver).when(providers).getIfAvailable();
        ObjectVariableService writer = writer(new ObjectEntityMapper(new ObjectMapper()));
        writer.setFunctionSecurityProviders(providers, null, null);
        DataSchema schema = DataSchema.builder("text").field("value", FieldType.STRING).build();

        assertThatThrownBy(() -> writer.applyPreparedVariableValues(PATH, Map.of(
                "actionType", DataRecord.single(schema, Map.of("value", ScheduleObjectService.ACTION_WRITE_POINT)),
                "actionJson", DataRecord.single(schema, Map.of("value", "{\"pointId\":\"cmd\"}"))
        ), false))
                .as("replaced=%s", replaced[0])
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("blocked-keeper");

        PlatformObject live = objectTree.require(PATH);
        assertThat(live).isNotSameAs(schedule);
        assertThat(live.getVariable("owner").orElseThrow().value().orElseThrow().firstRow().get("value"))
                .isEqualTo("keeper");
        assertThat(live.getVariable("actionType").orElseThrow().value().orElseThrow().firstRow().get("value"))
                .isEqualTo(ScheduleObjectService.ACTION_INVOKE_FUNCTION);
        verify(variableRepository, never()).saveAll(any());
    }

    @Test
    void aPreparedWriteRefusesAReadOnlyVariable() {
        DataSchema schema = DataSchema.builder("actionJson").field("value", FieldType.STRING).build();
        schedule.addVariable(textVariable("actionType", ScheduleObjectService.ACTION_INVOKE_FUNCTION));
        schedule.addVariable(new Variable(
                "actionJson",
                schema,
                true,
                false,
                DataRecord.single(schema, Map.of("value", "{}"))
        ));
        ObjectVariableService writer = writer(new ObjectEntityMapper(new ObjectMapper()));
        DataSchema typeSchema = DataSchema.builder("actionType").field("value", FieldType.STRING).build();
        Map<String, DataRecord> values = Map.of(
                "actionType", DataRecord.single(typeSchema, Map.of("value", ScheduleObjectService.ACTION_WRITE_POINT)),
                "actionJson", DataRecord.single(schema, Map.of("value", "{\"pointId\":\"cmd\"}"))
        );

        assertThatThrownBy(() -> writer.applyPreparedVariableValues(PATH, values, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Variable is read-only: actionJson");

        assertThat(stored("actionType")).isEqualTo(ScheduleObjectService.ACTION_INVOKE_FUNCTION);
        assertThat(stored("actionJson")).isEqualTo("{}");
        verify(variableRepository, never()).saveAll(any());
        verify(variableRepository, never()).flush();
        verify(objectManager, never()).publish(any());
    }

    @Test
    void aStaleExpectedRevisionConflictsAfterAConcurrentEdit() {
        schedule.addVariable(textVariable("actionType", ScheduleObjectService.ACTION_INVOKE_FUNCTION));
        schedule.addVariable(textVariable("actionJson", "{}"));
        schedule.setRevision(7);
        schedule.setLastChangedBy("earlier");
        Object lock = new Object();
        boolean[] bumped = {false};
        when(objectManager.lockForVariable(eq(PATH), any())).thenAnswer(invocation -> {
            if (!bumped[0]) {
                bumped[0] = true;
                schedule.setRevision(8);
                schedule.setLastChangedBy("other-editor");
            }
            return lock;
        });
        doAnswer(invocation -> {
            ObjectRevisionContext.RevisionExpectation expectation = ObjectRevisionContext.expectation();
            if (expectation == null || expectation.forceOverwrite() || expectation.expectedRevision() == null) {
                return null;
            }
            if (schedule.revision() != expectation.expectedRevision()) {
                throw new ObjectRevisionConflictException(
                        schedule.path(),
                        expectation.expectedRevision(),
                        schedule.revision(),
                        schedule.lastChangedBy(),
                        schedule.lastChangedAt()
                );
            }
            return null;
        }).when(objectManager).assertExpectedRevision(PATH);
        ObjectVariableService writer = writer(new ObjectEntityMapper(new ObjectMapper()));
        DataSchema schema = DataSchema.builder("text").field("value", FieldType.STRING).build();
        Map<String, DataRecord> values = Map.of(
                "actionType", DataRecord.single(schema, Map.of("value", ScheduleObjectService.ACTION_WRITE_POINT)),
                "actionJson", DataRecord.single(schema, Map.of("value", "{\"pointId\":\"cmd\"}"))
        );
        ObjectRevisionContext.setExpectation(7L, false);
        try {
            assertThatThrownBy(() -> writer.applyPreparedVariableValues(PATH, values, false))
                    .isInstanceOf(ObjectRevisionConflictException.class)
                    .hasMessage("Object revision conflict for " + PATH + ": expected 7, current 8");
        } finally {
            ObjectRevisionContext.clear();
        }

        assertThat(bumped[0]).isTrue();
        assertThat(schedule.revision()).isEqualTo(8);
        assertThat(schedule.lastChangedBy()).isEqualTo("other-editor");
        assertThat(stored("actionType")).isEqualTo(ScheduleObjectService.ACTION_INVOKE_FUNCTION);
        assertThat(stored("actionJson")).isEqualTo("{}");
        verify(variableRepository, never()).saveAll(any());
        verify(variableRepository, never()).flush();
        verify(objectManager, never()).publish(any());
    }

    @Test
    void aConcurrentSingleFieldWriteCannotOverwriteOneSideOfThePair() throws Exception {
        schedule.addVariable(textVariable("actionType", ScheduleObjectService.ACTION_INVOKE_FUNCTION));
        schedule.addVariable(textVariable("actionJson", "{}"));
        schedule.setRevision(7);
        Object lock = new Object();
        when(objectManager.lockForVariable(eq(PATH), any())).thenReturn(lock);
        doAnswer(invocation -> {
            ObjectRevisionContext.RevisionExpectation expectation = ObjectRevisionContext.expectation();
            if (expectation == null || expectation.forceOverwrite() || expectation.expectedRevision() == null) {
                return null;
            }
            if (schedule.revision() != expectation.expectedRevision()) {
                throw new ObjectRevisionConflictException(
                        schedule.path(),
                        expectation.expectedRevision(),
                        schedule.revision(),
                        schedule.lastChangedBy(),
                        schedule.lastChangedAt()
                );
            }
            return null;
        }).when(objectManager).assertExpectedRevision(PATH);
        doAnswer(invocation -> {
            PlatformObject updated = invocation.getArgument(0);
            updated.setRevision(updated.revision() + 1);
            return null;
        }).when(objectManager).bumpRevision(any());
        CountDownLatch singleHoldingLock = new CountDownLatch(1);
        CountDownLatch releaseSingle = new CountDownLatch(1);
        doAnswer(invocation -> {
            singleHoldingLock.countDown();
            try {
                if (!releaseSingle.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("single write was not released");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("single write interrupted", interrupted);
            }
            return null;
        }).when(objectManager).persistVariable(eq(PATH), any());
        ObjectVariableService writer = writer(new ObjectEntityMapper(new ObjectMapper()));
        DataSchema schema = DataSchema.builder("text").field("value", FieldType.STRING).build();
        AtomicReference<Throwable> singleError = new AtomicReference<>();
        Thread single = new Thread(() -> {
            ObjectRevisionContext.setExpectation(7L, false);
            try {
                writer.setVariableValue(
                        PATH,
                        "actionJson",
                        DataRecord.single(schema, Map.of("value", "{\"functionName\":\"other\"}"))
                );
            } catch (Throwable error) {
                singleError.set(error);
            } finally {
                ObjectRevisionContext.clear();
            }
        });
        single.start();
        if (!singleHoldingLock.await(5, TimeUnit.SECONDS)) {
            releaseSingle.countDown();
            single.join(1000);
            throw new AssertionError("single write did not reach persist while holding the lock", singleError.get());
        }
        AtomicReference<Throwable> pairError = new AtomicReference<>();
        Thread pair = new Thread(() -> {
            ObjectRevisionContext.setExpectation(7L, false);
            try {
                writer.applyPreparedVariableValues(PATH, Map.of(
                        "actionType", DataRecord.single(schema, Map.of("value", ScheduleObjectService.ACTION_WRITE_POINT)),
                        "actionJson", DataRecord.single(schema, Map.of("value", "{\"pointId\":\"cmd\"}"))
                ), false);
            } catch (Throwable error) {
                pairError.set(error);
            } finally {
                ObjectRevisionContext.clear();
            }
        });
        pair.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (pair.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(pair.getState()).isEqualTo(Thread.State.BLOCKED);
        releaseSingle.countDown();
        single.join(5000);
        pair.join(5000);
        assertThat(single.isAlive()).isFalse();
        assertThat(pair.isAlive()).isFalse();
        assertThat(singleError.get()).isNull();
        assertThat(pairError.get())
                .isInstanceOf(ObjectRevisionConflictException.class)
                .hasMessage("Object revision conflict for " + PATH + ": expected 7, current 8");
        assertThat(stored("actionJson")).isEqualTo("{\"functionName\":\"other\"}");
        assertThat(stored("actionType")).isEqualTo(ScheduleObjectService.ACTION_INVOKE_FUNCTION);
        assertThat(schedule.revision()).isEqualTo(8);
        verify(variableRepository, never()).saveAll(any());
        verify(variableRepository, never()).flush();
    }

    @Test
    void concurrentSingleFieldWritesCannotStoreAnInconsistentActionPair() throws Exception {
        schedule.addVariable(textVariable("actionType", ""));
        schedule.addVariable(textVariable("actionJson", "{}"));
        CountDownLatch typeEntered = new CountDownLatch(1);
        CountDownLatch releaseType = new CountDownLatch(1);
        doAnswer(invocation -> {
            typeEntered.countDown();
            try {
                if (!releaseType.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("actionType write was not released");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("actionType write interrupted", interrupted);
            }
            return null;
        }).when(objectManager).persistVariable(eq(PATH), any());
        doAnswer(invocation -> {
            PlatformObject updated = invocation.getArgument(0);
            updated.setRevision(updated.revision() + 1);
            return null;
        }).when(objectManager).bumpRevision(any());
        when(mapper.auditDiff(any(), any())).thenReturn("{}");
        DataSchema schema = DataSchema.builder("text").field("value", FieldType.STRING).build();
        AtomicReference<Throwable> typeError = new AtomicReference<>();
        Thread typeWrite = new Thread(() -> {
            try {
                variableService.setVariableValue(
                        PATH,
                        "actionType",
                        DataRecord.single(schema, Map.of("value", ScheduleObjectService.ACTION_WRITE_POINT))
                );
            } catch (Throwable error) {
                typeError.set(error);
            }
        });
        typeWrite.start();
        if (!typeEntered.await(5, TimeUnit.SECONDS)) {
            releaseType.countDown();
            typeWrite.join(1000);
            throw new AssertionError("actionType write did not reach persist", typeError.get());
        }
        AtomicReference<Throwable> jsonError = new AtomicReference<>();
        Thread jsonWrite = new Thread(() -> {
            try {
                variableService.setVariableValue(
                        PATH,
                        "actionJson",
                        DataRecord.single(schema, Map.of(
                                "value",
                                "{\"objectPath\":\"root.platform.devices.demo\",\"functionName\":\"tick\"}"
                        ))
                );
            } catch (Throwable error) {
                jsonError.set(error);
            }
        });
        jsonWrite.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (jsonWrite.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(jsonWrite.getState()).isEqualTo(Thread.State.BLOCKED);
        releaseType.countDown();
        typeWrite.join(5000);
        jsonWrite.join(5000);
        assertThat(typeWrite.isAlive()).isFalse();
        assertThat(jsonWrite.isAlive()).isFalse();
        assertThat(typeError.get()).isNull();
        assertThat(jsonError.get())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("actionJson does not match actionType write_point");
        assertThat(stored("actionType")).isEqualTo(ScheduleObjectService.ACTION_WRITE_POINT);
        assertThat(stored("actionJson")).isEqualTo("{}");
    }

    @Test
    void aSystemActionWriteAndAUserPairWriteSerialize() throws Exception {
        schedule.addVariable(textVariable("actionType", ""));
        schedule.addVariable(textVariable("actionJson", "{}"));
        CountDownLatch systemEntered = new CountDownLatch(1);
        CountDownLatch releaseSystem = new CountDownLatch(1);
        when(variableRepository.findByObjectPathAndName(eq(PATH), any())).thenAnswer(invocation -> {
            ObjectVariableEntity entity = new ObjectVariableEntity();
            entity.setId(1L);
            entity.setName(invocation.getArgument(1));
            return Optional.of(entity);
        });
        when(variableRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
        doAnswer(invocation -> {
            systemEntered.countDown();
            try {
                if (!releaseSystem.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("system write was not released");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("system write interrupted", interrupted);
            }
            return null;
        }).when(objectManager).persistVariable(eq(PATH), any());
        DataSchema schema = DataSchema.builder("text").field("value", FieldType.STRING).build();
        AtomicReference<Throwable> systemError = new AtomicReference<>();
        Thread systemWrite = new Thread(() -> {
            try {
                variableService.setSystemVariableValue(
                        PATH,
                        "actionType",
                        DataRecord.single(schema, Map.of("value", ScheduleObjectService.ACTION_WRITE_POINT))
                );
            } catch (Throwable error) {
                systemError.set(error);
            }
        });
        systemWrite.start();
        if (!systemEntered.await(5, TimeUnit.SECONDS)) {
            releaseSystem.countDown();
            systemWrite.join(1000);
            throw new AssertionError("system write did not reach persist", systemError.get());
        }
        AtomicReference<Throwable> pairError = new AtomicReference<>();
        Thread pairWrite = new Thread(() -> {
            try {
                variableService.applyPreparedVariableValues(PATH, Map.of(
                        "actionType", DataRecord.single(schema, Map.of("value", ScheduleObjectService.ACTION_INVOKE_FUNCTION)),
                        "actionJson", DataRecord.single(schema, Map.of("value", "{}"))
                ), false);
            } catch (Throwable error) {
                pairError.set(error);
            }
        });
        pairWrite.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (pairWrite.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(pairWrite.getState()).isEqualTo(Thread.State.BLOCKED);
        releaseSystem.countDown();
        systemWrite.join(5000);
        pairWrite.join(5000);
        assertThat(systemWrite.isAlive()).isFalse();
        assertThat(pairWrite.isAlive()).isFalse();
        assertThat(systemError.get()).isNull();
        assertThat(pairError.get()).isNull();
        assertThat(stored("actionType")).isEqualTo(ScheduleObjectService.ACTION_INVOKE_FUNCTION);
        assertThat(stored("actionJson")).isEqualTo("{}");
    }

    private ObjectVariableService writer(ObjectEntityMapper realMapper) {
        return new ObjectVariableService(
                objectManager,
                variableRepository,
                realMapper,
                telemetryPolicyService,
                javaFunctionRuntimeService,
                new FunctionScriptValidator(new ObjectMapper()),
                null,
                null
        );
    }

    private ObjectVariableEntity storedRow(ObjectEntityMapper realMapper, String name) {
        ObjectVariableEntity entity = new ObjectVariableEntity();
        entity.setId(name.hashCode() & 0xffffL);
        realMapper.copyVariableFields(entity, PATH, schedule.getVariable(name).orElseThrow());
        return entity;
    }

    private static Variable textVariable(String name, String value) {
        DataSchema schema = DataSchema.builder(name).field("value", FieldType.STRING).build();
        return new Variable(name, schema, true, true, DataRecord.single(schema, Map.of("value", value)));
    }

    private Object stored(String name) {
        return schedule.getVariable(name).orElseThrow().value().orElseThrow().firstRow().get("value");
    }

    private static PlatformRoleStore.PlatformRole role(String name) {
        Instant now = Instant.parse("2026-12-03T00:00:00Z");
        return new PlatformRoleStore.PlatformRole(name, name, "", true, null, now, now);
    }
}
