package com.ispf.server.history;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * After a ClickHouse outage, replays primary samples from the disk WAL for every
 * open range in {@code historian_catchup_ranges}.
 */
@Service
public class HistorianRangeCatchUpService {

    private static final Logger log = LoggerFactory.getLogger(HistorianRangeCatchUpService.class);

    /**
     * One ClickHouse insert per open range does not finish a multi-minute outage inside the
     * catch-up wait. The historian flushes faster than sample timestamps overlap, so each flush
     * becomes its own range, and each range is its own HTTP call (30s budget). Replay in chunks
     * and stop on the first failure so a downed ClickHouse does not walk every fragment.
     */
    static final int REPLAY_CHUNK = 2_000;

    private final HistorianSampleWal wal;
    private final HistorianCatchUpRangeStore ranges;
    private final ObjectProvider<ClickHouseVariableHistorySecondaryWriteStore> secondary;
    private HistorianReconciler reconciler;

    @Autowired(required = false)
    void useReconciler(HistorianReconciler reconciler) {
        this.reconciler = reconciler;
    }

    private final Object walLock = new Object();

    /** Snapshot for Micrometer scrapes — refreshed after failure note / replay (no JDBC per scrape). */
    private volatile int openRangeCount;
    private volatile long oldestFromEpochMs;
    private volatile long walBytes;

    @Autowired
    public HistorianRangeCatchUpService(
            HistorianCatchUpRangeStore ranges,
            ObjectProvider<ClickHouseVariableHistorySecondaryWriteStore> secondary,
            @Value("${ispf.historian.catchup.dir:}") String catchupDir,
            @Value("${ispf.variable-history.catchup.directory:}") String legacyDir,
            @Value("${ispf.variable-history.catchup.max-bytes:268435456}") long maxBytes
    ) {
        this(new HistorianSampleWal(resolveWalDirectory(catchupDir, legacyDir), maxBytes), ranges, secondary);
    }

    static Path resolveWalDirectory(String catchupDir, String legacyDir) {
        if (catchupDir != null && !catchupDir.isBlank()) {
            return Path.of(catchupDir);
        }
        if (legacyDir != null && !legacyDir.isBlank()) {
            return Path.of(legacyDir);
        }
        String dataDir = System.getenv("ISPF_DATA_DIR");
        if (dataDir == null || dataDir.isBlank()) {
            dataDir = "./data";
        }
        return Path.of(dataDir, "historian-catchup");
    }

    HistorianRangeCatchUpService(
            HistorianSampleWal wal,
            HistorianCatchUpRangeStore ranges,
            ObjectProvider<ClickHouseVariableHistorySecondaryWriteStore> secondary
    ) {
        this.wal = wal;
        this.ranges = ranges;
        this.secondary = secondary;
    }

    public void noteSecondaryFailure(List<VariableHistoryWriteRecord> records) {
        List<VariableHistoryWriteRecord> kept = normalize(records);
        if (kept.isEmpty()) {
            return;
        }
        synchronized (walLock) {
            wal.append(kept);
            coverSpans(kept);
            refreshSnapshotLocked();
        }
    }

    /** Open catch-up ranges still owed to ClickHouse (gauge). */
    public int openRangeCount() {
        return openRangeCount;
    }

    /** Age of the oldest open range start, or 0 when caught up (gauge). */
    public long oldestAgeMillis() {
        long from = oldestFromEpochMs;
        if (from <= 0L) {
            return 0L;
        }
        return Math.max(0L, System.currentTimeMillis() - from);
    }

    public long evictedRows() { return wal.evictedRows(); }

    public long malformedRowsLastRead() { return wal.malformedRowsLastRead(); }

    public long walBytes() {
        return walBytes;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seedCatchUpSnapshot() {
        synchronized (walLock) {
            refreshSnapshotLocked();
            ZoneId zone = ZoneId.systemDefault();
            if (openRangeCount > 0 && !ZoneOffset.UTC.equals(zone.normalized())) {
                log.warn("Found {} historian_catchup_ranges with JVM zone {}. Bounds are interpreted as UTC. "
                        + "Verify legacy ranges were drained or converted and all writers upgraded together (ADR-0035).",
                        openRangeCount, zone);
            }
        }
    }

    @Scheduled(fixedDelayString = "${ispf.variable-history.catchup.delay-ms:5000}")
    public int replay() {
        try {
            return replayOnce();
        } catch (RuntimeException ex) {
            log.warn("historian catch-up skipped", ex);
            return 0;
        }
    }

    private int replayOnce() {
        ClickHouseVariableHistorySecondaryWriteStore writer = secondary.getIfAvailable();
        if (writer == null) {
            return 0;
        }
        if (reconciler != null) {
            List<VariableHistoryWriteRecord> snapshot;
            synchronized (walLock) {
                snapshot = dedupe(wal.readAll());
            }
            var result = reconciler.repair(writer, snapshot);
            synchronized (walLock) {
                if (!result.verified().isEmpty() && !snapshot.isEmpty()) {
                    // A concurrent arrival can also be present in the JDBC snapshot. Only
                    // acknowledge entries observed in this replica's initial WAL snapshot.
                    var acknowledged = new HashSet<>(snapshot);
                    acknowledged.retainAll(result.verified());
                    if (!acknowledged.isEmpty()) {
                        var remaining = dedupe(wal.readAll());
                        if (remaining.removeAll(acknowledged)) wal.rewrite(remaining);
                    }
                }
                refreshSnapshotLocked();
            }
            return result.copied();
        }
        List<VariableHistoryWriteRecord> pending;
        synchronized (walLock) {
            pending = dedupe(wal.readAll());
            if (pending.isEmpty()) {
                refreshSnapshotLocked();
                return 0;
            }
        }
        List<HistorianCatchUpRangeStore.Range> open = ranges.list();

        int copied = 0;
        List<VariableHistoryWriteRecord> acknowledged = new ArrayList<>();
        for (int offset = 0; offset < pending.size(); offset += REPLAY_CHUNK) {
            List<VariableHistoryWriteRecord> chunk = new ArrayList<>(
                    pending.subList(offset, Math.min(offset + REPLAY_CHUNK, pending.size()))
            );
            try {
                writer.appendBatch(chunk);
            } catch (RuntimeException ex) {
                log.warn(
                        "historian catch-up replay failed ({} of {} samples, chunk {})",
                        acknowledged.size(),
                        pending.size(),
                        chunk.size(),
                        ex
                );
                break;
            }
            copied += chunk.size();
            acknowledged.addAll(chunk);
        }

        if (acknowledged.isEmpty()) {
            synchronized (walLock) {
                refreshSnapshotLocked();
            }
            return 0;
        }
        Set<VariableHistoryWriteRecord> acked = new HashSet<>(acknowledged);
        synchronized (walLock) {
            List<VariableHistoryWriteRecord> staying = new ArrayList<>();
            for (VariableHistoryWriteRecord record : dedupe(wal.readAll())) {
                if (!acked.contains(record)) {
                    staying.add(record);
                }
            }
            wal.rewrite(staying);
            for (HistorianCatchUpRangeStore.Range range : open) {
                Instant[] covered = coveredSpan(pending, range);
                if (covered == null) {
                    continue;
                }
                // Remove only this node's original span, then index the unacknowledged
                // portion again. Otherwise an interrupted replay leaves a phantom prefix.
                Instant[] remaining = coveredSpan(staying, range);
                retainUncovered(range, covered[0], covered[1], remaining);
            }
            refreshSnapshotLocked();
        }
        return copied;
    }

    private void refreshSnapshotLocked() {
        List<HistorianCatchUpRangeStore.Range> open = ranges.list();
        openRangeCount = open.size();
        long oldest = 0L;
        for (HistorianCatchUpRangeStore.Range range : open) {
            if (range.from() == null) {
                continue;
            }
            long epoch = range.from().toEpochMilli();
            if (oldest == 0L || epoch < oldest) {
                oldest = epoch;
            }
        }
        oldestFromEpochMs = oldest;
        walBytes = wal.sizeBytes();
    }

    private void coverSpans(List<VariableHistoryWriteRecord> records) {
        Map<String, Instant> from = new LinkedHashMap<>();
        Map<String, Instant> to = new LinkedHashMap<>();
        for (VariableHistoryWriteRecord record : records) {
            Instant at = record.sampledAt();
            if (at == null) {
                continue;
            }
            String key = seriesKey(record);
            from.merge(key, at, (left, right) -> left.isBefore(right) ? left : right);
            to.merge(key, at, (left, right) -> left.isAfter(right) ? left : right);
        }
        for (Map.Entry<String, Instant> entry : from.entrySet()) {
            ranges.cover(entry.getKey(), entry.getValue(), to.get(entry.getKey()));
        }
    }

    static List<VariableHistoryWriteRecord> normalize(List<VariableHistoryWriteRecord> records) {
        if (records == null || records.isEmpty()) {
            return List.of();
        }
        List<VariableHistoryWriteRecord> kept = new ArrayList<>();
        for (VariableHistoryWriteRecord record : records) {
            if (record == null || record.sampledAt() == null) {
                continue;
            }
            kept.add(new VariableHistoryWriteRecord(
                    record.objectPath(),
                    record.variableName(),
                    record.fieldName(),
                    record.sampledAt().truncatedTo(ChronoUnit.MILLIS),
                    record.observedAt() == null ? null : record.observedAt().truncatedTo(ChronoUnit.MILLIS),
                    record.valueDouble(),
                    record.valueText(),
                    record.quality()
            ));
        }
        return dedupe(kept);
    }

    private static List<VariableHistoryWriteRecord> dedupe(List<VariableHistoryWriteRecord> records) {
        // Record equality includes observed time and quality, including when a new
        // sample arrives while a previous batch is being acknowledged.
        return new ArrayList<>(new LinkedHashSet<>(records));
    }

    private static boolean inRange(VariableHistoryWriteRecord record, HistorianCatchUpRangeStore.Range range) {
        Instant at = record.sampledAt();
        return at != null
                && seriesKey(record).equals(range.seriesKey())
                && !at.isBefore(range.from())
                && !at.isAfter(range.to());
    }

    private void retainUncovered(HistorianCatchUpRangeStore.Range range, Instant from, Instant to, Instant[] remaining) {
        var parts = new ArrayList<HistorianCatchUpRangeStore.Range>();
        if (remaining != null) {
            // Include concurrent arrivals from inside the original range.
            from = from.isBefore(remaining[0]) ? from : remaining[0];
            to = to.isAfter(remaining[1]) ? to : remaining[1];
            parts.add(new HistorianCatchUpRangeStore.Range(range.seriesKey(), remaining[0], remaining[1]));
        }
        if (from.isAfter(range.from())) {
            parts.add(new HistorianCatchUpRangeStore.Range(range.seriesKey(), range.from(), from.minusMillis(1)));
        }
        if (to.isBefore(range.to())) {
            parts.add(new HistorianCatchUpRangeStore.Range(range.seriesKey(), to.plusMillis(1), range.to()));
        }
        if (!parts.equals(List.of(range))) {
            ranges.replace(range, parts);
        }
    }

    private static Instant[] coveredSpan(List<VariableHistoryWriteRecord> pending, HistorianCatchUpRangeStore.Range range) {
        Instant from = null;
        Instant to = null;
        for (VariableHistoryWriteRecord record : pending) {
            if (!inRange(record, range) || record.sampledAt() == null) {
                continue;
            }
            Instant at = record.sampledAt();
            if (from == null || at.isBefore(from)) {
                from = at;
            }
            if (to == null || at.isAfter(to)) {
                to = at;
            }
        }
        return from == null ? null : new Instant[] {from, to};
    }

    static String seriesKey(VariableHistoryWriteRecord record) {
        return record.objectPath() + "|" + record.variableName() + "|" + record.fieldName();
    }
}
