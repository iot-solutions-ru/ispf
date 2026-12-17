package com.ispf.server.history;

import com.ispf.server.config.HistorianColdArchiveProperties;
import com.ispf.server.config.HistorianTierProperties;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.persistence.entity.ObjectVariableEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Exports historian samples leaving the warm tier into cold Parquet archives (BL-202).
 */
@Service
public class HistorianColdArchiveService {

    private static final Logger log = LoggerFactory.getLogger(HistorianColdArchiveService.class);

    private static final DateTimeFormatter DAY_KEY = DateTimeFormatter.ofPattern("yyyy/MM/dd").withZone(ZoneOffset.UTC);

    private final HistorianTierProperties tierProperties;
    private final HistorianColdArchiveProperties archiveProperties;
    private final ObjectVariableRepository variableRepository;
    private final VariableHistoryQueryStore queryStore;
    private final ColdArchiveSink coldArchiveSink;
    private final HistoryParquetExportGateway parquetExport;

    public HistorianColdArchiveService(
            HistorianTierProperties tierProperties,
            HistorianColdArchiveProperties archiveProperties,
            ObjectVariableRepository variableRepository,
            VariableHistoryQueryStore queryStore,
            ColdArchiveSink coldArchiveSink,
            HistoryParquetExportGateway parquetExport
    ) {
        this.parquetExport = parquetExport;
        this.tierProperties = tierProperties;
        this.archiveProperties = archiveProperties;
        this.variableRepository = variableRepository;
        this.queryStore = queryStore;
        this.coldArchiveSink = coldArchiveSink;
    }

    public boolean isEnabled() {
        return archiveProperties.enabled() && coldArchiveSink.isConfigured();
    }

    /**
     * Exports one UTC day of samples that have aged past the warm-tier retention boundary.
     */
    public ColdArchiveRunResult exportEligibleDay() {
        if (!isEnabled()) {
            return ColdArchiveRunResult.skipped("cold archive disabled or sink not configured");
        }
        if (!parquetExport.isAvailable()) {
            return ColdArchiveRunResult.skipped(
                    "parquet export module (ispf-export-parquet) not deployed — cold archive needs it");
        }
        Instant warmCutoff = warmCutoff();
        Instant exportDayEnd = warmCutoff.truncatedTo(ChronoUnit.DAYS);
        Instant exportDayStart = exportDayEnd.minus(1, ChronoUnit.DAYS);
        if (!exportDayEnd.isAfter(Instant.EPOCH.plus(1, ChronoUnit.DAYS))) {
            return ColdArchiveRunResult.skipped("export day before epoch");
        }

        String dayKey = DAY_KEY.format(exportDayStart);
        List<ObjectVariableEntity> series = variableRepository.findByHistoryEnabledTrue();
        int seriesLimit = Math.max(archiveProperties.maxSeriesPerRun(), 1);
        int sampleLimit = Math.max(archiveProperties.maxSamplesPerSeries(), 1);

        int exportedSeries = 0;
        int exportedSamples = 0;
        int skippedEmpty = 0;
        int failedSeries = 0;
        String firstFailure = null;

        for (ObjectVariableEntity entity : series) {
            String fieldName = "value";
            try {
                if (exportedSeries + failedSeries >= seriesLimit) {
                    if (failedSeries > 0) break;
                    Instant last = exportDayEnd.minusMillis(1);
                    var probe = queryStore instanceof VariableHistoryQueryStore.IngestionPaging store
                            ? store.byIngestion(entity.getObjectPath(), entity.getName(), fieldName, exportDayStart, last, 1)
                            : queryStore.query(entity.getObjectPath(), entity.getName(), fieldName, exportDayStart, last, 1);
                    if (probe.isEmpty()) {
                        skippedEmpty++;
                        continue;
                    }
                    String reason = "maxSeriesPerRun=" + seriesLimit + " exceeded; remaining series not exported";
                    log.error("Cold archive export day {} incomplete: {}", dayKey, reason);
                    return new ColdArchiveRunResult(false, dayKey, exportedSeries, exportedSamples, skippedEmpty, reason);
                }
                var samples = readDay(entity, fieldName, exportDayStart, exportDayEnd, sampleLimit);
                if (samples.isEmpty()) {
                    skippedEmpty++;
                    continue;
                }
                byte[] parquet = toParquet(entity, fieldName, samples);
                String objectKey = objectKey(dayKey, entity, fieldName);
                coldArchiveSink.put(objectKey, parquet);
                exportedSeries++;
                exportedSamples += samples.size();
            } catch (Exception ex) {
                failedSeries++;
                if (firstFailure == null) {
                    firstFailure = entity.getObjectPath() + ":" + entity.getName() + " — " + ex.getMessage();
                }
                log.error(
                        "Cold archive export failed for {}:{}",
                        entity.getObjectPath(),
                        entity.getName(),
                        ex
                );
            }
        }

        if (failedSeries > 0) {
            String reason = "export failed for " + failedSeries + " series: " + firstFailure;
            log.error(
                    "Cold archive export day {} incomplete — failedSeries={}, exportedSeries={}, samples={}, skippedEmpty={}",
                    dayKey,
                    failedSeries,
                    exportedSeries,
                    exportedSamples,
                    skippedEmpty
            );
            return new ColdArchiveRunResult(
                    false,
                    dayKey,
                    exportedSeries,
                    exportedSamples,
                    skippedEmpty,
                    reason
            );
        }

        log.info(
                "Cold archive export day {} — series={}, samples={}, skippedEmpty={}",
                dayKey,
                exportedSeries,
                exportedSamples,
                skippedEmpty
        );
        return new ColdArchiveRunResult(
                true,
                dayKey,
                exportedSeries,
                exportedSamples,
                skippedEmpty,
                null
        );
    }

    private List<VariableHistoryService.VariableHistorySample> readDay(
            ObjectVariableEntity entity, String field, Instant start, Instant end, int limit
    ) {
        // Read newest first. Re-read the oldest timestamp of a full page so a tie
        // split across pages cannot silently drop samples or duplicate them.
        var samples = new ArrayDeque<VariableHistoryService.VariableHistorySample>();
        Instant until = end.minusMillis(1);
        while (true) {
            int remaining = limit - samples.size();
            int pageSize = remaining >= 10_000 ? 10_000 : remaining + 1;
            if (queryStore instanceof VariableHistoryQueryStore.IngestionPaging store) {
                var chunk = store.byIngestion(entity.getObjectPath(), entity.getName(), field, start, until, pageSize);
                if (chunk.size() > remaining) {
                    throw new IllegalStateException("maxSamplesPerSeries=" + limit + " exceeded");
                }
                chunk.reversed().forEach(samples::addFirst);
                if (chunk.size() < pageSize) return new ArrayList<>(samples);
                // sampled_at is the unique clustering key at millisecond precision.
                Instant oldest = chunk.getFirst().ingestedAt();
                if (oldest == null || oldest.isAfter(until) || oldest.isBefore(start)) {
                    throw new IllegalStateException("Invalid archive page boundary");
                }
                if (oldest.equals(start)) return new ArrayList<>(samples);
                until = oldest.minusMillis(1);
                continue;
            }
            var page = queryStore.query(entity.getObjectPath(), entity.getName(), field, start, until, pageSize);
            if (page.size() > remaining) {
                throw new IllegalStateException("maxSamplesPerSeries=" + limit + " exceeded");
            }
            if (page.size() < pageSize) {
                page.reversed().forEach(samples::addFirst);
                return new ArrayList<>(samples);
            }
            Instant boundary = page.getFirst().ts();
            if (boundary.equals(page.getLast().ts())) {
                throw new IllegalStateException("Cannot page 10000 samples at the same timestamp " + boundary);
            }
            for (var sample : page.reversed()) {
                if (sample.ts().equals(boundary)) {
                    break;
                }
                samples.addFirst(sample);
            }
            until = boundary;
        }
    }

    Instant warmCutoff() {
        int warmRetentionDays = Math.max(tierProperties.warmTier().getRetentionDays(), 1);
        return Instant.now().minus(warmRetentionDays, ChronoUnit.DAYS);
    }

    private byte[] toParquet(
            ObjectVariableEntity entity,
            String fieldName,
            List<VariableHistoryService.VariableHistorySample> samples
    ) throws IOException {
        VariableHistoryService.VariableHistoryResponse response = new VariableHistoryService.VariableHistoryResponse(
                entity.getObjectPath(),
                entity.getName(),
                fieldName,
                samples
        );
        return parquetExport.export(response);
    }

    private static String objectKey(String dayKey, ObjectVariableEntity entity, String fieldName) {
        String safePath = entity.getObjectPath().replaceAll("[^a-zA-Z0-9._-]", "_");
        String safeVar = entity.getName().replaceAll("[^a-zA-Z0-9._-]", "_");
        String safeField = fieldName.replaceAll("[^a-zA-Z0-9._-]", "_");
        return dayKey + "/" + safePath + "/" + safeVar + "-" + safeField + ".parquet";
    }

    public record ColdArchiveRunResult(
            boolean ran,
            String dayKey,
            int exportedSeries,
            int exportedSamples,
            int skippedEmpty,
            String skipReason
    ) {
        static ColdArchiveRunResult skipped(String reason) {
            return new ColdArchiveRunResult(false, null, 0, 0, 0, reason);
        }
    }
}
