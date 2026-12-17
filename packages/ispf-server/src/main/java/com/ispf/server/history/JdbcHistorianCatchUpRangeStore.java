package com.ispf.server.history;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Repository
public class JdbcHistorianCatchUpRangeStore implements HistorianCatchUpRangeStore {

    /**
     * Flushes are shorter than the gap between samples, so overlap-only merge inserts a new row
     * on every batch. A few seconds still covers one outage without joining a later, separate one.
     */
    static final Duration MERGE_GAP = Duration.ofSeconds(5);

    private final JdbcTemplate jdbcTemplate;

    public JdbcHistorianCatchUpRangeStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    @Transactional
    public void cover(String seriesKey, Instant from, Instant to) {
        Instant start = from.isBefore(to) ? from : to;
        Instant end = from.isBefore(to) ? to : from;
        Instant windowFrom = start.minus(MERGE_GAP);
        Instant windowTo = end.plus(MERGE_GAP);
        List<HistorianCatchUpRangeStore.Range> overlapping = jdbcTemplate.query(
                """
                SELECT series_key, from_ts, to_ts FROM historian_catchup_ranges
                WHERE series_key = ? AND from_ts <= ? AND to_ts >= ?
                """,
                (rs, row) -> new Range(
                        rs.getString(1),
                        rs.getObject(2, LocalDateTime.class).toInstant(ZoneOffset.UTC),
                        rs.getObject(3, LocalDateTime.class).toInstant(ZoneOffset.UTC)
                ),
                seriesKey,
                LocalDateTime.ofInstant(windowTo, ZoneOffset.UTC),
                LocalDateTime.ofInstant(windowFrom, ZoneOffset.UTC)
        );
        Instant mergedFrom = start;
        Instant mergedTo = end;
        for (Range range : overlapping) {
            if (range.from().isBefore(mergedFrom)) {
                mergedFrom = range.from();
            }
            if (range.to().isAfter(mergedTo)) {
                mergedTo = range.to();
            }
        }
        jdbcTemplate.update("DELETE FROM historian_catchup_ranges WHERE series_key = ? AND from_ts <= ? AND to_ts >= ?",
                seriesKey, LocalDateTime.ofInstant(windowTo, ZoneOffset.UTC), LocalDateTime.ofInstant(windowFrom, ZoneOffset.UTC));
        jdbcTemplate.update(
                "INSERT INTO historian_catchup_ranges (series_key, from_ts, to_ts) VALUES (?, ?, ?)",
                seriesKey, LocalDateTime.ofInstant(mergedFrom, ZoneOffset.UTC), LocalDateTime.ofInstant(mergedTo, ZoneOffset.UTC)
        );
    }

    @Override
    public List<Range> list() {
        return jdbcTemplate.query(
                "SELECT series_key, from_ts, to_ts FROM historian_catchup_ranges ORDER BY from_ts",
                (rs, row) -> new Range(
                        rs.getString(1),
                        rs.getObject(2, LocalDateTime.class).toInstant(ZoneOffset.UTC),
                        rs.getObject(3, LocalDateTime.class).toInstant(ZoneOffset.UTC)
                )
        );
    }

    @Override
    public void putExact(String seriesKey, Instant from, Instant to) {
        Instant start = from.isBefore(to) ? from : to;
        Instant end = from.isBefore(to) ? to : from;
        if (start.isAfter(end)) {
            return;
        }
        jdbcTemplate.update(
                "INSERT INTO historian_catchup_ranges (series_key, from_ts, to_ts) VALUES (?, ?, ?)",
                seriesKey, LocalDateTime.ofInstant(start, ZoneOffset.UTC), LocalDateTime.ofInstant(end, ZoneOffset.UTC)
        );
    }

    @Override
    @Transactional
    public void replace(Range original, List<Range> remaining) {
        int deleted = jdbcTemplate.update("""
                DELETE FROM historian_catchup_ranges
                WHERE series_key = ? AND from_ts = ? AND to_ts = ?
                """, original.seriesKey(), LocalDateTime.ofInstant(original.from(), ZoneOffset.UTC), LocalDateTime.ofInstant(original.to(), ZoneOffset.UTC));
        if (deleted > 0) {
            for (Range part : remaining) {
                putExact(part.seriesKey(), part.from(), part.to());
            }
        }
    }

    @Override
    public void remove(String seriesKey, Instant from, Instant to) {
        Instant start = from.isBefore(to) ? from : to;
        Instant end = from.isBefore(to) ? to : from;
        jdbcTemplate.update(
                """
                DELETE FROM historian_catchup_ranges
                WHERE series_key = ? AND from_ts >= ? AND to_ts <= ?
                """,
                seriesKey, LocalDateTime.ofInstant(start, ZoneOffset.UTC), LocalDateTime.ofInstant(end, ZoneOffset.UTC)
        );
    }
}
