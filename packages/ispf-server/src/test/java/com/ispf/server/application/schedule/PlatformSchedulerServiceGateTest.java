package com.ispf.server.application.schedule;

import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.config.ClusterProperties;
import com.ispf.server.driver.DriverRuntimeService;
import com.ispf.server.function.FunctionInvocationScope;
import com.ispf.server.function.FunctionService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.PlatformLeaderLockService;
import com.ispf.server.schedule.ScheduleObjectService;
import com.ispf.server.schedule.ScheduleObjectService.ScheduleDefinition;
import com.ispf.server.api.dto.DataRecordPayloadRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PlatformSchedulerServiceGateTest {

    @Mock
    JdbcTemplate jdbcTemplate;
    @Mock
    FunctionService functionService;
    @Mock
    DriverRuntimeService driverRuntimeService;
    @Mock
    PlatformLeaderLockService leaderLockService;
    @Mock
    ScheduleObjectService scheduleObjectService;
    @Mock
    ClusterProperties clusterProperties;
    @Mock
    ObjectManager objectManager;

    private PlatformSchedulerService scheduler;
    private ObjectTree objectTree;

    @BeforeEach
    void setUp() {
        objectTree = new ObjectTree();
        lenient().when(objectManager.tree()).thenReturn(objectTree);
        lenient().when(scheduleObjectService.pathForScheduleId(anyString()))
                .thenAnswer(invocation -> "root.platform.schedules." + invocation.getArgument(0));
        scheduler = new PlatformSchedulerService(
                jdbcTemplate,
                functionService,
                driverRuntimeService,
                new ObjectMapper(),
                leaderLockService,
                scheduleObjectService,
                clusterProperties,
                objectManager
        );
    }

    @Test
    void disableStopsALegacyRowThatWouldRunOnceTheTreeScheduleIsGone() {
        when(scheduleObjectService.listEnabled()).thenReturn(List.of());
        when(jdbcTemplate.queryForList("SELECT * FROM platform_schedules WHERE enabled = ?", true))
                .thenReturn(List.of(dueLegacyRow("fleet-tick", null)));
        objectTree.register(new PlatformObject(
                "fleet-tick", "root.platform.schedules.fleet-tick", ObjectType.SCHEDULE, "fleet-tick", "", null));

        scheduler.tickSchedules();
        verify(functionService, never()).invoke(anyString(), anyString(), any(DataRecordPayloadRequest.class));

        objectTree.delete("root.platform.schedules.fleet-tick");
        scheduler.tickSchedules();
        verify(functionService).invoke(eq("objects.a"), eq("run"), any(DataRecordPayloadRequest.class));

        scheduler.disable("fleet-tick");
        verify(jdbcTemplate).update(
                "UPDATE platform_schedules SET enabled = ? WHERE schedule_id = ? AND 1 = 1",
                false,
                "fleet-tick"
        );
    }

    @Test
    void disableDoesNotTouchAnotherTenantsRow() {
        ObjectTreeTenantContext.runWithTenant("acme", () -> scheduler.disable("fleet-tick"));

        verify(jdbcTemplate).update(
                "UPDATE platform_schedules SET enabled = ? WHERE schedule_id = ? AND tenant_id = ?",
                false,
                "fleet-tick",
                "acme"
        );
    }

    @Test
    void tickSkipsWhenObjectTreeNotReady() {
        when(clusterProperties.isSchedulerActive()).thenReturn(true);
        when(objectManager.isInitialized()).thenReturn(false);

        scheduler.tick();

        verify(leaderLockService, never()).runIfLeader(any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void dueReportQueuesForTheStoredOwnerAndDoesNotRunInline() {
        var task = org.mockito.Mockito.mock(com.ispf.server.report.ScheduledReportJobs.class);
        org.springframework.beans.factory.ObjectProvider<com.ispf.server.report.ScheduledReportJobs> provider =
                org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getObject()).thenReturn(task);
        scheduler.setScheduledReports(provider);
        String ref = "root.platform.schedules.shift";
        String action = "{\"objectPath\":\"root.platform.reports.shift\"}";
        var schedule = new ScheduleDefinition(ref, "shift", true, 60000L, null, null,
                "archive_report", action, null, null, "Ana");
        when(scheduleObjectService.listEnabled()).thenReturn(List.of(schedule));
        when(jdbcTemplate.queryForList("SELECT * FROM platform_schedules WHERE enabled = ?", true)).thenReturn(List.of());
        scheduler.tickSchedules();
        verify(task).enqueue(eq(ref), eq(schedule.generation()), isNull(), any(), eq("Ana"), eq(Map.of("objectPath", "root.platform.reports.shift")));
        verify(scheduleObjectService).recordTick(eq(ref), any(), isNull());
        org.mockito.Mockito.verifyNoInteractions(functionService, driverRuntimeService);
    }

    @Test
    void emptyReportActionsAdvanceWithoutQueueing() {
        var empty = new ScheduleDefinition("root.empty", "empty", true, 60000L, null, null,
                "archive_report", "{}", null, null, "Ana");
        var blank = new ScheduleDefinition("root.blank", "blank", true, 60000L, null, null,
                "archive_report", "  ", null, null, "Ana");
        when(scheduleObjectService.listEnabled()).thenReturn(List.of(empty, blank));
        when(jdbcTemplate.queryForList("SELECT * FROM platform_schedules WHERE enabled = ?", true)).thenReturn(List.of());
        scheduler.tickSchedules();
        verify(scheduleObjectService).recordTick(eq(empty.path()), any(), isNull());
        verify(scheduleObjectService).recordTick(eq(blank.path()), any(), isNull());
    }

    @Test
    void failedTreeScheduleRecordsErrorWithoutAdvancingLastTick() {
        ScheduleDefinition schedule = new ScheduleDefinition(
                "schedules.demo",
                "demo",
                true,
                60_000L,
                null,
                null,
                "invoke_function",
                "{\"objectPath\":\"objects.a\",\"functionName\":\"run\",\"input\":{\"k\":\"v\"}}",
                null,
                null
        );
        when(scheduleObjectService.listEnabled()).thenReturn(List.of(schedule));
        when(jdbcTemplate.queryForList("SELECT * FROM platform_schedules WHERE enabled = ?", true))
                .thenReturn(List.of());
        when(functionService.invoke(anyString(), anyString(), any(DataRecordPayloadRequest.class)))
                .thenThrow(new IllegalStateException("boom"));

        scheduler.tickSchedules();

        verify(scheduleObjectService).recordError("schedules.demo", "boom");
        verify(scheduleObjectService, never()).recordTick(any(), any(), any());
    }

    @Test
    void successfulTreeScheduleAdvancesLastTick() {
        ScheduleDefinition schedule = new ScheduleDefinition(
                "schedules.demo",
                "demo",
                true,
                60_000L,
                null,
                null,
                "invoke_function",
                "{\"objectPath\":\"objects.a\",\"functionName\":\"run\",\"input\":{\"k\":\"v\"}}",
                null,
                null
        );
        when(scheduleObjectService.listEnabled()).thenReturn(List.of(schedule));
        when(jdbcTemplate.queryForList("SELECT * FROM platform_schedules WHERE enabled = ?", true))
                .thenReturn(List.of());

        scheduler.tickSchedules();

        ArgumentCaptor<DataRecordPayloadRequest> payloadCaptor =
                ArgumentCaptor.forClass(DataRecordPayloadRequest.class);
        ArgumentCaptor<Instant> tickCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(functionService).invoke(eq("objects.a"), eq("run"), payloadCaptor.capture());
        verify(scheduleObjectService).recordTick(eq("schedules.demo"), tickCaptor.capture(), isNull());
        verify(scheduleObjectService, never()).recordError(any(), any());

        Map<String, Object> row = payloadCaptor.getValue().rows().getFirst();
        assertThat(row.get("k")).isEqualTo("v");
        assertThat(row.get("idempotencyKey"))
                .isEqualTo(PlatformSchedulerService.perTickIdempotencyKey("schedules.demo", tickCaptor.getValue()));
    }

    @Test
    void invokeFunctionWithoutActionInputStillSuppliesPerTickKey() {
        ScheduleDefinition schedule = new ScheduleDefinition(
                "schedules.demo",
                "demo",
                true,
                60_000L,
                null,
                null,
                "invoke_function",
                "{\"objectPath\":\"objects.a\",\"functionName\":\"run\"}",
                null,
                null
        );
        when(scheduleObjectService.listEnabled()).thenReturn(List.of(schedule));
        when(jdbcTemplate.queryForList("SELECT * FROM platform_schedules WHERE enabled = ?", true))
                .thenReturn(List.of());

        scheduler.tickSchedules();

        ArgumentCaptor<DataRecordPayloadRequest> payloadCaptor =
                ArgumentCaptor.forClass(DataRecordPayloadRequest.class);
        ArgumentCaptor<Instant> tickCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(functionService).invoke(eq("objects.a"), eq("run"), payloadCaptor.capture());
        verify(scheduleObjectService).recordTick(eq("schedules.demo"), tickCaptor.capture(), isNull());

        Map<String, Object> row = payloadCaptor.getValue().rows().getFirst();
        assertThat(row).containsOnlyKeys("idempotencyKey");
        assertThat(row.get("idempotencyKey"))
                .isEqualTo(PlatformSchedulerService.perTickIdempotencyKey("schedules.demo", tickCaptor.getValue()));
    }

    @Test
    void failedLegacyScheduleRecordsErrorWithoutAdvancingLastTick() {
        when(scheduleObjectService.listEnabled()).thenReturn(List.of());
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("schedule_id", "legacy-1");
        row.put("interval_ms", 60_000L);
        row.put("last_tick_at", Timestamp.from(Instant.now().minusSeconds(3600)));
        row.put("action_type", "invoke_function");
        row.put("action_json", "{\"objectPath\":\"objects.a\",\"functionName\":\"run\",\"input\":{\"k\":\"v\"}}");
        when(jdbcTemplate.queryForList("SELECT * FROM platform_schedules WHERE enabled = ?", true))
                .thenReturn(List.of(row));
        when(functionService.invoke(anyString(), anyString(), any(DataRecordPayloadRequest.class)))
                .thenThrow(new IllegalStateException("boom"));

        scheduler.tickSchedules();

        verify(jdbcTemplate).update(
                eq("UPDATE platform_schedules SET last_error = ? WHERE schedule_id = ?"),
                eq("boom"),
                eq("legacy-1")
        );
        verify(jdbcTemplate, never()).update(contains("last_tick_at"), any(), any());
    }

    @Test
    void tenantLegacyScheduleRunsInItsTenantScopeWithoutSystemTrust() {
        AtomicReference<ObjectTreeTenantContext.Scope> scope = new AtomicReference<>();
        AtomicBoolean trusted = new AtomicBoolean(true);
        captureInvocationContext(scope, trusted);
        when(jdbcTemplate.queryForList("SELECT * FROM platform_schedules WHERE enabled = ?", true))
                .thenReturn(List.of(dueLegacyRow("tenant-tick", "acme")));

        scheduler.tickSchedules();

        assertThat(scope.get()).isEqualTo(ObjectTreeTenantContext.Scope.tenant("acme"));
        assertThat(trusted).isFalse();
    }

    @Test
    void platformLegacyScheduleRunsInGlobalPlatformScopeWithoutSystemTrust() {
        AtomicReference<ObjectTreeTenantContext.Scope> scope = new AtomicReference<>();
        AtomicBoolean trusted = new AtomicBoolean(true);
        captureInvocationContext(scope, trusted);
        when(jdbcTemplate.queryForList("SELECT * FROM platform_schedules WHERE enabled = ?", true))
                .thenReturn(List.of(dueLegacyRow("platform-tick", null)));

        scheduler.tickSchedules();

        assertThat(scope.get()).isEqualTo(ObjectTreeTenantContext.Scope.globalPlatform());
        assertThat(trusted).isFalse();
    }

    private void captureInvocationContext(
            AtomicReference<ObjectTreeTenantContext.Scope> scope,
            AtomicBoolean trusted
    ) {
        when(scheduleObjectService.listEnabled()).thenReturn(List.of());
        when(functionService.invoke(anyString(), anyString(), any(DataRecordPayloadRequest.class)))
                .thenAnswer(invocation -> {
                    scope.set(ObjectTreeTenantContext.current());
                    trusted.set(FunctionInvocationScope.isSystemTrusted());
                    return null;
                });
    }

    private static Map<String, Object> dueLegacyRow(String scheduleId, String tenantId) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("schedule_id", scheduleId);
        row.put("interval_ms", 60_000L);
        row.put("last_tick_at", Timestamp.from(Instant.now().minusSeconds(3600)));
        row.put("action_type", "invoke_function");
        row.put("action_json", "{\"objectPath\":\"objects.a\",\"functionName\":\"run\"}");
        row.put("tenant_id", tenantId);
        return row;
    }

    @Test
    void tickSkipsLegacyRowWhenTreeScheduleOwnsSameId() {
        when(scheduleObjectService.listEnabled()).thenReturn(List.of());
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("schedule_id", "fleet-tick");
        row.put("interval_ms", 1_000L);
        row.put("last_tick_at", Timestamp.from(Instant.now().minusSeconds(3600)));
        row.put("action_type", "invoke_function");
        row.put("action_json", "{\"objectPath\":\"objects.a\",\"functionName\":\"run\"}");
        when(jdbcTemplate.queryForList("SELECT * FROM platform_schedules WHERE enabled = ?", true))
                .thenReturn(List.of(row));
        objectTree.register(new PlatformObject(
                "fleet-tick",
                "root.platform.schedules.fleet-tick",
                ObjectType.SCHEDULE,
                "fleet-tick",
                "",
                null
        ));

        scheduler.tickSchedules();

        verify(functionService, never()).invoke(anyString(), anyString(), any(DataRecordPayloadRequest.class));
        verify(jdbcTemplate, never()).update(contains("last_tick_at"), any(), any());
    }

    @Test
    void missingLastTickVariableDoesNotSkipLegacySchedules() {
        String copyPath = "root.platform.applications.demo.schedules.copy";
        ScheduleDefinition copy = new ScheduleDefinition(
                copyPath,
                "copy",
                true,
                60_000L,
                "",
                "UTC",
                "invoke_function",
                "{}",
                null,
                null
        );
        when(scheduleObjectService.listEnabled()).thenReturn(List.of(copy));
        when(jdbcTemplate.queryForList("SELECT * FROM platform_schedules WHERE enabled = ?", true))
                .thenReturn(List.of(dueLegacyRow("legacy-only", null)));
        doThrow(new IllegalArgumentException("Unknown variable: lastTickAt"))
                .when(scheduleObjectService)
                .recordTick(eq(copyPath), any(), isNull());
        doThrow(new IllegalArgumentException("Unknown variable: lastError"))
                .when(scheduleObjectService)
                .recordError(eq(copyPath), eq("Unknown variable: lastTickAt"));

        scheduler.tickSchedules();

        verify(functionService).invoke(eq("objects.a"), eq("run"), any(DataRecordPayloadRequest.class));
        verify(jdbcTemplate).update(contains("last_tick_at"), any(Timestamp.class), eq("legacy-only"));
    }

    @Test
    void emptyActionTickDoesNotFailOrRecordLastError() {
        when(jdbcTemplate.queryForList("SELECT * FROM platform_schedules WHERE enabled = ?", true))
                .thenReturn(List.of());
        for (String actionJson : List.of("", "{}")) {
            ScheduleDefinition schedule = new ScheduleDefinition(
                    "root.platform.schedules.idle",
                    "idle",
                    true,
                    60_000L,
                    "",
                    "UTC",
                    "",
                    actionJson,
                    null,
                    null
            );
            when(scheduleObjectService.listEnabled()).thenReturn(List.of(schedule));

            scheduler.tickSchedules();

            verify(functionService, never()).invoke(anyString(), anyString(), any(DataRecordPayloadRequest.class));
            verify(scheduleObjectService, never()).recordError(any(), any());
            verify(scheduleObjectService).recordTick(eq("root.platform.schedules.idle"), any(), isNull());
            org.mockito.Mockito.clearInvocations(functionService, scheduleObjectService);
        }
    }

    @Test
    void exceptionTextKeepsTheTypeWhenTheMessageIsMissing() {
        assertThat(PlatformSchedulerService.exceptionText(new NullPointerException()))
                .isEqualTo("NullPointerException");
        assertThat(PlatformSchedulerService.exceptionText(new IllegalArgumentException("Unknown variable: lastTickAt")))
                .isEqualTo("IllegalArgumentException: Unknown variable: lastTickAt");
    }

    @Test
    void blankScheduleActionIsNotATick() {
        ObjectMapper mapper = new ObjectMapper();
        assertThat(PlatformSchedulerService.hasNoScheduleAction(mapper, "")).isTrue();
        assertThat(PlatformSchedulerService.hasNoScheduleAction(mapper, "{}")).isTrue();
        assertThat(PlatformSchedulerService.hasNoScheduleAction(mapper, "{\"objectPath\":\"\",\"functionName\":\"\"}")).isTrue();
        assertThat(PlatformSchedulerService.hasNoScheduleAction(mapper, "{")).isFalse();
        assertThat(PlatformSchedulerService.hasNoScheduleAction(
                mapper,
                "{\"objectPath\":\"root.demo\",\"functionName\":\"tick\"}"
        )).isFalse();
    }
}
