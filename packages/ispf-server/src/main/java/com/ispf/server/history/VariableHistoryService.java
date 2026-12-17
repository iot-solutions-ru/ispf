package com.ispf.server.history;

import tools.jackson.databind.ObjectMapper;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.FieldDefinition;
import com.ispf.core.model.FieldType;
import com.ispf.core.model.DataRecordValues;
import com.ispf.core.object.HistorySampleMode;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.config.ClusterProperties;
import com.ispf.server.config.VariableHistoryProperties;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.PlatformLeaderLockService;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.persistence.VariableSampleRepository;
import com.ispf.server.persistence.entity.ObjectVariableEntity;
import com.ispf.server.persistence.entity.VariableSampleEntity;
import com.ispf.server.object.CoalescedTelemetryUpdate;
import com.ispf.server.object.ObjectChangeEvent;
import com.ispf.server.object.ObjectChangeType;
import com.ispf.server.platform.analytics.engine.AnalyticsOnChangeTrigger;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class VariableHistoryService {

    private static final String RETENTION_LOCK = "variable_history_retention";

    /** Historian field storing full {@link DataRecord} JSON in {@code value_text}. */
    public static final String RECORD_SNAPSHOT_FIELD = "$record";

    private static final int RECORD_SNAPSHOT_MAX_CHARS = 65_536;

    private final VariableHistoryProperties properties;
    private final VariableSampleRepository sampleRepository;
    private final ObjectVariableRepository variableRepository;
    private final ObjectManager objectManager;
    private final ObjectMapper objectMapper;
    private final PlatformLeaderLockService leaderLockService;
    private final ClusterProperties clusterProperties;
    private final VariableHistoryAsyncWriter asyncWriter;
    private final VariableHistoryBatchPersister batchPersister;
    private final VariableHistoryQueryStore queryStore;
    private final HistorianQueryMetricsRecorder queryMetricsRecorder;
    private final ObjectProvider<AnalyticsOnChangeTrigger> analyticsOnChangeTrigger;
    private final ObjectProvider<HistorianRollupQueryService> rollupQueryService;
    private final ObjectProvider<HistorianRollupMaterializerService> rollupMaterializer;
    private final ObjectProvider<JdbcMssqlObservedAtRollupQueryService> observedAtRollupQueryService;
    private final HistorianIngressCompressor ingressCompressor;
    private final HistoryParquetExportGateway parquetExport;
    private final ObjectProvider<com.ispf.server.config.MssqlRelationalProperties> mssqlRelationalProperties;
    private final ObjectProvider<com.ispf.server.config.MysqlRelationalProperties> mysqlRelationalProperties;
    private final ObjectProvider<com.ispf.server.config.OracleRelationalProperties> oracleRelationalProperties;

    /** Last sample epoch ms per (path|var|field) for debounce. */
    private final ConcurrentHashMap<String, Long> lastSampleMs = new ConcurrentHashMap<>();
    private final HistorianSampledAtResolver sampledAtResolver = new HistorianSampledAtResolver();
    /** Short-lived cache for historyEnabled lookups on the hot path. */
    private final ConcurrentHashMap<String, HistorizedCacheEntry> historizedCache = new ConcurrentHashMap<>();
    /** Last historized record per variable for {@link HistorySampleMode#CHANGES_ONLY}. */
    private final ConcurrentHashMap<String, DataRecord> lastHistorizedRecord = new ConcurrentHashMap<>();
    private static final long HISTORIZED_CACHE_TTL_MS = 10_000;

    public VariableHistoryService(
            VariableHistoryProperties properties,
            VariableSampleRepository sampleRepository,
            ObjectVariableRepository variableRepository,
            ObjectManager objectManager,
            ObjectMapper objectMapper,
            PlatformLeaderLockService leaderLockService,
            ClusterProperties clusterProperties,
            VariableHistoryAsyncWriter asyncWriter,
            VariableHistoryBatchPersister batchPersister,
            VariableHistoryQueryStore queryStore,
            HistorianQueryMetricsRecorder queryMetricsRecorder,
            ObjectProvider<AnalyticsOnChangeTrigger> analyticsOnChangeTrigger,
            ObjectProvider<HistorianRollupQueryService> rollupQueryService,
            ObjectProvider<HistorianRollupMaterializerService> rollupMaterializer,
            ObjectProvider<JdbcMssqlObservedAtRollupQueryService> observedAtRollupQueryService,
            HistoryParquetExportGateway parquetExport,
            ObjectProvider<com.ispf.server.config.MssqlRelationalProperties> mssqlRelationalProperties,
            ObjectProvider<com.ispf.server.config.MysqlRelationalProperties> mysqlRelationalProperties,
            ObjectProvider<com.ispf.server.config.OracleRelationalProperties> oracleRelationalProperties
    ) {
        this.parquetExport = parquetExport;
        this.rollupMaterializer = rollupMaterializer;
        this.observedAtRollupQueryService = observedAtRollupQueryService;
        this.ingressCompressor = new HistorianIngressCompressor(
                properties.getExceptionDeadband(),
                properties.getSwingPerSecond()
        );
        this.properties = properties;
        this.sampleRepository = sampleRepository;
        this.variableRepository = variableRepository;
        this.objectManager = objectManager;
        this.objectMapper = objectMapper;
        this.leaderLockService = leaderLockService;
        this.clusterProperties = clusterProperties;
        this.asyncWriter = asyncWriter;
        this.batchPersister = batchPersister;
        this.queryStore = queryStore;
        this.queryMetricsRecorder = queryMetricsRecorder;
        this.analyticsOnChangeTrigger = analyticsOnChangeTrigger;
        this.rollupQueryService = rollupQueryService;
        this.mssqlRelationalProperties = mssqlRelationalProperties;
        this.mysqlRelationalProperties = mysqlRelationalProperties;
        this.oracleRelationalProperties = oracleRelationalProperties;
    }

    @EventListener
    public void onObjectChange(ObjectChangeEvent event) {
        if (event == null || event.path() == null || event.path().isBlank()) {
            return;
        }
        if (event.type() == ObjectChangeType.DELETED) {
            forgetPath(event.path());
        }
    }

    public void forgetPath(String objectPath) {
        if (objectPath == null || objectPath.isBlank()) {
            return;
        }
        String prefix = objectPath + "|";
        String descendant = objectPath + ".";
        lastSampleMs.keySet().removeIf(key -> keyBelongsToPath(key, objectPath, prefix, descendant));
        historizedCache.keySet().removeIf(key -> keyBelongsToPath(key, objectPath, prefix, descendant));
        lastHistorizedRecord.keySet().removeIf(key -> keyBelongsToPath(key, objectPath, prefix, descendant));
        ingressCompressor.forgetPrefix(objectPath);
    }

    public void forgetVariable(String objectPath, String variableName) {
        if (objectPath == null || variableName == null) {
            return;
        }
        String historizedKey = objectPath + "|" + variableName;
        String samplePrefix = historizedKey + "|";
        lastSampleMs.keySet().removeIf(key -> key.equals(historizedKey) || key.startsWith(samplePrefix));
        historizedCache.remove(historizedKey);
        lastHistorizedRecord.remove(historizedKey);
        ingressCompressor.forgetPrefix(samplePrefix.substring(0, samplePrefix.length() - 1));
    }

    /**
     * History policy changed. Drop the enabled-flag and changes-only caches, and keep the
     * sample interval so a settings request cannot open a new sample inside {@code minIntervalMs}.
     */
    public void refreshSamplingPolicy(String objectPath, String variableName) {
        if (objectPath == null || variableName == null) {
            return;
        }
        String historizedKey = objectPath + "|" + variableName;
        historizedCache.remove(historizedKey);
        lastHistorizedRecord.remove(historizedKey);
    }

    private static boolean keyBelongsToPath(String key, String objectPath, String prefix, String descendant) {
        return key.equals(objectPath)
                || key.startsWith(prefix)
                || key.startsWith(descendant);
    }

    public void recordVariableUpdate(String objectPath, String variableName) {
        recordVariableUpdate(objectPath, variableName, null);
    }

    public void recordVariableUpdate(String objectPath, String variableName, Instant observedAt) {
        enqueueSamples(collectSamples(objectPath, variableName, observedAt));
    }

    private List<VariableSampleEntity> collectSamples(String objectPath, String variableName, Instant observedAt) {
        if (!properties.isEnabled()) {
            return List.of();
        }
        if (properties.getExcludedVariables().contains(variableName)
                || variableName.startsWith("driver")) {
            return List.of();
        }
        if (!isHistorizedVariable(objectPath, variableName)) {
            return List.of();
        }

        Variable variable = objectManager.require(objectPath).getVariable(variableName).orElse(null);
        if (variable == null || variable.value().isEmpty()) {
            return List.of();
        }

        DataRecord record = variable.value().get();
        if (record.rowCount() == 0) {
            return List.of();
        }

        Instant now = Instant.now();
        long nowMs = now.toEpochMilli();
        Map<String, VariableSampleEntity> coalesced = new LinkedHashMap<>();
        Map<String, DataRecord> historizedCandidates = new LinkedHashMap<>();
        appendSamplesFromDataRecord(
                objectPath, variableName, record, observedAt, now, nowMs, coalesced, historizedCandidates, true
        );
        List<VariableSampleEntity> samples = new ArrayList<>();
        Set<String> acceptedHistorizedKeys = new HashSet<>();
        for (Map.Entry<String, VariableSampleEntity> entry : coalesced.entrySet()) {
            if (acceptDebouncedSample(entry.getKey(), entry.getValue(), nowMs)) {
                samples.add(entry.getValue());
                acceptedHistorizedKeys.add(historizedKeyFromDebounceKey(entry.getKey()));
            }
        }
        rememberAcceptedHistorizedRecords(historizedCandidates, acceptedHistorizedKeys);
        return samples;
    }

    /**
     * Records a historian sample with an explicit device measurement time (ADR-0020 observedAt).
     */
    public void recordObservedSample(
            String objectPath,
            String variableName,
            String fieldName,
            double value,
            Instant observedAt
    ) {
        if (!properties.isEnabled()) {
            return;
        }
        if (!isHistorizedVariable(objectPath, variableName)) {
            return;
        }
        Instant ingestedAt = Instant.now();
        Instant effectiveObserved = observedAt != null ? observedAt : ingestedAt;
        VariableSampleEntity sample = new VariableSampleEntity();
        sample.setObjectPath(objectPath);
        sample.setVariableName(variableName);
        sample.setFieldName(fieldName == null || fieldName.isBlank() ? "value" : fieldName);
        sample.setSampledAt(ingestedAt);
        sample.setObservedAt(effectiveObserved);
        sample.setValueDouble(value);
        if (asyncWriter.isAsyncEnabled()) {
            asyncWriter.enqueue(List.of(sample));
        } else {
            batchPersister.persistOne(sample);
        }
    }

    /**
     * High-throughput path: samples numeric fields from the supplied {@link DataRecord} without re-reading
     * the in-memory variable (used by {@link TelemetryHistorianFastPath}).
     */
    public void recordFromDataRecord(
            String objectPath,
            String variableName,
            DataRecord record,
            Instant observedAt
    ) {
        if (!properties.isEnabled() || record == null || record.rowCount() == 0) {
            return;
        }
        if (properties.getExcludedVariables().contains(variableName)
                || variableName.startsWith("driver")) {
            return;
        }
        if (!isHistorizedVariable(objectPath, variableName)) {
            return;
        }
        enqueueFromDataRecord(objectPath, variableName, record, observedAt, true);
    }

    /**
     * Fast path when {@link TelemetryHistorianFastPath} already verified historian interest.
     * Skips the JSON record snapshot so a numeric sample does not serialize on the ingress thread.
     */
    public void recordFromDataRecordTrusted(
            String objectPath,
            String variableName,
            DataRecord record,
            Instant observedAt
    ) {
        if (!properties.isEnabled() || record == null || record.rowCount() == 0) {
            return;
        }
        if (properties.getExcludedVariables().contains(variableName)
                || variableName.startsWith("driver")) {
            return;
        }
        enqueueFromDataRecord(objectPath, variableName, record, observedAt, snapshotUseful(record));
    }

    /**
     * Batch trusted fast-path enqueue (single {@link VariableHistoryAsyncWriter#enqueue} per ingress drain batch).
     */
    public void recordFromDataRecordsTrusted(List<CoalescedTelemetryUpdate> updates) {
        if (!properties.isEnabled() || updates.isEmpty()) {
            return;
        }
        long nowMs = System.currentTimeMillis();
        Instant now = Instant.ofEpochMilli(nowMs);
        Map<String, VariableSampleEntity> coalesced = new LinkedHashMap<>();
        Map<String, DataRecord> historizedCandidates = new LinkedHashMap<>();
        for (CoalescedTelemetryUpdate update : updates) {
            if (update.value() == null || update.value().rowCount() == 0) {
                continue;
            }
            if (properties.getExcludedVariables().contains(update.variableName())
                    || update.variableName().startsWith("driver")) {
                continue;
            }
            appendSamplesFromDataRecord(
                    update.path(),
                    update.variableName(),
                    update.value(),
                    update.observedAt(),
                    now,
                    nowMs,
                    coalesced,
                    historizedCandidates,
                    snapshotUseful(update.value())
            );
        }
        List<VariableSampleEntity> samples = new ArrayList<>(coalesced.size());
        Set<String> acceptedHistorizedKeys = new HashSet<>();
        for (Map.Entry<String, VariableSampleEntity> entry : coalesced.entrySet()) {
            if (!acceptDebouncedSample(entry.getKey(), entry.getValue(), nowMs)) {
                continue;
            }
            samples.add(entry.getValue());
            acceptedHistorizedKeys.add(historizedKeyFromDebounceKey(entry.getKey()));
        }
        rememberAcceptedHistorizedRecords(historizedCandidates, acceptedHistorizedKeys);
        enqueueSamples(samples);
    }

    private boolean acceptDebouncedSample(String debounceKey, VariableSampleEntity sample, long fallbackMs) {
        long debounceMs = sample.getObservedAt() != null
                ? sample.getObservedAt().toEpochMilli()
                : fallbackMs;
        Long lastMs = lastSampleMs.get(debounceKey);
        if (lastMs != null && debounceMs - lastMs < properties.getMinIntervalMs()) {
            return false;
        }
        lastSampleMs.put(debounceKey, debounceMs);
        return true;
    }

    /**
     * Numeric-only fast-path samples skip the JSON snapshot. A text field such as {@code unit}
     * is not recoverable from the numeric columns, so those records keep the snapshot.
     */
    private static boolean snapshotUseful(DataRecord record) {
        if (record.schema() == null || record.schema().fields() == null) {
            return true;
        }
        for (FieldDefinition field : record.schema().fields()) {
            FieldType type = field.type();
            if (type != FieldType.DOUBLE && type != FieldType.INTEGER && type != FieldType.LONG && type != FieldType.BOOLEAN) {
                return true;
            }
        }
        return false;
    }

    private void enqueueFromDataRecord(
            String objectPath,
            String variableName,
            DataRecord record,
            Instant observedAt,
            boolean snapshot
    ) {
        long nowMs = System.currentTimeMillis();
        Instant now = Instant.ofEpochMilli(nowMs);
        List<VariableSampleEntity> samples = new ArrayList<>();
        appendSamplesFromDataRecord(objectPath, variableName, record, observedAt, now, nowMs, samples, snapshot);
        enqueueSamples(samples);
    }

    private void appendSamplesFromDataRecord(
            String objectPath,
            String variableName,
            DataRecord record,
            Instant observedAt,
            Instant now,
            long nowMs,
            Map<String, VariableSampleEntity> samples,
            Map<String, DataRecord> historizedCandidates,
            boolean snapshot
    ) {
        if (!acceptHistorianSample(objectPath, variableName, record)) {
            return;
        }
        historizedCandidates.put(objectPath + "|" + variableName, record);
        Instant effectiveObserved = observedAt != null ? observedAt : now;

        for (var field : record.schema().fields()) {
            String fieldName = field.name();
            Object raw = record.firstRow().get(fieldName);
            Optional<Double> numeric = toNumeric(raw);
            if (numeric.isEmpty()) {
                continue;
            }
            String debounceKey = objectPath + "|" + variableName + "|" + fieldName;
            VariableSampleEntity sample = new VariableSampleEntity();
            sample.setObjectPath(objectPath);
            sample.setVariableName(variableName);
            sample.setFieldName(fieldName);
            sample.setSampledAt(sampledAtResolver.resolve(
                    properties.isBenchmarkSpreadSampledAt(),
                    debounceKey,
                    effectiveObserved,
                    now
            ));
            sample.setObservedAt(effectiveObserved);
            sample.setValueDouble(numeric.get());
            applyRowQuality(sample, record);
            samples.put(debounceKey, sample);
        }
        if (snapshot && properties.isRecordSnapshotEnabled()) {
            appendRecordSnapshot(objectPath, variableName, record, observedAt, now, samples);
        }
    }

    private void appendRecordSnapshot(
            String objectPath,
            String variableName,
            DataRecord record,
            Instant observedAt,
            Instant now,
            Map<String, VariableSampleEntity> samples
    ) {
        if (!properties.isRecordSnapshotEnabled()) {
            return;
        }
        String json = serializeRecordSnapshot(record);
        String debounceKey = objectPath + "|" + variableName + "|" + RECORD_SNAPSHOT_FIELD;
        Instant effectiveObserved = observedAt != null ? observedAt : now;
        VariableSampleEntity sample = new VariableSampleEntity();
        sample.setObjectPath(objectPath);
        sample.setVariableName(variableName);
        sample.setFieldName(RECORD_SNAPSHOT_FIELD);
        sample.setSampledAt(sampledAtResolver.resolve(
                properties.isBenchmarkSpreadSampledAt(),
                debounceKey,
                effectiveObserved,
                now
        ));
        sample.setObservedAt(effectiveObserved);
        sample.setValueText(json);
        applyRowQuality(sample, record);
        samples.put(debounceKey, sample);
    }

    /** Copies the live row {@code quality} field. Absent or unrecognized stays null, not GOOD. */
    private static void applyRowQuality(VariableSampleEntity sample, DataRecord record) {
        Object raw = record.firstRow().get("quality");
        sample.setQuality(raw instanceof String text ? VariableHistoryWriteRecord.normalizeQuality(text) : null);
    }

    private String serializeRecordSnapshot(DataRecord record) {
        String json;
        try {
            json = objectMapper.writeValueAsString(record);
        } catch (RuntimeException ex) {
            throw new IllegalStateException("record snapshot serialization failed", ex);
        }
        return requireCompleteSnapshot(json);
    }

    static String requireCompleteSnapshot(String json) {
        if (json == null) {
            throw new IllegalStateException("record snapshot serialization failed");
        }
        if (json.length() > RECORD_SNAPSHOT_MAX_CHARS) {
            throw new IllegalArgumentException(
                    "record snapshot exceeds " + RECORD_SNAPSHOT_MAX_CHARS + " characters"
            );
        }
        return json;
    }

    private void appendSamplesFromDataRecord(
            String objectPath,
            String variableName,
            DataRecord record,
            Instant observedAt,
            Instant now,
            long nowMs,
            List<VariableSampleEntity> samples,
            boolean snapshot
    ) {
        Map<String, VariableSampleEntity> coalesced = new LinkedHashMap<>();
        Map<String, DataRecord> historizedCandidates = new LinkedHashMap<>();
        appendSamplesFromDataRecord(
                objectPath, variableName, record, observedAt, now, nowMs, coalesced, historizedCandidates, snapshot
        );
        Set<String> acceptedHistorizedKeys = new HashSet<>();
        for (Map.Entry<String, VariableSampleEntity> entry : coalesced.entrySet()) {
            if (acceptDebouncedSample(entry.getKey(), entry.getValue(), nowMs)) {
                samples.add(entry.getValue());
                acceptedHistorizedKeys.add(historizedKeyFromDebounceKey(entry.getKey()));
            }
        }
        rememberAcceptedHistorizedRecords(historizedCandidates, acceptedHistorizedKeys);
    }

    private void noteLateSamples(List<VariableSampleEntity> samples) {
        HistorianRollupMaterializerService materializer = rollupMaterializer.getIfAvailable();
        if (materializer == null) {
            return;
        }
        Instant now = Instant.now();
        for (VariableSampleEntity sample : samples) {
            if ("$record".equals(sample.getFieldName())) {
                continue;
            }
            Instant effective = sample.getObservedAt() != null ? sample.getObservedAt() : sample.getSampledAt();
            if (effective != null && effective.isBefore(now.minusSeconds(60))) {
                materializer.noteLateSample(
                        sample.getObjectPath(),
                        sample.getVariableName(),
                        sample.getFieldName(),
                        effective
                );
            }
        }
    }

    private void enqueueSamples(List<VariableSampleEntity> samples) {
        if (samples.isEmpty()) {
            return;
        }
        if (ingressCompressor.enabled()) {
            samples.removeIf(sample -> !ingressCompressor.accept(
                    sample.getObjectPath() + "|" + sample.getVariableName() + "|" + sample.getFieldName(),
                    sample.getObservedAt() != null ? sample.getObservedAt() : sample.getSampledAt(),
                    sample.getValueDouble()
            ));
            if (samples.isEmpty()) {
                return;
            }
        }
        noteLateSamples(samples);
        if (asyncWriter.isAsyncEnabled()) {
            asyncWriter.enqueue(samples);
        } else {
            batchPersister.persistBatch(samples);
        }
        analyticsOnChangeTrigger.ifAvailable(trigger -> {
            for (VariableSampleEntity sample : samples) {
                trigger.onSourceSample(sample.getObjectPath(), sample.getVariableName());
            }
        });
    }

    @Transactional(readOnly = true)
    public VariableHistoryResponse query(
            String objectPath,
            String variableName,
            String fieldName,
            Instant from,
            Instant to,
            int limit
    ) {
        PlatformObject object = objectManager.require(objectPath);
        String canonicalPath = object.path() != null ? object.path() : objectPath;
        if (object.getVariable(variableName).isEmpty()) {
            throw new IllegalArgumentException("Unknown variable: " + variableName);
        }

        String field = fieldName == null || fieldName.isBlank() ? "value" : fieldName;

        if (!isHistorizedVariable(canonicalPath, variableName)) {
            return new VariableHistoryResponse(canonicalPath, variableName, field, List.of());
        }

        if (limit < 0) {
            throw new IllegalArgumentException("History limit must not be negative");
        }
        if (limit == 0) {
            return new VariableHistoryResponse(canonicalPath, variableName, field, List.of());
        }
        int cappedLimit = Math.min(limit, 10_000);

        long started = System.nanoTime();
        List<VariableHistorySample> samples;
        try {
            samples = queryStore.query(
                    canonicalPath,
                    variableName,
                    field,
                    from,
                    to,
                    cappedLimit
            );
        } finally {
            queryMetricsRecorder.recordRawQuery(
                    java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            );
        }

        return new VariableHistoryResponse(canonicalPath, variableName, field, samples);
    }

    /**
     * Aggregate reads stay outside a single ambient JDBC transaction: ClickHouse / rollup
     * paths must not hold a Postgres connection open for the HTTP round-trip, and JDBC
     * repositories still open their own short read-only transactions per call.
     */
    public VariableHistoryAggregateResponse aggregate(
            String objectPath,
            String variableName,
            String fieldName,
            Instant from,
            Instant to,
            String bucketSpec,
            int maxBuckets
    ) {
        return aggregateWindow(objectPath, variableName, fieldName, from, to, bucketSpec, maxBuckets, true);
    }

    /** Bindings need partial edge buckets computed from the actual requested timestamps. */
    public VariableHistoryAggregateResponse aggregateRawWindow(
            String objectPath, String variableName, String fieldName, Instant from, Instant to,
            String bucketSpec, int maxBuckets
    ) {
        return aggregateWindow(objectPath, variableName, fieldName, from, to, bucketSpec, maxBuckets, false);
    }

    private VariableHistoryAggregateResponse aggregateWindow(
            String objectPath, String variableName, String fieldName, Instant from, Instant to,
            String bucketSpec, int maxBuckets, boolean allowRollups
    ) {
        PlatformObject object = objectManager.require(objectPath);
        String canonicalPath = object.path() != null ? object.path() : objectPath;
        String field = fieldName == null || fieldName.isBlank() ? "value" : fieldName;
        Duration bucket = parseBucket(bucketSpec);
        if (object.getVariable(variableName).isEmpty()) {
            return new VariableHistoryAggregateResponse(
                    canonicalPath,
                    variableName,
                    field,
                    formatBucket(bucket),
                    List.of(),
                    "none"
            );
        }
        Instant resolvedTo = to != null ? to : Instant.now();
        Instant resolvedFrom = from != null ? from : resolveHistoryStart(canonicalPath, variableName, resolvedTo);
        if (resolvedFrom.isAfter(resolvedTo)) {
            return new VariableHistoryAggregateResponse(
                    canonicalPath,
                    variableName,
                    field,
                    formatBucket(bucket),
                    List.of(),
                    "none"
            );
        }

        if (!isHistorizedVariable(canonicalPath, variableName)) {
            return new VariableHistoryAggregateResponse(
                    canonicalPath,
                    variableName,
                    field,
                    formatBucket(bucket),
                    List.of(),
                    "none"
            );
        }

        if (maxBuckets < 0) {
            throw new IllegalArgumentException("History limit must not be negative");
        }
        if (maxBuckets == 0) {
            return new VariableHistoryAggregateResponse(
                    canonicalPath,
                    variableName,
                    field,
                    formatBucket(bucket),
                    List.of(),
                    "none"
            );
        }
        int cappedBuckets = Math.min(maxBuckets, 2_000);
        long started = System.nanoTime();
        List<VariableHistoryBucket> result;
        String dataSource = "raw";
        try {
            HistorianRollupQueryService rollupSvc = allowRollups ? rollupQueryService.getIfAvailable() : null;
            Optional<HistorianRollupQueryService.RollupQueryResult> rollup = rollupSvc != null
                    ? rollupSvc.tryRollupQuery(
                            canonicalPath,
                            variableName,
                            field,
                            resolvedFrom,
                            resolvedTo,
                            bucket,
                            cappedBuckets
                    )
                    : Optional.empty();
            if (rollup.isPresent()) {
                result = rollup.orElseThrow().buckets();
                dataSource = rollup.orElseThrow().dataSource();
            } else {
                JdbcMssqlObservedAtRollupQueryService observedSvc = observedAtRollupQueryService.getIfAvailable();
                Optional<HistorianRollupQueryService.RollupQueryResult> observed = observedSvc != null
                        ? observedSvc.tryAggregate(
                                canonicalPath,
                                variableName,
                                field,
                                resolvedFrom,
                                resolvedTo,
                                bucket,
                                cappedBuckets
                        )
                        : Optional.empty();
                if (observed.isPresent()) {
                    result = observed.orElseThrow().buckets();
                    dataSource = observed.orElseThrow().dataSource();
                } else {
                    result = queryStore.aggregateBuckets(
                            canonicalPath,
                            variableName,
                            field,
                            resolvedFrom,
                            resolvedTo,
                            bucket,
                            cappedBuckets
                    );
                }
            }
        } finally {
            queryMetricsRecorder.recordAggregateQuery(
                    java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            );
        }

        return new VariableHistoryAggregateResponse(
                canonicalPath,
                variableName,
                field,
                formatBucket(bucket),
                result,
                dataSource
        );
    }

    public static Duration parseBucket(String bucketSpec) {
        if (bucketSpec == null || bucketSpec.isBlank()) {
            throw new IllegalArgumentException("Bucket is required");
        }
        String normalized = bucketSpec.trim().toLowerCase(Locale.ROOT);
        Duration duration = switch (normalized) {
            case "1m" -> Duration.ofMinutes(1);
            case "5m" -> Duration.ofMinutes(5);
            case "15m" -> Duration.ofMinutes(15);
            case "30m" -> Duration.ofMinutes(30);
            case "1h" -> Duration.ofHours(1);
            case "6h" -> Duration.ofHours(6);
            case "8h" -> Duration.ofHours(8);
            case "1d" -> Duration.ofDays(1);
            default -> throw new IllegalArgumentException("Unsupported bucket: " + bucketSpec);
        };
        if (duration.compareTo(Duration.ofMinutes(1)) < 0 || duration.compareTo(Duration.ofDays(7)) > 0) {
            throw new IllegalArgumentException("Unsupported bucket: " + bucketSpec);
        }
        return duration;
    }

    private Instant resolveHistoryStart(String objectPath, String variableName, Instant to) {
        int retentionDays = variableRepository.findByObjectPathAndName(objectPath, variableName)
                .map(this::resolveRetentionDays)
                .orElseGet(() -> clampRetentionDays(properties.getRetentionDays()));
        return to.minus(Math.max(retentionDays, 1), ChronoUnit.DAYS);
    }

    public static String formatBucket(Duration bucket) {
        long seconds = bucket.getSeconds();
        if (seconds % 86_400 == 0) {
            return (seconds / 86_400) + "d";
        }
        if (seconds % 3_600 == 0) {
            return (seconds / 3_600) + "h";
        }
        return (seconds / 60) + "m";
    }

    @Transactional(readOnly = true)
    public String exportCsv(
            String objectPath,
            String variableName,
            String fieldName,
            Instant from,
            Instant to,
            int limit
    ) {
        VariableHistoryResponse response = query(objectPath, variableName, fieldName, from, to, limit);
        StringBuilder csv = new StringBuilder("timestamp,field,value\n");
        for (VariableHistorySample sample : response.samples()) {
            csv.append(sample.ts()).append(',');
            csv.append(response.field()).append(',');
            csv.append(sample.value() != null ? sample.value() : "").append('\n');
        }
        return csv.toString();
    }

    @Transactional(readOnly = true)
    public void streamCsv(
            String objectPath,
            String variableName,
            String fieldName,
            Instant from,
            Instant to,
            int limit,
            OutputStream outputStream
    ) throws IOException {
        VariableHistoryResponse response = query(objectPath, variableName, fieldName, from, to, limit);
        outputStream.write("timestamp,field,value\n".getBytes(StandardCharsets.UTF_8));
        for (VariableHistorySample sample : response.samples()) {
            String line = sample.ts() + "," + response.field() + ","
                    + (sample.value() != null ? sample.value() : "") + "\n";
            outputStream.write(line.getBytes(StandardCharsets.UTF_8));
        }
        outputStream.flush();
    }

    @Transactional(readOnly = true)
    public byte[] exportJson(
            String objectPath,
            String variableName,
            String fieldName,
            Instant from,
            Instant to,
            int limit
    ) {
        VariableHistoryResponse response = query(objectPath, variableName, fieldName, from, to, limit);
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(response);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize history export", ex);
        }
    }

    /**
     * Interim bulk export format for Parquet cold-tier (BL-163): one JSON object per sample line.
     */
    @Transactional(readOnly = true)
    public void streamJsonLines(
            String objectPath,
            String variableName,
            String fieldName,
            Instant from,
            Instant to,
            int limit,
            OutputStream outputStream
    ) throws IOException {
        VariableHistoryResponse response = query(objectPath, variableName, fieldName, from, to, limit);
        for (VariableHistorySample sample : response.samples()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("objectPath", response.objectPath());
            row.put("variableName", response.variableName());
            row.put("field", response.field());
            row.put("timestamp", sample.ts() != null ? sample.ts().toString() : null);
            row.put("value", sample.value());
            row.put("text", sample.text());
            if (sample.ingestedAt() != null) {
                row.put("ingestedAt", sample.ingestedAt().toString());
            }
            outputStream.write(objectMapper.writeValueAsBytes(row));
            outputStream.write('\n');
        }
        outputStream.flush();
    }

    @Transactional(readOnly = true)
    public byte[] exportParquet(
            String objectPath,
            String variableName,
            String fieldName,
            Instant from,
            Instant to,
            int limit
    ) throws IOException {
        VariableHistoryResponse response = query(objectPath, variableName, fieldName, from, to, limit);
        return parquetExport.export(response);
    }

    /** {@code false} when the optional ispf-export-parquet module is not deployed. */
    public boolean isParquetExportAvailable() {
        return parquetExport.isAvailable();
    }

    public static String exportInterimBulkFormat() {
        return "jsonl";
    }

    public static String exportFileName(String variableName, String field, String format) {
        String safeName = variableName.replaceAll("[^a-zA-Z0-9._-]", "_");
        String safeField = field.replaceAll("[^a-zA-Z0-9._-]", "_");
        return safeName + "-" + safeField + "." + format;
    }

    @Scheduled(cron = "0 15 3 * * *")
    @Transactional
    public void purgeExpiredSamples() {
        if (!properties.isEnabled()) {
            return;
        }
        if (!clusterProperties.isSchedulerActive()) {
            return;
        }
        leaderLockService.runExclusiveIfLeader(RETENTION_LOCK, Duration.ofHours(1), this::purgeExpiredSamplesInternal);
    }

    void purgeExpiredSamplesInternal() {
        if (!queryStore.supportsApplicationRetentionPurge()) {
            return;
        }
        Instant now = Instant.now();
        for (ObjectVariableEntity entity : variableRepository.findByHistoryEnabledTrue()) {
            int retentionDays = resolveRetentionDays(entity);
            if (retentionDays <= 0) {
                continue;
            }
            Instant cutoff = now.minus(retentionDays, ChronoUnit.DAYS);
            sampleRepository.deleteByObjectPathAndVariableNameAndSampledAtBefore(
                    entity.getObjectPath(),
                    entity.getName(),
                    cutoff
            );
        }
    }

    private boolean isHistorizedVariable(String objectPath, String variableName) {
        String cacheKey = objectPath + "|" + variableName;
        long nowMs = System.currentTimeMillis();
        HistorizedCacheEntry cached = historizedCache.get(cacheKey);
        if (cached != null && nowMs - cached.loadedAtMs() < HISTORIZED_CACHE_TTL_MS) {
            return cached.enabled();
        }
        boolean present = objectManager.tree().findByPath(objectPath)
                .map(node -> node.getVariable(variableName).isPresent())
                .orElse(false);
        if (!present) {
            forgetVariable(objectPath, variableName);
            historizedCache.put(cacheKey, new HistorizedCacheEntry(false, nowMs));
            return false;
        }
        boolean enabled = objectManager.tree().findByPath(objectPath)
                .flatMap(node -> node.getVariable(variableName))
                .map(Variable::historyEnabled)
                .orElse(false);
        historizedCache.put(cacheKey, new HistorizedCacheEntry(enabled, nowMs));
        pruneExpiredHistorizedCache(nowMs);
        return enabled;
    }

    private void pruneExpiredHistorizedCache(long nowMs) {
        historizedCache.entrySet().removeIf(entry -> nowMs - entry.getValue().loadedAtMs() >= HISTORIZED_CACHE_TTL_MS);
    }

    private record HistorizedCacheEntry(boolean enabled, long loadedAtMs) {}

    private boolean acceptHistorianSample(String objectPath, String variableName, DataRecord record) {
        HistorySampleMode mode = objectManager.tree().findByPath(objectPath)
                .flatMap(node -> node.getVariable(variableName))
                .map(Variable::historySampleMode)
                .orElse(HistorySampleMode.CHANGES_ONLY);
        if (mode == HistorySampleMode.ALL_VALUES) {
            return true;
        }
        String key = objectPath + "|" + variableName;
        DataRecord last = lastHistorizedRecord.get(key);
        return !DataRecordValues.equal(last, record);
    }

    private void rememberAcceptedHistorizedRecords(
            Map<String, DataRecord> historizedCandidates,
            Set<String> acceptedHistorizedKeys
    ) {
        for (String key : acceptedHistorizedKeys) {
            DataRecord record = historizedCandidates.get(key);
            if (record != null) {
                lastHistorizedRecord.put(key, record);
            }
        }
    }

    private static String historizedKeyFromDebounceKey(String debounceKey) {
        int first = debounceKey.indexOf('|');
        if (first < 0) {
            return debounceKey;
        }
        int second = debounceKey.indexOf('|', first + 1);
        return second < 0 ? debounceKey : debounceKey.substring(0, second);
    }

    private int resolveRetentionDays(ObjectVariableEntity entity) {
        int days = entity.getHistoryRetentionDays() != null
                ? entity.getHistoryRetentionDays()
                : properties.getRetentionDays();
        return clampRetentionDays(days);
    }

    /** Single-engine (MSSQL, MySQL, or Oracle): cap above max and treat ≤0 (unlimited) as the named ceiling. */
    int clampRetentionDays(int days) {
        int cap = singleEngineMaxRetentionDays();
        if (cap <= 0) {
            return days;
        }
        if (days <= 0 || days > cap) {
            return cap;
        }
        return days;
    }

    /** Ceiling of the active single-engine profile, or 0 when none is on. */
    private int singleEngineMaxRetentionDays() {
        com.ispf.server.config.MssqlRelationalProperties mssql = mssqlRelationalProperties.getIfAvailable();
        if (mssql != null && mssql.isSingleEngine()) {
            return mssql.getMaxRetentionDays();
        }
        com.ispf.server.config.MysqlRelationalProperties mysql = mysqlRelationalProperties.getIfAvailable();
        if (mysql != null && mysql.isSingleEngine()) {
            return mysql.getMaxRetentionDays();
        }
        com.ispf.server.config.OracleRelationalProperties oracle = oracleRelationalProperties.getIfAvailable();
        if (oracle != null && oracle.isSingleEngine()) {
            return oracle.getMaxRetentionDays();
        }
        return 0;
    }

    private static Optional<Double> toNumeric(Object raw) {
        if (raw == null) {
            return Optional.empty();
        }
        if (raw instanceof Boolean bool) {
            return Optional.of(bool ? 1.0 : 0.0);
        }
        if (raw instanceof Number number) {
            double value = number.doubleValue();
            return Double.isFinite(value) ? Optional.of(value) : Optional.empty();
        }
        if (raw instanceof String text && !text.isBlank()) {
            try {
                double value = Double.parseDouble(text.trim());
                return Double.isFinite(value) ? Optional.of(value) : Optional.empty();
            } catch (NumberFormatException ignored) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    public record VariableHistorySample(
            Instant ts,
            Double value,
            String text,
            Instant ingestedAt,
            String quality
    ) {
        public VariableHistorySample(Instant ts, Double value, String text) {
            this(ts, value, text, null, null);
        }

        public VariableHistorySample(Instant ts, Double value, String text, Instant ingestedAt) {
            this(ts, value, text, ingestedAt, null);
        }
    }

    public record VariableHistoryResponse(
            String objectPath,
            String variableName,
            String field,
            List<VariableHistorySample> samples
    ) {
    }

    public record VariableHistoryBucket(Instant ts, Double avg, Double min, Double max, int count) {
    }

    public record VariableHistoryAggregateResponse(
            String objectPath,
            String variableName,
            String field,
            String bucket,
            List<VariableHistoryBucket> buckets,
            String dataSource
    ) {
    }
}
