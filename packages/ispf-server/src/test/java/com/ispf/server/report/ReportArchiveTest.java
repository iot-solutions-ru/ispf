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
        archive = new ReportArchive(jdbc, new ObjectMapper(), reports, access, variables, 2, 4096);
        when(reports.getReport(PATH)).thenReturn(view);
        when(view.path()).thenReturn(PATH);
        when(view.dataSourcePath()).thenReturn("root.platform.data-sources.demo");
        when(reports.runForArchive(eq(view), anyMap(), any())).thenReturn(result);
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
        var small = new ReportArchive(jdbc, new ObjectMapper(), reports, access, variables, 1, 10);
        assertEquals(413, assertThrows(ResponseStatusException.class,
                () -> small.create(PATH, Map.of(), user)).getStatusCode().value());
        assertTrue(archive.list(PATH, user).isEmpty());
    }
}
