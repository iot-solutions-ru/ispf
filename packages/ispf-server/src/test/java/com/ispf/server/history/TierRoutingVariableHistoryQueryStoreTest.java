package com.ispf.server.history;

import com.ispf.server.config.HistorianTierProfile;
import com.ispf.server.config.HistorianTierProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TierRoutingVariableHistoryQueryStoreTest {

    private HistorianTierProperties tierProperties;
    private JdbcVariableHistoryQueryStore hotStore;
    private ClickHouseWarmTierQueryStore warmStore;
    private TierRoutingVariableHistoryQueryStore router;

    @BeforeEach
    void setUp() {
        tierProperties = new HistorianTierProperties();
        HistorianTierProfile hot = tierProperties.hotTier();
        hot.setRetentionDays(7);
        HistorianTierProfile warm = tierProperties.warmTier();
        warm.setEnabled(true);
        warm.setStore("clickhouse");
        warm.getClickhouse().setUrl("http://localhost:8123");

        hotStore = mock(JdbcVariableHistoryQueryStore.class);
        warmStore = mock(ClickHouseWarmTierQueryStore.class);
        when(warmStore.isConfigured()).thenReturn(true);
        router = new TierRoutingVariableHistoryQueryStore(tierProperties, hotStore, warmStore);
    }

    @Test
    void combinesBoundaryBeforeLimitingBuckets() {
        Instant ts = Instant.now().minus(7, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        Duration width = Duration.ofHours(1);
        when(hotStore.aggregateBuckets(any(), any(), any(), any(), any(), eq(width), eq(1)))
                .thenReturn(List.of(new VariableHistoryService.VariableHistoryBucket(ts, 10d, 10d, 10d, 1)));
        when(warmStore.aggregateBuckets(any(), any(), any(), any(), any(), eq(width), eq(1)))
                .thenReturn(List.of(new VariableHistoryService.VariableHistoryBucket(ts, 20d, 19d, 21d, 3)));
        assertThat(router.aggregateBuckets("p", "v", "value", ts.minusSeconds(3600), ts.plusSeconds(7200), width, 1))
                .containsExactly(new VariableHistoryService.VariableHistoryBucket(ts, 17.5, 10d, 21d, 4));
    }

    @Test
    void routesRecentRangeToHotStoreOnly() {
        Instant now = Instant.now();
        Instant from = now.minus(2, ChronoUnit.DAYS);
        Instant to = now;
        List<VariableHistoryService.VariableHistorySample> expected = List.of(
                new VariableHistoryService.VariableHistorySample(from, 1.0, null)
        );
        when(hotStore.query("path", "temp", "value", from, to, 100)).thenReturn(expected);

        var result = router.query("path", "temp", "value", from, to, 100);

        assertThat(result).isEqualTo(expected);
        verify(warmStore, never()).query(any(), any(), any(), any(), any(), any(Integer.class));
    }

    @Test
    void routesOldRangeToWarmStoreOnly() {
        Instant now = Instant.now();
        Instant from = now.minus(30, ChronoUnit.DAYS);
        Instant to = now.minus(10, ChronoUnit.DAYS);
        List<VariableHistoryService.VariableHistorySample> expected = List.of(
                new VariableHistoryService.VariableHistorySample(from, 2.0, null)
        );
        when(warmStore.query("path", "temp", "value", from, to, 50)).thenReturn(expected);

        var result = router.query("path", "temp", "value", from, to, 50);

        assertThat(result).isEqualTo(expected);
        verify(hotStore, never()).query(any(), any(), any(), any(), any(), any(Integer.class));
    }

    @Test
    void mergesSpanningRangeAcrossHotAndWarm() {
        Instant now = Instant.now();
        Instant from = now.minus(14, ChronoUnit.DAYS);
        Instant to = now;

        when(warmStore.query(eq("path"), eq("temp"), eq("value"), eq(from), any(Instant.class), eq(99)))
                .thenReturn(List.of(new VariableHistoryService.VariableHistorySample(from, 1.0, null)));
        when(hotStore.query(eq("path"), eq("temp"), eq("value"), any(Instant.class), eq(to), eq(100)))
                .thenReturn(List.of(new VariableHistoryService.VariableHistorySample(to, 2.0, null)));

        var result = router.query("path", "temp", "value", from, to, 100);

        assertThat(result).hasSize(2);
        assertThat(result.getFirst().value()).isEqualTo(1.0);
        assertThat(result.get(1).value()).isEqualTo(2.0);
    }

    @Test
    void newestPointsFillLimitBeforeWarmRead() {
        Instant now = Instant.now();
        var latest = List.of(new VariableHistoryService.VariableHistorySample(now, 2.0, null));
        when(hotStore.query(eq("p"), eq("t"), eq("value"), any(Instant.class), eq(now), eq(1)))
                .thenReturn(latest);
        assertThat(router.query("p", "t", "value", now.minus(14, ChronoUnit.DAYS), now, 1))
                .isEqualTo(latest);
        verify(warmStore, never()).query(any(), any(), any(), any(), any(), any(Integer.class));
    }

    @Test
    void preservesOpenEndedBoundsWithinOneTier() {
        Instant recent = Instant.now().minus(1, ChronoUnit.DAYS);
        Instant old = recent.minus(14, ChronoUnit.DAYS);
        router.query("p", "t", "value", recent, null, 2);
        router.query("p", "t", "value", null, old, 2);
        verify(hotStore).query("p", "t", "value", recent, null, 2);
        verify(warmStore).query("p", "t", "value", null, old, 2);
    }

    @Test
    void routesAggregateOlderThanHotRetentionToWarm() {
        Instant now = Instant.now();
        Instant from = now.minus(30, ChronoUnit.DAYS);
        Instant to = now.minus(10, ChronoUnit.DAYS);
        Duration bucket = Duration.ofHours(1);
        List<VariableHistoryService.VariableHistoryBucket> expected = List.of(
                new VariableHistoryService.VariableHistoryBucket(from, 3.0, 2.0, 4.0, 5)
        );
        when(warmStore.aggregateBuckets("path", "temp", "value", from, to, bucket, 200)).thenReturn(expected);

        var result = router.aggregateBuckets("path", "temp", "value", from, to, bucket, 200);

        assertThat(result).isEqualTo(expected);
        verify(hotStore, never()).aggregateBuckets(any(), any(), any(), any(), any(), any(), any(Integer.class));
    }

    @Test
    void includesFractionalCutoffMillisecondOnlyWhenPartlyWarm() {
        Instant ms = Instant.parse("2026-01-01T00:00:00.123Z");
        assertThat(TierRoutingVariableHistoryQueryStore.warmEnd(ms)).isEqualTo(ms.minusMillis(1));
        assertThat(TierRoutingVariableHistoryQueryStore.warmEnd(ms.plusNanos(1))).isEqualTo(ms);
    }

    @Test
    void routesFractionalBoundaryAccordingToDualWriteMode() {
        Instant ms = Instant.parse("2026-01-02T10:00:00.123Z");
        Instant boundary = ms.plusNanos(345_000);
        Instant from = ms.minusSeconds(1);
        Instant to = ms.plusSeconds(1);
        router = new TierRoutingVariableHistoryQueryStore(tierProperties, hotStore, warmStore) {
            @Override
            Instant hotCutoff() {
                return boundary;
            }
        };
        tierProperties.hotTier().setDualWriteEnabled(false);
        router.query("path", "temp", "value", from, to, 100);
        verify(hotStore).query("path", "temp", "value", boundary, to, 100);
        verify(warmStore).query("path", "temp", "value", from, ms, 100);

        tierProperties.hotTier().setDualWriteEnabled(true);
        router.query("path", "temp", "value", from, to, 101);
        verify(hotStore).query("path", "temp", "value", ms.plusMillis(1), to, 101);
        verify(warmStore).query("path", "temp", "value", from, ms, 101);
    }
}
