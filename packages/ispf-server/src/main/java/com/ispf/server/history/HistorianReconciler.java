package com.ispf.server.history;

import com.ispf.server.config.VariableHistoryProperties;
import com.ispf.server.relational.JdbcUtcTimestamps;
import com.ispf.server.relational.RelationalDbKind;
import com.ispf.server.relational.RelationalDialect;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.ispf.server.history.HistorianRangeCatchUpService.REPLAY_CHUNK;

/** Optional anti-entropy pass for ADR-0035. The shared range index outlives a replica's WAL. */
@Service
@ConditionalOnProperty(name = "ispf.variable-history.catchup.reconcile-enabled", havingValue = "true")
public class HistorianReconciler {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(HistorianReconciler.class);
    private final JdbcTemplate jdbc;
    private final VariableHistoryProperties properties;
    private long cursor;
    private int walCursor;

    public HistorianReconciler(JdbcTemplate jdbc, VariableHistoryProperties properties, RelationalDialect dialect) {
        if (dialect.kind() != RelationalDbKind.POSTGRESQL || !properties.isDualWriteEnabled()
                || !"jdbc".equalsIgnoreCase(properties.getStore())) {
            throw new IllegalStateException("Historian reconciliation requires PostgreSQL JDBC dual-write");
        }
        this.jdbc = jdbc;
        this.properties = properties;
    }

    record Result(int copied, Set<VariableHistoryWriteRecord> verified) {}
    private record Debt(long id, String key, Instant from, Instant to) {}

    @Transactional
    public Result repair(ClickHouseVariableHistorySecondaryWriteStore writer, List<VariableHistoryWriteRecord> wal) {
        // Only recovery workers contend for this transaction-scoped lock. Never block live ingestion.
        if (!Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT pg_try_advisory_xact_lock(1230196806, 35)", Boolean.class))) {
            return new Result(0, Set.of());
        }
        return repairLocked(writer, wal);
    }

    Result repairLocked(ClickHouseVariableHistorySecondaryWriteStore writer, List<VariableHistoryWriteRecord> wal) {
        var verified = new HashSet<VariableHistoryWriteRecord>();
        var next = nextDebt();
        int copied = 0;
        if (next != null) {
            cursor = next.id();
            copied = reconcileRange(writer, next, verified);
        }
        // Also drain local files after a peer has closed the range, or when indexing failed.
        if (!wal.isEmpty()) {
            // Advance before I/O, even if a permanently failing group throws.
            if (walCursor >= wal.size()) walCursor = 0;
            var first = wal.get(walCursor++);
            if (verified.contains(first)) return new Result(copied, verified);
            var group = wal.stream().filter(r -> r.objectPath().equals(first.objectPath())
                    && r.variableName().equals(first.variableName()) && r.fieldName().equals(first.fieldName())
                    && r.sampledAt().equals(first.sampledAt()) && !verified.contains(r)).limit(REPLAY_CHUNK).toList();
            try {
                copied += copyMissing(writer, group, first.sampledAt(), first.sampledAt(), verified);
            } catch (RuntimeException failure) {
                if (verified.isEmpty()) throw failure;
                // The independent local WAL is acknowledged only through verified.
                // Preserve the transaction's index progress when its drain fails.
                log.warn("Retaining unverified local WAL group at {} for retry", first.sampledAt(), failure);
            }
        }
        return new Result(copied, verified);
    }

    private Debt nextDebt() {
        // Cycle by identity so an unavailable primary window cannot starve the next series.
        for (int pass = 0; pass < 2; pass++) {
            var rows = jdbc.query("""
                    SELECT id, series_key, from_ts, to_ts FROM historian_catchup_ranges
                    WHERE id > ? ORDER BY id LIMIT 1
                    """, (rs, i) -> new Debt(rs.getLong(1), rs.getString(2),
                    rs.getObject(3, LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getObject(4, LocalDateTime.class).toInstant(ZoneOffset.UTC)), cursor);
            if (!rows.isEmpty()) return rows.getFirst();
            if (cursor == 0) break;
            cursor = 0;
        }
        return null;
    }

    private int reconcileRange(ClickHouseVariableHistorySecondaryWriteStore writer, Debt debt,
                               Set<VariableHistoryWriteRecord> verified) {
        String[] parts = debt.key().split("[|]", -1);
        if (parts.length != 3 || debt.to().isBefore(debt.from())) return 0;
        int days = properties.getRetentionDays();
        Instant cutoff = days > 0 ? Instant.now().minus(days, ChronoUnit.DAYS) : debt.from();
        Instant start = debt.from().isBefore(cutoff) ? cutoff : debt.from();
        if (start.isAfter(debt.to())) return 0;
        var rows = jdbc.query("""
                SELECT sampled_at, observed_at, value_double, value_text, quality
                FROM variable_samples
                WHERE object_path = ? AND variable_name = ? AND field_name = ?
                  AND sampled_at >= ? AND sampled_at < ?
                ORDER BY sampled_at LIMIT ?
                """, ps -> {
            for (int i = 0; i < parts.length; i++) ps.setString(i + 1, parts[i]);
            JdbcUtcTimestamps.bind(ps, 4, start);
            JdbcUtcTimestamps.bind(ps, 5, debt.to().plusMillis(1));
            ps.setInt(6, REPLAY_CHUNK + 1);
        }, (rs, i) -> new VariableHistoryWriteRecord(parts[0], parts[1], parts[2],
                JdbcUtcTimestamps.read(rs, "sampled_at"), JdbcUtcTimestamps.read(rs, "observed_at"),
                rs.getObject("value_double", Double.class), rs.getString("value_text"), rs.getString("quality")));
        if (rows.isEmpty()) return 0;
        // Never split rows sharing a ClickHouse millisecond, including different qualities.
        Instant resume = rows.size() > REPLAY_CHUNK
                ? rows.getLast().sampledAt().truncatedTo(ChronoUnit.MILLIS) : null;
        var page = HistorianRangeCatchUpService.normalize(rows).stream()
                .filter(row -> resume == null || row.sampledAt().isBefore(resume)).toList();
        if (page.isEmpty()) return 0;
        Instant end = page.getLast().sampledAt();
        int copied = copyMissing(writer, page, page.getFirst().sampledAt(), end, verified);
        // The retained prefix can disappear. Advance only after successful read-back,
        // keeping a missing suffix open without re-reading the same verified page.
        Instant next = resume != null ? resume : (end.isBefore(debt.to()) ? end.plusMillis(1) : null);
        // cover() replaces a row with a new identity even when its bounds do not change.
        if (next == null) {
            jdbc.update("DELETE FROM historian_catchup_ranges WHERE id = ? AND from_ts = ? AND to_ts = ?",
                    debt.id(), LocalDateTime.ofInstant(debt.from(), ZoneOffset.UTC), LocalDateTime.ofInstant(debt.to(), ZoneOffset.UTC));
        } else {
            jdbc.update("UPDATE historian_catchup_ranges SET from_ts = ? WHERE id = ? AND from_ts = ? AND to_ts = ?",
                    LocalDateTime.ofInstant(next, ZoneOffset.UTC), debt.id(), LocalDateTime.ofInstant(debt.from(), ZoneOffset.UTC), LocalDateTime.ofInstant(debt.to(), ZoneOffset.UTC));
        }
        return copied;
    }

    private int copyMissing(ClickHouseVariableHistorySecondaryWriteStore writer,
                            List<VariableHistoryWriteRecord> page, Instant from, Instant to,
                            Set<VariableHistoryWriteRecord> verified) {
        var first = page.getFirst();
        var existing = writer.readWindow(first.objectPath(), first.variableName(), first.fieldName(), from, to);
        var missing = page.stream().filter(record -> !existing.contains(record)).toList();
        if (!missing.isEmpty()) {
            writer.appendBatch(missing);
            var confirmed = writer.readWindow(first.objectPath(), first.variableName(), first.fieldName(), from, to);
            if (!confirmed.containsAll(page)) throw new IllegalStateException("Incomplete ClickHouse read-back");
        }
        verified.addAll(page);
        return missing.size();
    }
}
