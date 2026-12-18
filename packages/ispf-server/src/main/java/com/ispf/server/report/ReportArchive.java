package com.ispf.server.report;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.security.acl.VariableMemberAccessService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ReportArchive {
    public record Entry(String id, long createdAt, long expiresAt, int rowCount, boolean truncated) {}
    record Cell(int row, String name, String kind, String text) {}
    record Document(ReportExportFormat format, boolean notifyOwner, ReportExportService.ExportedFile file) {}
    record Payload(Map<String, Object> result, List<String> devices, List<Cell> types, Document document) {
        @SuppressWarnings("unchecked")
        static List<Map<String, Object>> rows(Map<String, Object> result) {
            return (List<Map<String, Object>>) result.get("rows");
        }

        static Payload capture(Map<String, Object> result, List<String> devices) {
            var rows = rows(result);
            List<Cell> types = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                for (var entry : rows.get(i).entrySet()) {
                    Object value = entry.getValue();
                    String kind = switch (value) {
                        case Float ignored -> "float";
                        case Double ignored -> "double";
                        case java.math.BigDecimal ignored -> "decimal";
                        case java.sql.Timestamp ignored -> "timestamp";
                        case java.sql.Date ignored -> "date";
                        case java.sql.Time ignored -> "time";
                        case java.time.temporal.TemporalAccessor ignored -> "iso";
                        case null, default -> null;
                    };
                    if (kind != null) types.add(new Cell(i, entry.getKey(), kind, value.toString()));
                }
            }
            return new Payload(result, devices, types, null);
        }

        Map<String, Object> restore() {
            if (types == null || types.isEmpty()) return result;
            var rows = rows(result);
            for (Cell cell : types) {
                Object value = switch (cell.kind()) {
                    case "float" -> Float.valueOf(cell.text());
                    case "double" -> Double.valueOf(cell.text());
                    case "decimal" -> new java.math.BigDecimal(cell.text());
                    case "timestamp" -> java.sql.Timestamp.valueOf(cell.text());
                    case "date" -> java.sql.Date.valueOf(cell.text());
                    case "time" -> java.sql.Time.valueOf(cell.text());
                    case "iso" -> cell.text();
                    default -> throw new IllegalStateException("Unsupported archive cell type");
                };
                rows.get(cell.row()).put(cell.name(), value);
            }
            return result;
        }
    }
    private record Scope(String key, ReportService.ReportView report) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ReportService reports;
    private final ObjectAccessService access;
    private final VariableMemberAccessService variables;
    private final long retention;
    private final int maxBytes;
    private final TransactionTemplate publish;

    public ReportArchive(JdbcTemplate jdbc, ObjectMapper json, ReportService reports,
                         ObjectAccessService access, VariableMemberAccessService variables,
                         PlatformTransactionManager transactions,
                         @Value("${ispf.reports.archive.retention-days:30}") int days,
                         @Value("${ispf.reports.archive.max-bytes:8388608}") int maxBytes) {
        this.jdbc = jdbc;
        this.publish = new TransactionTemplate(transactions);
        this.json = json;
        this.reports = reports;
        this.access = access;
        this.variables = variables;
        if (days < 1 || maxBytes < 1) throw new IllegalArgumentException("Positive archive limits required");
        this.retention = Duration.ofDays(days).toMillis();
        this.maxBytes = maxBytes;
    }

    private Scope scope(String path, Authentication user) {
        if (user == null || !user.isAuthenticated() || user instanceof AnonymousAuthenticationToken
                || user.getName() == null || user.getName().isBlank()) {
            throw new AccessDeniedException("Authenticated report owner required");
        }
        String resolved = ReportService.resolveReportPath(path);
        access.requireRead(resolved, user);
        var report = reports.getReport(resolved);
        if (report.dataSourcePath() != null && !report.dataSourcePath().isBlank()) {
            access.requireRead(report.dataSourcePath(), user);
        }
        var tenant = ObjectTreeTenantContext.current();
        // Keep identifiers out of collation-dependent SQL comparisons. Never persist SQL or input parameters.
        byte[] fields = json.writeValueAsBytes(new String[]{
                tenant.isTenant() ? tenant.kind().name() : ObjectTreeTenantContext.Kind.UNSCOPED.name(),
                tenant.tenantId(), user.getName(),
                report.path(), report.reportType(), report.dataSourcePath(), report.legacyAppId(), report.variableName()});
        try {
            return new Scope(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(fields)), report);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public Entry create(String path, Map<String, Object> parameters, Authentication user) {
        return create(scope(path, user), parameters, user, UUID.randomUUID(), null);
    }

    private Entry create(Scope scope, Map<String, Object> parameters, Authentication user, UUID id, Document document) {
        List<String> devices = new ArrayList<>();
        var result = VariableAclRequestContext.callAsMember(user,
                () -> reports.runForArchive(scope.report(), parameters, devices::add));
        var payload = Payload.capture(result, devices);
        byte[] bytes = json.writeValueAsBytes(new Payload(result, devices, payload.types(), document));
        if (bytes.length > maxBytes) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Report exceeds archive size limit");
        }
        long now = System.currentTimeMillis();
        Entry entry = new Entry(id.toString(), now, Math.addExact(now, retention),
                ((Number) result.get("rowCount")).intValue(), Boolean.TRUE.equals(result.get("truncated")));
        jdbc.update("""
                INSERT INTO report_archive (archive_id, owner_scope, created_ms, expires_ms, row_count, is_truncated, result_bytes)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, entry.id(), scope.key(), now, entry.expiresAt(), entry.rowCount(), entry.truncated() ? 1 : 0, bytes);
        return entry;
    }

    public List<Entry> list(String path, Authentication user) {
        var scope = scope(path, user);
        return jdbc.query(connection -> {
            var ps = connection.prepareStatement("""
                    SELECT archive_id, created_ms, expires_ms, row_count, is_truncated FROM report_archive
                    WHERE owner_scope = ? AND expires_ms > ? ORDER BY created_ms DESC, archive_id DESC
                    """);
            ps.setString(1, scope.key());
            ps.setLong(2, System.currentTimeMillis());
            ps.setMaxRows(100);
            return ps;
        }, (rs, i) -> new Entry(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getInt(4), rs.getInt(5) != 0));
    }

    public Map<String, Object> read(String path, UUID id, Authentication user) {
        var payload = load(scope(path, user), id, user);
        if (payload.document() == null) return payload.restore();
        var result = new java.util.LinkedHashMap<>(payload.restore());
        var document = payload.document();
        result.put("scheduled", Map.of("format", document.format().name(), "ready", document.file() != null,
                "canNotify", document.notifyOwner() && document.file() != null));
        return result;
    }

    private Payload load(Scope scope, UUID id, Authentication user) {
        var bytes = jdbc.query("""
                SELECT result_bytes FROM report_archive WHERE archive_id = ? AND owner_scope = ? AND expires_ms > ?
                """, (rs, i) -> rs.getBytes(1), id.toString(), scope.key(), System.currentTimeMillis());
        if (bytes.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Archived report unavailable");
        Payload payload = json.readerFor(Payload.class).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .readValue(bytes.getFirst());
        for (String device : payload.devices()) {
            if (!variables.canRead(device, scope.report().variableName(), user)) {
                throw new AccessDeniedException("Archived report contains inaccessible variables");
            }
        }
        return payload;
    }

    public ReportExportService.ExportedFile export(String path, UUID id, Authentication user,
                                                    ReportExportFormat target, ReportExportService exports) {
        Payload snapshot = load(scope(path, user), id, user);
        var saved = snapshot.document();
        if (saved != null && saved.format() == target && saved.file() != null) return saved.file();
        return exports.exportArchived((String) snapshot.result().get("path"), target, snapshot.restore());
    }

    // A worker can lose its lease after inserting the snapshot. Its successor must reuse it.
    Document scheduled(String path, UUID id, Authentication user, Map<String, Object> parameters,
                       ReportExportFormat format, boolean notifyOwner, ReportExportService exports) {
        var scope = scope(path, user);
        if (jdbc.queryForList("SELECT archive_id FROM report_archive WHERE archive_id = ?", String.class,
                id.toString()).isEmpty()) {
            try {
                create(scope, parameters, user, id, new Document(format, notifyOwner, null));
            } catch (org.springframework.dao.DuplicateKeyException concurrent) {
                // A concurrent attempt won the primary key. Recheck access to its snapshot below.
            }
        }
        return render(scope, id, user, exports);
    }

    public void retryExport(String path, UUID id, Authentication user, ReportExportService exports) {
        render(scope(path, user), id, user, exports);
    }

    private Document render(Scope scope, UUID id, Authentication user, ReportExportService exports) {
        var snapshot = load(scope, id, user);
        var document = snapshot.document();
        if (document == null) throw new IllegalStateException("Scheduled snapshot required");
        if (document.file() != null) return document;
        var file = exports.exportArchived(scope.report().path(), document.format(), snapshot.restore());
        var completed = new Document(document.format(), document.notifyOwner(), file);
        var bytes = json.writeValueAsBytes(new Payload(snapshot.result(), snapshot.devices(), snapshot.types(), completed));
        if (bytes.length > maxBytes) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Scheduled document exceeds archive limit");
        }
        // Keep conversion outside the transaction. Publish only the first successful rendering.
        return publish.execute(status -> {
            // Acquire a row lock using portable DML (also supported on SQL Server).
            jdbc.update("UPDATE report_archive SET created_ms = created_ms WHERE archive_id = ? AND owner_scope = ?",
                    id.toString(), scope.key());
            var stored = load(scope, id, user).document();
            if (stored.file() != null) return stored;
            if (jdbc.update("UPDATE report_archive SET result_bytes = ? WHERE archive_id = ? AND owner_scope = ? AND expires_ms > ?",
                    bytes, id.toString(), scope.key(), System.currentTimeMillis()) != 1) {
                throw new IllegalStateException("Archived report expired");
            }
            return completed;
        });
    }

    Document readyForDelivery(String path, UUID id, Authentication user) {
        var document = load(scope(path, user), id, user).document();
        if (document == null || document.file() == null || !document.notifyOwner()) {
            throw new IllegalArgumentException("Report has no scheduled notification");
        }
        return document;
    }

    @Scheduled(fixedDelayString = "${ispf.reports.archive.cleanup-ms:3600000}")
    public void cleanup() {
        jdbc.update("DELETE FROM report_archive WHERE expires_ms <= ?", System.currentTimeMillis());
    }
}
