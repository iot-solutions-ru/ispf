package com.ispf.server.report;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableMemberAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReportArchiveTest {
    private static final String PATH = "root.platform.reports.shift";
    private final ReportService reports = mock(ReportService.class);
    private final ReportService.ReportView view = mock(ReportService.ReportView.class);
    private final ObjectAccessService access = mock(ObjectAccessService.class);
    private final VariableMemberAccessService variables = mock(VariableMemberAccessService.class);
    private final UsernamePasswordAuthenticationToken user = UsernamePasswordAuthenticationToken.authenticated("Ana", null, List.of());
    private final Map<String, Object> result = Map.of("path", PATH, "title", "Shift", "rowCount", 1,
            "truncated", true, "rows", List.of(Map.of("value", new BigDecimal("123.4501"))),
            "columns", List.of(Map.of("field", "value", "label", "Value")));
    private JdbcTemplate jdbc;
    private ReportArchive archive;

    @BeforeEach
    void prepare() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/postgresql/V109__report_archive.sql")).execute(ds);
        jdbc = new JdbcTemplate(ds);
        archive = new ReportArchive(jdbc, new ObjectMapper(), reports, access, variables, new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()), 2, 4096);
        when(reports.getReport(PATH)).thenReturn(view);
        when(view.path()).thenReturn(PATH);
        when(view.dataSourcePath()).thenReturn("root.platform.data-sources.demo");
        when(reports.runForArchive(eq(view), anyMap(), any())).thenReturn(result);
    }

    @Test
    void scheduledQueueReusesOnePeriodAndOneFileEvenAfterDeliveryFailure() {
        jdbc.execute("""
                CREATE TABLE platform_jobs (
                    job_id UUID PRIMARY KEY, job_type VARCHAR, status VARCHAR, priority INT,
                    payload VARCHAR, result VARCHAR, error_message VARCHAR, holder_id VARCHAR,
                    created_at TIMESTAMP, started_at TIMESTAMP, completed_at TIMESTAMP, expires_at TIMESTAMP,
                    created_by VARCHAR, progress_pct DOUBLE, progress_message VARCHAR,
                    cancel_requested BOOLEAN DEFAULT FALSE, attempt_id VARCHAR)
                """);
        var dialect = mock(com.ispf.server.relational.RelationalDialect.class);
        when(dialect.queuedPlatformJobSelectSql()).thenReturn("SELECT job_id FROM platform_jobs WHERE status = ?");
        var queue = new com.ispf.server.platform.PlatformJobService(jdbc, new ObjectMapper(),
                mock(com.ispf.server.config.ClusterProperties.class), mock(com.ispf.server.config.NatsProperties.class), dialect);
        var authors = mock(com.ispf.server.security.AuthorPrincipalResolver.class);
        when(authors.currentAuthentication()).thenReturn(user);
        when(authors.resolveAuthorPrincipal(user.getName(), PATH)).thenReturn(user);
        doAnswer(call -> ((java.util.function.Supplier<?>) call.getArgument(2)).get())
                .when(authors).supplyWithPrincipal(eq(user), eq(PATH), any());
        var relay = mock(com.ispf.server.notification.NotificationDispatchService.class);
        doThrow(new IllegalStateException("relay offline")).doNothing().when(relay).sendWebhook(anyString(), anyMap());
        var exports = mock(ReportExportService.class);
        var file = new ReportExportService.ExportedFile(new byte[]{1, 2, 3}, "shift.xlsx", "application/octet-stream");
        when(exports.exportArchived(eq(PATH), eq(ReportExportFormat.XLSX), anyMap())).thenReturn(file);
        var worker = new ScheduledReportJobs(queue, archive, exports, authors,
                mock(com.ispf.server.tenant.TenantScopeService.class), relay, "https://relay.invalid/test");
        var now = java.time.Instant.parse("2026-01-01T10:05:00Z");
        var action = Map.of("objectPath", PATH, "notify", true, "periodMinutes", 60,
                "parameters", Map.of("from", "$periodStart", "until", "$periodEnd"));
        UUID id = worker.enqueue("shift", "first", null, now, user.getName(), action);
        assertEquals(id, worker.enqueue("shift", "first", now, now.plusSeconds(5), user.getName(), action));
        var job = queue.claimNextJob().orElseThrow();
        assertTrue(queue.claimNextJob().isEmpty());
        assertEquals(Map.of("from", "2026-01-01T09:00:00Z", "until", "2026-01-01T10:00:00Z"),
                job.payload().get("parameters"));
        var request = new com.ispf.server.spi.PlatformJobExecutor.JobRequest(id, job.jobType(), job.payload());
        var failure = assertThrows(IllegalStateException.class, () -> worker.execute(request));
        assertEquals("relay offline", failure.getMessage());
        assertEquals(id.toString(), archive.list(PATH, user).getFirst().id());
        worker.send(PATH, id, user);
        assertEquals(true, worker.execute(request).get("notified"));
        assertArrayEquals(file.content(), archive.export(PATH, id, user, ReportExportFormat.XLSX, exports).content());
        verify(reports, times(1)).runForArchive(eq(view), anyMap(), any());
        verify(exports, times(1)).exportArchived(eq(PATH), eq(ReportExportFormat.XLSX), anyMap());
        verify(relay, times(3)).sendWebhook(anyString(), argThat(body -> id.toString().equals(body.get("archiveId"))
                && !body.containsKey("parameters") && !body.containsKey("rows")));
        assertNotEquals(id, worker.enqueue("shift", "first", now, now.plusSeconds(3600), user.getName(), action));
        assertNotEquals(id, worker.enqueue("shift", "recreated", null, now, user.getName(), action));
        ObjectTreeTenantContext.runWithScope(ObjectTreeTenantContext.Scope.tenant("other"), () -> {
            assertThrows(AccessDeniedException.class, () ->
                    worker.enqueue("shift", "first", null, now, user.getName(), action));
            var admin = UsernamePasswordAuthenticationToken.authenticated(user.getName(), null,
                    List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_admin")));
            when(authors.currentAuthentication()).thenReturn(admin);
            assertNotEquals(id, worker.enqueue("shift", "first", null, now, user.getName(), action));
        });
        when(authors.resolveAuthorPrincipal(user.getName(), PATH)).thenReturn(null);
        assertThrows(AccessDeniedException.class, () -> worker.execute(request));
    }

    @Test
    void conversionFailureKeepsTheSnapshotAndRetryUsesTheOriginalRows() {
        var exports = mock(ReportExportService.class);
        when(exports.exportArchived(eq(PATH), eq(ReportExportFormat.PDF), anyMap()))
                .thenThrow(new IllegalStateException("converter unavailable"))
                .thenReturn(new ReportExportService.ExportedFile(new byte[]{1}, "shift.pdf", "application/pdf"));
        var id = UUID.randomUUID();
        assertThrows(IllegalStateException.class, () -> archive.scheduled(PATH, id, user, Map.of(),
                ReportExportFormat.PDF, false, exports));
        assertEquals(1, archive.list(PATH, user).size());
        archive.retryExport(PATH, id, user, exports);
        assertArrayEquals(new byte[]{1}, archive.export(PATH, id, user, ReportExportFormat.PDF, exports).content());
        verify(reports, times(1)).runForArchive(eq(view), anyMap(), any());
        assertThrows(IllegalArgumentException.class, () -> archive.readyForDelivery(PATH, id, user));
    }

    @Test
    void shiftWindowsUseTheCompletedPeriodWithAnExplicitUtcOffset() {
        var action = ScheduledReportAction.parse(Map.of("objectPath", PATH, "periodMinutes", 720, "offsetMinutes", 300,
                "parameters", Map.of("from", "$periodStart", "to", "$periodEnd", "station", "A")));
        var start = java.time.Instant.parse("2026-01-01T05:00:00Z");
        assertEquals(Map.of("from", "2025-12-31T17:00:00Z", "to", "2026-01-01T05:00:00Z", "station", "A"),
                action.resolved(start.plusSeconds(300)));
        assertEquals(start.toEpochMilli(), action.end(start));
        assertThrows(IllegalArgumentException.class, () -> ScheduledReportAction.parse(
                Map.of("objectPath", PATH, "periodMinutes", 30, "offsetMinutes", 30)));
    }

    @Test
    void rejectsUnsupportedDeliverySettings() {
        assertThrows(IllegalArgumentException.class, () -> ScheduledReportAction.parse(Map.of("objectPath", PATH, "url", "external")));
        assertThrows(IllegalArgumentException.class, () -> ScheduledReportAction.parse(Map.of("objectPath", PATH, "format", "docx")));
        assertThrows(IllegalArgumentException.class, () -> ScheduledReportAction.parse(Map.of("objectPath", PATH,
                "parameters", Map.of("until", "$periodEnd"))));
    }

    @Test
    void storesOneRunAndExportsWithoutRerunning() {
        var entry = archive.create(PATH, Map.of("status", "online"), user);
        assertEquals(172800000L, entry.expiresAt() - entry.createdAt());
        assertEquals(List.of(entry), archive.list(PATH, user));
        var data = archive.read(PATH, UUID.fromString(entry.id()), user);
        assertEquals(result, data);
        var exports = new ReportExportService(reports, mock(ReportTemplateStore.class),
                mock(LibreOfficeDocumentConverter.class), mock(ReportTemplateRouter.class));
        assertTrue(exports.exportArchived(PATH, ReportExportFormat.XLSX, data).content().length > 0);
        assertTrue(new String(exports.exportArchived(PATH, ReportExportFormat.CSV, data).content(), java.nio.charset.StandardCharsets.UTF_8).contains("123.4501"));
        verify(reports).runForArchive(eq(view), eq(Map.of("status", "online")), any());
        verify(reports, never()).run(anyString(), anyMap());
    }

    @Test
    void keepsJdbcValuesAndExactFloatingPointExports() {
        var row = Map.<String, Object>of("ts", java.sql.Timestamp.valueOf("2026-01-19 12:13:14.123456"),
                "d", java.sql.Date.valueOf("2026-01-19"), "t", java.sql.Time.valueOf("12:13:14"),
                "fraction", 1.0 / 3, "ratio", 0.1f, "price", new BigDecimal("0.1000"), "data", new byte[]{1, 2});
        var normalized = ReportSqlQuery.normalizeRowKeys(List.of(row));
        assertEquals("AQI=", normalized.getFirst().get("data"));
        var live = Map.<String, Object>of("path", PATH, "rowCount", 1, "rows", normalized,
                "columns", row.keySet().stream().map(key -> Map.of("field", key, "label", key)).toList());
        when(reports.runForArchive(eq(view), anyMap(), any())).thenReturn(live);
        var id = UUID.fromString(archive.create(PATH, Map.of(), user).id());
        var stored = archive.read(PATH, id, user);
        assertEquals(live, stored);
        assertArrayEquals(ReportTableExport.toCsv(live), ReportTableExport.toCsv(stored));
    }

    @Test
    void isolatesUsersTenantsAndSources() {
        UUID id = UUID.fromString(archive.create(PATH, Map.of(), user).id());
        var other = UsernamePasswordAuthenticationToken.authenticated("ana", null, List.of());
        assertTrue(archive.list(PATH, other).isEmpty());
        assertThrows(ResponseStatusException.class, () -> archive.read(PATH, id, other));
        assertThrows(AccessDeniedException.class, () -> archive.list(PATH, null));
        ObjectTreeTenantContext.runWithScope(ObjectTreeTenantContext.Scope.tenant("other"),
                () -> assertTrue(archive.list(PATH, user).isEmpty()));
        doThrow(AccessDeniedException.class).when(access).requireRead("root.platform.data-sources.demo", user);
        assertThrows(AccessDeniedException.class, () -> archive.read(PATH, id, user));
        when(view.dataSourcePath()).thenReturn("root.platform.data-sources.changed");
        assertThrows(ResponseStatusException.class, () -> archive.read(PATH, id, user));
    }

    @Test
    void refusesRevokedVariableAccess() {
        when(view.variableName()).thenReturn("status");
        when(reports.runForArchive(eq(view), anyMap(), any())).thenAnswer(call -> {
            call.<Consumer<String>>getArgument(2).accept("root.device");
            return result;
        });
        var id = UUID.fromString(archive.create(PATH, Map.of(), user).id());
        when(variables.canRead("root.device", "status", user)).thenReturn(true, false);
        assertEquals(result, archive.read(PATH, id, user));
        assertThrows(AccessDeniedException.class, () -> archive.read(PATH, id, user));
    }

    @Test
    void expiresBeforeCleanupAndKeepsLiveRows() {
        var expired = archive.create(PATH, Map.of(), user);
        jdbc.update("UPDATE report_archive SET expires_ms = 0");
        var live = archive.create(PATH, Map.of(), user);
        assertEquals(List.of(live), archive.list(PATH, user));
        assertThrows(ResponseStatusException.class, () -> archive.read(PATH, UUID.fromString(expired.id()), user));
        archive.cleanup();
        assertEquals(List.of(live.id()), jdbc.queryForList("SELECT archive_id FROM report_archive", String.class));
    }

    @Test
    void rejectsOversizeWithoutPartialWrite() {
        var small = new ReportArchive(jdbc, new ObjectMapper(), reports, access, variables, new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()), 1, 10);
        assertEquals(413, assertThrows(ResponseStatusException.class,
                () -> small.create(PATH, Map.of(), user)).getStatusCode().value());
        assertTrue(archive.list(PATH, user).isEmpty());
    }
}
