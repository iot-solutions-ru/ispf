package com.ispf.server.history;

import com.ispf.server.config.HistorianTierProfile;
import com.ispf.server.config.HistorianTierProperties;
import com.ispf.server.platform.AutomationMetricsRecorder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TierRoutingVariableHistoryWriteStoreTest {

    private HistorianTierProperties tierProperties;
    private JdbcVariableHistoryWriteStore hotStore;
    private ClickHouseWarmTierWriteStore warmStore;
    private TierRoutingVariableHistoryWriteStore router;

    @BeforeEach
    void setUp() {
        tierProperties = new HistorianTierProperties();
        HistorianTierProfile hot = tierProperties.hotTier();
        hot.setRetentionDays(7);
        hot.setDualWriteEnabled(false);
        HistorianTierProfile warm = tierProperties.warmTier();
        warm.setEnabled(true);
        warm.setStore("clickhouse");

        hotStore = mock(JdbcVariableHistoryWriteStore.class);
        warmStore = mock(ClickHouseWarmTierWriteStore.class);
        when(warmStore.isConfigured()).thenReturn(true);
        router = new TierRoutingVariableHistoryWriteStore(
                tierProperties,
                hotStore,
                warmStore,
                new AutomationMetricsRecorder(Optional.of(new SimpleMeterRegistry()))
        );
    }

    @Test
    void asyncRetryDoesNotRepeatCommittedHotPartition() {
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(
                new org.springframework.jdbc.datasource.DriverManagerDataSource(
                        "jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("""
                CREATE TABLE variable_samples (
                    object_path VARCHAR, variable_name VARCHAR, field_name VARCHAR,
                    sampled_at TIMESTAMP, observed_at TIMESTAMP, value_double DOUBLE, value_text VARCHAR, quality VARCHAR)
                """);
        var metrics = mock(AutomationMetricsRecorder.class);
        var jdbcRouter = new TierRoutingVariableHistoryWriteStore(
                tierProperties, new JdbcVariableHistoryWriteStore(jdbc), warmStore, metrics);
        var writer = new VariableHistoryAsyncWriter(new com.ispf.server.config.VariableHistoryProperties(),
                new VariableHistoryBatchPersister(jdbcRouter), metrics);
        var recent = new com.ispf.server.persistence.entity.VariableSampleEntity();
        recent.setSampledAt(Instant.now());
        recent.setValueDouble(42d);
        var aged = new com.ispf.server.persistence.entity.VariableSampleEntity();
        aged.setSampledAt(Instant.now().minus(10, ChronoUnit.DAYS));
        doThrow(new IllegalStateException("temporary")).doNothing().when(warmStore).appendBatch(anyList());
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(writer, "flushBatch", List.of(recent, aged));
        assertThat(jdbc.queryForList("SELECT value_double FROM variable_samples", Double.class)).containsExactly(42d);
        verify(warmStore, times(2)).appendBatch(List.of(VariableHistoryWriteRecord.fromEntity(aged)));
        verify(metrics, times(2)).recordVariableHistoryFlushed(1);
    }

    @Test
    void routesRecentSamplesToHotStoreOnly() {
        Instant now = Instant.now();
        VariableHistoryWriteRecord recent = record(now.minus(1, ChronoUnit.HOURS), now);

        router.appendBatch(List.of(recent));

        verify(hotStore).appendBatch(List.of(recent));
        verify(warmStore, never()).appendBatch(anyList());
    }

    @Test
    void routesAgedSamplesToWarmStoreOnly() {
        Instant now = Instant.now();
        Instant observed = now.minus(10, ChronoUnit.DAYS);
        VariableHistoryWriteRecord aged = record(observed, now);

        router.appendBatch(List.of(aged));

        verify(warmStore).appendBatch(List.of(aged));
        verify(hotStore, never()).appendBatch(anyList());
    }

    @Test
    void splitsMixedBatchAcrossTiers() {
        Instant now = Instant.now();
        VariableHistoryWriteRecord recent = record(now.minus(2, ChronoUnit.HOURS), now);
        VariableHistoryWriteRecord aged = record(now.minus(14, ChronoUnit.DAYS), now);

        router.appendBatch(List.of(recent, aged));

        verify(hotStore).appendBatch(List.of(recent));
        verify(warmStore).appendBatch(List.of(aged));
    }

    @Test
    void dualWritesRecentHotSamplesWhenEnabled() {
        tierProperties.hotTier().setDualWriteEnabled(true);
        Instant now = Instant.now();
        VariableHistoryWriteRecord recent = record(now.minus(1, ChronoUnit.HOURS), now);

        router.appendBatch(List.of(recent));

        verify(hotStore).appendBatch(List.of(recent));
        verify(warmStore).appendBestEffort(List.of(recent));
    }

    @Test
    void warmAppendFailureIsMeteredAndRetryDoesNotRewriteHot() {
        tierProperties.hotTier().setDualWriteEnabled(true);
        Instant now = Instant.now();
        VariableHistoryWriteRecord recent = record(now.minus(1, ChronoUnit.HOURS), now);
        doThrow(new IllegalStateException("warm down"))
                .when(warmStore)
                .appendBestEffort(List.of(recent));

        router.appendBatch(List.of(recent));
        router.appendBatch(List.of(recent));

        verify(hotStore, times(1)).appendBatch(List.of(recent));
        verify(warmStore, times(2)).appendBestEffort(List.of(recent));
        assertThat(router.aheadSize()).isEqualTo(1);
    }

    @Test
    void failedWarmWritesDoNotGrowAheadSetPastCap() {
        tierProperties.hotTier().setDualWriteEnabled(true);
        router = new TierRoutingVariableHistoryWriteStore(
                tierProperties,
                hotStore,
                warmStore,
                new AutomationMetricsRecorder(Optional.of(new SimpleMeterRegistry())),
                3
        );
        doThrow(new IllegalStateException("warm down")).when(warmStore).appendBestEffort(anyList());

        Instant now = Instant.now();
        for (int i = 0; i < 8; i++) {
            VariableHistoryWriteRecord recent = record(now.minus(1, ChronoUnit.HOURS).plusSeconds(i), now.plusSeconds(i));
            router.appendBatch(List.of(recent));
        }

        assertThat(router.aheadSize()).isLessThanOrEqualTo(3);
    }

    @Test
    void classifiesByObservedAtNotIngestTime() {
        Instant hotCutoff = Instant.now().minus(7, ChronoUnit.DAYS);
        Instant observed = hotCutoff.minus(1, ChronoUnit.HOURS);
        VariableHistoryWriteRecord aged = record(observed, Instant.now());

        assertThat(TierRoutingVariableHistoryWriteStore.isWarmTierSample(aged, hotCutoff)).isTrue();
    }

    private static VariableHistoryWriteRecord record(Instant observedAt, Instant sampledAt) {
        return new VariableHistoryWriteRecord(
                "root.platform.devices.demo",
                "temperature",
                "value",
                sampledAt,
                observedAt,
                42.0,
                null,
                null
        );
    }
}
