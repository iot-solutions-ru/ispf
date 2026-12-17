package com.ispf.server.history;

import com.ispf.server.config.HistorianColdArchiveProperties;
import com.ispf.server.config.HistorianTierProperties;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.persistence.entity.ObjectVariableEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HistorianColdArchiveServiceTest {

    @TempDir
    Path tempDir;

    private HistorianTierProperties tierProperties;
    private HistorianColdArchiveProperties archiveProperties;
    private ObjectVariableRepository variableRepository;
    private VariableHistoryQueryStore queryStore;
    private FilesystemColdArchiveSink sink;
    private HistorianColdArchiveService service;

    @BeforeEach
    void setUp() {
        tierProperties = new HistorianTierProperties();
        tierProperties.warmTier().setRetentionDays(90);
        tierProperties.coldTier().getCold().setBucket("test-bucket");
        tierProperties.coldTier().getCold().setPrefix("archive/");

        archiveProperties = new HistorianColdArchiveProperties(true, tempDir.toString(), 10, 100);
        variableRepository = mock(ObjectVariableRepository.class);
        queryStore = mock(VariableHistoryQueryStore.class);
        sink = new FilesystemColdArchiveSink(tierProperties, archiveProperties);
        service = new HistorianColdArchiveService(
                tierProperties,
                archiveProperties,
                variableRepository,
                queryStore,
                sink,
                new HistoryParquetExportGateway()
        );
    }

    @Test
    void exportsParquetUnderConfiguredPrefix() throws Exception {
        ObjectVariableEntity entity = new ObjectVariableEntity();
        entity.setObjectPath("root.platform.devices.demo");
        entity.setName("temperature");
        when(variableRepository.findByHistoryEnabledTrue()).thenReturn(List.of(entity));

        Instant warmCutoff = service.warmCutoff();
        Instant exportDayStart = warmCutoff.truncatedTo(ChronoUnit.DAYS).minus(1, ChronoUnit.DAYS);
        Instant exportDayEnd = exportDayStart.plus(1, ChronoUnit.DAYS).minus(1, ChronoUnit.MILLIS);
        Instant sampleTs = exportDayStart.plus(1, ChronoUnit.HOURS);

        when(queryStore.query(
                eq("root.platform.devices.demo"),
                eq("temperature"),
                eq("value"),
                eq(exportDayStart),
                eq(exportDayEnd),
                eq(101)
        )).thenReturn(List.of(new VariableHistoryService.VariableHistorySample(sampleTs, 21.5, null)));

        HistorianColdArchiveService.ColdArchiveRunResult result = service.exportEligibleDay();

        assertThat(result.ran()).isTrue();
        assertThat(result.exportedSeries()).isEqualTo(1);
        assertThat(result.exportedSamples()).isEqualTo(1);

        Path archiveRoot = tempDir.resolve("test-bucket").resolve("archive");
        try (var paths = Files.walk(archiveRoot)) {
            List<Path> parquetFiles = paths.filter(path -> path.toString().endsWith(".parquet")).toList();
            assertThat(parquetFiles).hasSize(1);
            assertThat(Files.size(parquetFiles.getFirst())).isGreaterThan(0);
        }
    }

    private ObjectVariableEntity series(String name) {
        var entity = new ObjectVariableEntity();
        entity.setObjectPath("root.platform.devices.demo");
        entity.setName(name);
        return entity;
    }

    @Test
    void refusesToPublishTruncatedSeries() throws Exception {
        when(variableRepository.findByHistoryEnabledTrue()).thenReturn(List.of(series("t")));
        var sample = new VariableHistoryService.VariableHistorySample(Instant.EPOCH, 1.0, null);
        when(queryStore.query(any(), any(), any(), any(), any(), eq(101)))
                .thenReturn(java.util.Collections.nCopies(101, sample));

        var result = service.exportEligibleDay();

        assertThat(result.ran()).isFalse();
        assertThat(result.skipReason()).contains("maxSamplesPerSeries=100");
        assertThat(result.exportedSeries()).isZero();
        assertThat(tempDir.resolve("test-bucket")).doesNotExist();
    }

    @Test
    void extraNonemptySeriesMakesDayIncomplete() {
        var settings = new HistorianColdArchiveProperties(true, tempDir.toString(), 1, 100);
        service = new HistorianColdArchiveService(tierProperties, settings, variableRepository,
                queryStore, sink, new HistoryParquetExportGateway());
        when(variableRepository.findByHistoryEnabledTrue()).thenReturn(List.of(series("a"), series("b")));
        when(queryStore.query(any(), any(), any(), any(), any(), any(Integer.class)))
                .thenReturn(List.of(new VariableHistoryService.VariableHistorySample(Instant.EPOCH, 1.0, null)));

        var result = service.exportEligibleDay();

        assertThat(result.ran()).isFalse();
        assertThat(result.skipReason()).contains("maxSeriesPerRun=1");
        assertThat(result.exportedSeries()).isOne();
    }

    @Test
    void rereadsTiedBoundaryWithoutDuplicatingSamplesAtExactLimit() throws Exception {
        var settings = new HistorianColdArchiveProperties(true, tempDir.toString(), 1, 10_001);
        var gateway = mock(HistoryParquetExportGateway.class);
        when(gateway.isAvailable()).thenReturn(true);
        when(gateway.export(any())).thenReturn(new byte[]{1});
        service = new HistorianColdArchiveService(tierProperties, settings, variableRepository,
                queryStore, sink, gateway);
        when(variableRepository.findByHistoryEnabledTrue()).thenReturn(List.of(series("t")));
        Instant boundary = service.warmCutoff().truncatedTo(ChronoUnit.DAYS).minusSeconds(10);
        var first = new VariableHistoryService.VariableHistorySample(boundary, 1.0, null);
        var second = new VariableHistoryService.VariableHistorySample(boundary, 2.0, null);
        var later = new VariableHistoryService.VariableHistorySample(boundary.plusMillis(1), 3.0, null);
        var full = new java.util.ArrayList<>(java.util.Collections.nCopies(9_999, later));
        full.addFirst(second);
        when(queryStore.query(any(), any(), any(), any(), any(), eq(10_000))).thenReturn(full);
        when(queryStore.query(any(), any(), any(), any(), eq(boundary), eq(3))).thenReturn(List.of(first, second));

        var result = service.exportEligibleDay();

        assertThat(result.ran()).isTrue();
        assertThat(result.exportedSamples()).isEqualTo(10_001);
        var captured = org.mockito.ArgumentCaptor.forClass(VariableHistoryService.VariableHistoryResponse.class);
        org.mockito.Mockito.verify(gateway).export(captured.capture());
        assertThat(captured.getValue().samples()).startsWith(first, second, later).endsWith(later);
    }

    @Test
    void ingestionPagesAdvanceIndependentlyOfObservationTime() throws Exception {
        var store = mock(VariableHistoryQueryStore.IngestionPaging.class);
        var gateway = mock(HistoryParquetExportGateway.class);
        when(gateway.isAvailable()).thenReturn(true);
        when(gateway.export(any())).thenReturn(new byte[]{1});
        service = new HistorianColdArchiveService(tierProperties,
                new HistorianColdArchiveProperties(true, tempDir.toString(), 1, 10_001),
                variableRepository, store, sink, gateway);
        when(variableRepository.findByHistoryEnabledTrue()).thenReturn(List.of(series("t")));
        Instant boundary = service.warmCutoff().truncatedTo(ChronoUnit.DAYS).minusSeconds(20);
        var full = java.util.stream.IntStream.range(0, 10_000).mapToObj(i ->
                new VariableHistoryService.VariableHistorySample(boundary.minusMillis(i), 1.0, null,
                        boundary.plusMillis(i))).toList();
        when(store.byIngestion(any(), any(), any(), any(), any(), eq(10_000))).thenReturn(full);
        var first = new VariableHistoryService.VariableHistorySample(boundary.plusSeconds(5), 2.0, null,
                boundary.minusMillis(1));
        when(store.byIngestion(any(), any(), any(), any(), eq(boundary.minusMillis(1)), eq(2)))
                .thenReturn(List.of(first));
        assertThat(service.exportEligibleDay().exportedSamples()).isEqualTo(10_001);
    }

    @Test
    void skipsWhenDisabled() {
        archiveProperties = new HistorianColdArchiveProperties(false, tempDir.toString(), 10, 100);
        service = new HistorianColdArchiveService(
                tierProperties,
                archiveProperties,
                variableRepository,
                queryStore,
                sink,
                new HistoryParquetExportGateway()
        );

        var result = service.exportEligibleDay();

        assertThat(result.ran()).isFalse();
        assertThat(result.skipReason()).contains("disabled");
    }

    @Test
    void skipsSeriesWithNoSamples() {
        when(variableRepository.findByHistoryEnabledTrue()).thenReturn(List.of(new ObjectVariableEntity()));
        when(queryStore.query(any(), any(), any(), any(), any(), any(Integer.class))).thenReturn(List.of());

        var result = service.exportEligibleDay();

        assertThat(result.ran()).isTrue();
        assertThat(result.exportedSeries()).isZero();
        assertThat(result.skippedEmpty()).isEqualTo(1);
    }

    @Test
    void partialExportIsNotSuccess() throws Exception {
        ColdArchiveSink failing = mock(ColdArchiveSink.class);
        when(failing.isConfigured()).thenReturn(true);
        doThrow(new IllegalStateException("disk full")).when(failing).put(any(), any());
        service = new HistorianColdArchiveService(
                tierProperties,
                archiveProperties,
                variableRepository,
                queryStore,
                failing,
                new HistoryParquetExportGateway()
        );
        ObjectVariableEntity entity = new ObjectVariableEntity();
        entity.setObjectPath("root.platform.devices.demo");
        entity.setName("temperature");
        when(variableRepository.findByHistoryEnabledTrue()).thenReturn(List.of(entity));

        Instant warmCutoff = service.warmCutoff();
        Instant exportDayStart = warmCutoff.truncatedTo(ChronoUnit.DAYS).minus(1, ChronoUnit.DAYS);
        Instant exportDayEnd = exportDayStart.plus(1, ChronoUnit.DAYS).minus(1, ChronoUnit.MILLIS);
        Instant sampleTs = exportDayStart.plus(1, ChronoUnit.HOURS);
        when(queryStore.query(
                eq("root.platform.devices.demo"),
                eq("temperature"),
                eq("value"),
                eq(exportDayStart),
                eq(exportDayEnd),
                eq(101)
        )).thenReturn(List.of(new VariableHistoryService.VariableHistorySample(sampleTs, 21.5, null)));

        HistorianColdArchiveService.ColdArchiveRunResult result = service.exportEligibleDay();

        assertThat(result.ran()).isFalse();
        assertThat(result.exportedSeries()).isZero();
        assertThat(result.skipReason()).contains("export failed for 1 series");
        assertThat(result.skipReason()).contains("disk full");
    }
}
