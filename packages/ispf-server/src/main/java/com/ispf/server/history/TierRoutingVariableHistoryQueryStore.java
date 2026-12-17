package com.ispf.server.history;

import com.ispf.server.config.HistorianTierProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Routes historian reads: hot (JDBC) for recent samples, warm (ClickHouse) for older ranges (BL-159).
 */
@Service
@Primary
@ConditionalOnProperty(name = "ispf.historian.tiers.warm.enabled", havingValue = "true")
@ConditionalOnExpression("'${ispf.variable-history.store:jdbc}' != 'clickhouse' && '${ispf.variable-history.store:jdbc}' != 'cassandra' && '${ispf.variable-history.store:jdbc}' != 'scylla'")
class TierRoutingVariableHistoryQueryStore implements VariableHistoryQueryStore {

    private final HistorianTierProperties tierProperties;
    private final JdbcVariableHistoryQueryStore hotStore;
    private final ClickHouseWarmTierQueryStore warmStore;

    TierRoutingVariableHistoryQueryStore(
            HistorianTierProperties tierProperties,
            JdbcVariableHistoryQueryStore hotStore,
            ClickHouseWarmTierQueryStore warmStore
    ) {
        this.tierProperties = tierProperties;
        this.hotStore = hotStore;
        this.warmStore = warmStore;
    }

    @Override
    public List<VariableHistoryService.VariableHistorySample> query(
            String objectPath,
            String variableName,
            String fieldName,
            Instant from,
            Instant to,
            int limit
    ) {
        if (!warmRoutingActive()) {
            return hotStore.query(objectPath, variableName, fieldName, from, to, limit);
        }

        // Both stores include their endpoints. ClickHouse timestamps have millisecond precision.
        Instant boundary = hotCutoff();
        // When mirrored, the entire boundary millisecond belongs to ClickHouse.
        // Without dual writes JDBC remains authoritative from the exact cutoff.
        Instant cutoff = tierProperties.hotTier().isDualWriteEnabled()
                ? warmEnd(boundary).plusMillis(1) : boundary;
        if (from != null && !from.isBefore(cutoff)) {
            return hotStore.query(objectPath, variableName, fieldName, from, to, limit);
        }
        if (to != null && to.isBefore(cutoff)) {
            return warmStore.query(objectPath, variableName, fieldName, from, to, limit);
        }

        // Each store returns its newest N points in chronological order.
        var hotSamples = hotStore.query(objectPath, variableName, fieldName, cutoff, to, limit);
        if (hotSamples.size() >= limit) {
            return hotSamples;
        }
        var warmSamples = warmStore.query(
                objectPath, variableName, fieldName, from, warmEnd(cutoff), limit - hotSamples.size()
        );
        List<VariableHistoryService.VariableHistorySample> merged = new ArrayList<>(warmSamples.size() + hotSamples.size());
        merged.addAll(warmSamples);
        merged.addAll(hotSamples);
        return capSamples(merged, limit);
    }

    @Override
    public List<VariableHistoryService.VariableHistoryBucket> aggregateBuckets(
            String objectPath,
            String variableName,
            String fieldName,
            Instant from,
            Instant to,
            Duration bucket,
            int maxBuckets
    ) {
        if (!warmRoutingActive()) {
            return hotStore.aggregateBuckets(objectPath, variableName, fieldName, from, to, bucket, maxBuckets);
        }

        Instant hotCutoff = hotCutoff();
        if (!from.isBefore(hotCutoff)) {
            return hotStore.aggregateBuckets(objectPath, variableName, fieldName, from, to, bucket, maxBuckets);
        }
        if (to.isBefore(hotCutoff)) {
            return warmStore.aggregateBuckets(objectPath, variableName, fieldName, from, to, bucket, maxBuckets);
        }

        List<VariableHistoryService.VariableHistoryBucket> merged = new ArrayList<>();
        merged.addAll(warmStore.aggregateBuckets(objectPath, variableName, fieldName, from, hotCutoff, bucket, maxBuckets));
        merged.addAll(hotStore.aggregateBuckets(objectPath, variableName, fieldName, hotCutoff, to, bucket, maxBuckets));
        merged.sort(Comparator.comparing(VariableHistoryService.VariableHistoryBucket::ts));
        if (merged.size() > maxBuckets) {
            return merged.subList(merged.size() - maxBuckets, merged.size());
        }
        return merged;
    }

    @Override
    public boolean supportsApplicationRetentionPurge() {
        return hotStore.supportsApplicationRetentionPurge();
    }

    private boolean warmRoutingActive() {
        return tierProperties.warmTier().isEnabled() && warmStore.isConfigured();
    }

    static Instant warmEnd(Instant cutoff) {
        // Keep the millisecond containing a fractional cutoff when it can contain warm points.
        return cutoff.minusNanos(1).truncatedTo(ChronoUnit.MILLIS);
    }

    private Instant hotCutoff() {
        int hotRetentionDays = Math.max(tierProperties.hotTier().getRetentionDays(), 1);
        return Instant.now().minus(hotRetentionDays, ChronoUnit.DAYS);
    }

    private static List<VariableHistoryService.VariableHistorySample> capSamples(
            List<VariableHistoryService.VariableHistorySample> samples,
            int limit
    ) {
        if (samples.size() <= limit) {
            return samples;
        }
        return samples.subList(samples.size() - limit, samples.size());
    }
}
