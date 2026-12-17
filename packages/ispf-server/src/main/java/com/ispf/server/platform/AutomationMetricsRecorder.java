package com.ispf.server.platform;

import com.ispf.server.binding.SqlBindingValues;
import com.ispf.server.spi.WorkflowMetrics;
import com.ispf.server.spi.WorkflowStartTrigger;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import org.springframework.stereotype.Service;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class AutomationMetricsRecorder implements WorkflowMetrics {

    public enum EventFireSource {
        ALERT("alert"),
        API("api"),
        CORRELATOR("correlator"),
        FUNCTION("function"),
        INGRESS("ingress");

        private final String tag;

        EventFireSource(String tag) {
            this.tag = tag;
        }

        String tag() {
            return tag;
        }
    }

    public enum AlertRuleFailure {
        /** Condition or deactivate expression not computable, or anomaly history unreadable. */
        CONDITION("condition"),
        ERROR("error");

        private final String tag;

        AlertRuleFailure(String tag) {
            this.tag = tag;
        }

        String tag() {
            return tag;
        }
    }

    private final Optional<MeterRegistry> meterRegistry;
    private final AtomicLong objectChangeProcessed = new AtomicLong();
    private final AtomicLong alertEvaluationsCount = new AtomicLong();
    private final AtomicLong alertFiresCount = new AtomicLong();
    private final AtomicLong alertRuleFailuresCount = new AtomicLong();
    private final AtomicLong correlatorTriggersCount = new AtomicLong();
    private final AtomicLong correlatorErrorsCount = new AtomicLong();
    private final AtomicLong correlatorDispatchDroppedCount = new AtomicLong();
    private final AtomicLong correlatorActionDroppedCount = new AtomicLong();
    private final List<BlockingQueue<?>> correlatorDispatchQueues = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile BlockingQueue<?> correlatorActionQueue;
    private final AtomicLong objectChangeDroppedCount = new AtomicLong();
    private final AtomicLong eventJournalSyncFallbackCount = new AtomicLong();
    private final AtomicLong eventJournalFailures = new AtomicLong();
    private final AtomicLong eventJournalRetries = new AtomicLong();

    public void recordEventJournalFailure() {
        eventJournalFailures.incrementAndGet();
    }

    public void recordEventJournalRetry() {
        eventJournalRetries.incrementAndGet();
    }

    private final AtomicLong eventJournalFlushedCount = new AtomicLong();
    private final AtomicLong variableHistorySyncFallbackCount = new AtomicLong();
    private final AtomicLong variableHistoryOverflowCoalescedCount = new AtomicLong();
    private final AtomicLong variableHistoryCoalescedCount = new AtomicLong();
    private final AtomicLong telemetryIngressCoalescedCount = new AtomicLong();
    private final AtomicLong telemetryIngressLaneEvictedCount = new AtomicLong();
    private final AtomicLong telemetryBindingBypassCount = new AtomicLong();
    private final AtomicLong telemetryHistorianOnlyCount = new AtomicLong();
    private final AtomicLong telemetryCoalesceDropCount = new AtomicLong();
    private final AtomicLong variableHistoryFlushedCount = new AtomicLong();
    private final AtomicLong historianDualWriteSecondaryFailures = new AtomicLong();
    private final EnumMap<EventFireSource, AtomicLong> eventsFiredBySource = new EnumMap<>(EventFireSource.class);
    private final EnumMap<WorkflowStartTrigger, AtomicLong> workflowStartsByTrigger = new EnumMap<>(WorkflowStartTrigger.class);
    private final EnumMap<SqlBindingValues.Failure, AtomicLong> sqlBindingFailuresByReason =
            new EnumMap<>(SqlBindingValues.Failure.class);
    private final List<BlockingQueue<?>> objectChangeQueues = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final Map<String, BlockingQueue<?>> objectChangeQueuesByLane = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, java.util.concurrent.atomic.AtomicInteger> objectChangeWorkersByLane =
            new java.util.concurrent.ConcurrentHashMap<>();
    private volatile BlockingQueue<?> eventJournalQueue;
    private volatile BlockingQueue<?> variableHistoryQueue;

    public AutomationMetricsRecorder(Optional<MeterRegistry> meterRegistry) {
        this.meterRegistry = meterRegistry;
        for (EventFireSource source : EventFireSource.values()) {
            eventsFiredBySource.put(source, new AtomicLong());
        }
        for (WorkflowStartTrigger trigger : WorkflowStartTrigger.values()) {
            workflowStartsByTrigger.put(trigger, new AtomicLong());
        }
        for (SqlBindingValues.Failure failure : SqlBindingValues.Failure.values()) {
            sqlBindingFailuresByReason.put(failure, new AtomicLong());
        }
        meterRegistry.ifPresent(this::registerMeters);
    }

    private void registerMeters(MeterRegistry registry) {
        Counter.builder("ispf.alert.evaluations.total").register(registry);
        Counter.builder("ispf.alert.fires.total").register(registry);
        for (AlertRuleFailure failure : AlertRuleFailure.values()) {
            Counter.builder("ispf.alert.rule_failures.total")
                    .tag("reason", failure.tag())
                    .register(registry);
        }
        Counter.builder("ispf.correlator.triggers.total").register(registry);
        Counter.builder("ispf.correlator.errors.total").register(registry);
        Counter.builder("ispf.correlator.dispatch.dropped.total").register(registry);
        Counter.builder("ispf.correlator.action.dropped.total").register(registry);
        Counter.builder("ispf.object_change.queue.dropped.total").register(registry);
        Counter.builder("ispf.event_journal.queue_full.sync_fallback.total").register(registry);
        Counter.builder("ispf.telemetry.binding_bypass.total").register(registry);
        Counter.builder("ispf.telemetry.historian_only.total").register(registry);
        Counter.builder("ispf.telemetry.coalesce_drops.total").register(registry);
        Counter.builder("ispf.historian.dual_write.secondary_failures")
                .description("ClickHouse dual-write appends that failed after the JDBC primary succeeded")
                .register(registry);
        registry.gauge(
                "ispf.object_change.processed.total",
                objectChangeProcessed,
                AtomicLong::doubleValue
        );
        for (EventFireSource source : EventFireSource.values()) {
            Counter.builder("ispf.events.fired.total")
                    .tag("source", source.tag())
                    .register(registry);
        }
        for (WorkflowStartTrigger trigger : WorkflowStartTrigger.values()) {
            Counter.builder("ispf.workflow.starts.total")
                    .tag("trigger", trigger.tag())
                    .register(registry);
        }
        for (SqlBindingValues.Failure failure : SqlBindingValues.Failure.values()) {
            Counter.builder("ispf.sql_binding.refresh_failures.total")
                    .tag("reason", failure.tag())
                    .register(registry);
        }
    }

    public void bindObjectChangeQueue(String lane, BlockingQueue<?> queue) {
        objectChangeQueues.add(queue);
        objectChangeQueuesByLane.put(lane, queue);
        meterRegistry.ifPresent(registry -> registry.gauge(
                "ispf.object_change.queue.size",
                Tags.of("lane", lane),
                queue,
                BlockingQueue::size
        ));
    }

    public void bindObjectChangeWorkers(String lane, java.util.concurrent.atomic.AtomicInteger workers) {
        objectChangeWorkersByLane.put(lane, workers);
        meterRegistry.ifPresent(registry -> registry.gauge(
                "ispf.object_change.workers.active",
                Tags.of("lane", lane),
                workers,
                java.util.concurrent.atomic.AtomicInteger::doubleValue
        ));
    }

    public void bindEventJournalQueue(BlockingQueue<?> queue) {
        this.eventJournalQueue = queue;
        meterRegistry.ifPresent(registry -> {
            io.micrometer.core.instrument.FunctionCounter.builder("ispf.event_journal.failures.total", eventJournalFailures, AtomicLong::doubleValue).register(registry);
            io.micrometer.core.instrument.FunctionCounter.builder("ispf.event_journal.retries.total", eventJournalRetries, AtomicLong::doubleValue).register(registry);
            registry.gauge("ispf.event_journal.queue.size", Tags.empty(), queue, BlockingQueue::size);
            registry.gauge(
                    "ispf.event_journal.flushed.total",
                    Tags.empty(),
                    eventJournalFlushedCount,
                    AtomicLong::doubleValue
            );
        });
    }

    public void bindVariableHistoryQueue(BlockingQueue<?> queue) {
        this.variableHistoryQueue = queue;
        meterRegistry.ifPresent(registry -> {
            registry.gauge("ispf.variable_history.queue.size", Tags.empty(), queue, BlockingQueue::size);
            registry.gauge(
                    "ispf.variable_history.flushed.total",
                    Tags.empty(),
                    variableHistoryFlushedCount,
                    AtomicLong::doubleValue
            );
        });
    }

    public void recordEventFired(EventFireSource source) {
        eventsFiredBySource.get(source).incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter(
                "ispf.events.fired.total",
                "source",
                source.tag()
        ).increment());
    }

    public void recordAlertEvaluation() {
        alertEvaluationsCount.incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter("ispf.alert.evaluations.total").increment());
    }

    public void recordAlertFire() {
        alertFiresCount.incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter("ispf.alert.fires.total").increment());
    }

    /** Alert rule evaluation that failed; the remaining rules of the same fan-out still run. */
    public void recordAlertRuleFailure(AlertRuleFailure failure) {
        alertRuleFailuresCount.incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter(
                "ispf.alert.rule_failures.total",
                "reason",
                failure.tag()
        ).increment());
    }

    public void recordCorrelatorTrigger() {
        correlatorTriggersCount.incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter("ispf.correlator.triggers.total").increment());
    }

    public void recordCorrelatorError() {
        correlatorErrorsCount.incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter("ispf.correlator.errors.total").increment());
    }

    public void recordCorrelatorDispatchDropped() {
        correlatorDispatchDroppedCount.incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter("ispf.correlator.dispatch.dropped.total").increment());
    }

    public void recordCorrelatorActionDropped() {
        correlatorActionDroppedCount.incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter("ispf.correlator.action.dropped.total").increment());
    }

    public void bindCorrelatorDispatchQueue(int lane, BlockingQueue<?> queue) {
        correlatorDispatchQueues.add(queue);
        meterRegistry.ifPresent(registry -> io.micrometer.core.instrument.Gauge.builder(
                        "ispf.correlator.dispatch.queue.size",
                        queue,
                        BlockingQueue::size
                )
                .tag("lane", String.valueOf(lane))
                .register(registry));
    }

    public void bindCorrelatorActionQueue(BlockingQueue<?> queue) {
        correlatorActionQueue = queue;
        meterRegistry.ifPresent(registry -> io.micrometer.core.instrument.Gauge.builder(
                        "ispf.correlator.action.queue.size",
                        queue,
                        BlockingQueue::size
                )
                .register(registry));
    }

    @Override
    public void recordWorkflowStart(WorkflowStartTrigger trigger) {
        workflowStartsByTrigger.get(trigger).incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter(
                "ispf.workflow.starts.total",
                "trigger",
                trigger.tag()
        ).increment());
    }

    /** SQL binding refresh that left its target without a fresh value. */
    public void recordSqlBindingFailure(SqlBindingValues.Failure failure) {
        sqlBindingFailuresByReason.get(failure).incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter(
                "ispf.sql_binding.refresh_failures.total",
                "reason",
                failure.tag()
        ).increment());
    }

    public void recordObjectChangeProcessed() {
        objectChangeProcessed.incrementAndGet();
    }

    public void recordObjectChangeQueueDropped() {
        objectChangeDroppedCount.incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter("ispf.object_change.queue.dropped.total").increment());
    }

    public void recordEventJournalSyncFallback() {
        eventJournalSyncFallbackCount.incrementAndGet();
        meterRegistry.ifPresent(registry ->
                registry.counter("ispf.event_journal.queue_full.sync_fallback.total").increment()
        );
    }

    public void recordEventJournalFlushed(long count) {
        eventJournalFlushedCount.addAndGet(count);
    }

    public void bindVariableHistoryWorkers(java.util.concurrent.atomic.AtomicInteger workers) {
        meterRegistry.ifPresent(registry -> registry.gauge(
                "ispf.variable_history.workers.active",
                workers,
                java.util.concurrent.atomic.AtomicInteger::doubleValue
        ));
    }

    public void bindTelemetryIngressPending(java.util.concurrent.atomic.AtomicInteger pending) {
        meterRegistry.ifPresent(registry -> registry.gauge(
                "ispf.telemetry_ingress.pending.lanes",
                pending,
                java.util.concurrent.atomic.AtomicInteger::doubleValue
        ));
    }

    public void bindTelemetryIngressWorkers(java.util.concurrent.atomic.AtomicInteger workers) {
        meterRegistry.ifPresent(registry -> registry.gauge(
                "ispf.telemetry_ingress.workers.active",
                workers,
                java.util.concurrent.atomic.AtomicInteger::doubleValue
        ));
    }

    public void recordVariableHistorySyncFallback() {
        variableHistorySyncFallbackCount.incrementAndGet();
    }

    public void recordVariableHistoryOverflowCoalesced() {
        variableHistoryOverflowCoalescedCount.incrementAndGet();
    }

    public void recordVariableHistoryCoalesced() {
        variableHistoryCoalescedCount.incrementAndGet();
    }

    public void recordTelemetryIngressCoalesced() {
        telemetryIngressCoalescedCount.incrementAndGet();
    }

    public void recordTelemetryIngressLaneEvicted() {
        telemetryIngressLaneEvictedCount.incrementAndGet();
    }

    /** Binding consumer present — coalesce skipped so every tick is published. */
    public void recordTelemetryBindingBypass() {
        telemetryBindingBypassCount.incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter("ispf.telemetry.binding_bypass.total").increment());
    }

    /** Historian-only fast path handled the tick without the object-change bus. */
    public void recordTelemetryHistorianOnly() {
        telemetryHistorianOnlyCount.incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter("ispf.telemetry.historian_only.total").increment());
    }

    /** Last-value coalesce dropped an unchanged or superseded sample. */
    public void recordTelemetryCoalesceDrop() {
        telemetryCoalesceDropCount.incrementAndGet();
        meterRegistry.ifPresent(registry -> registry.counter("ispf.telemetry.coalesce_drops.total").increment());
    }

    /** One failed ClickHouse secondary append. The JDBC primary write already succeeded. */
    public void recordHistorianDualWriteSecondaryFailure() {
        historianDualWriteSecondaryFailures.incrementAndGet();
        meterRegistry.ifPresent(registry ->
                registry.counter("ispf.historian.dual_write.secondary_failures").increment());
    }

    public void recordVariableHistoryFlushed(long count) {
        variableHistoryFlushedCount.addAndGet(count);
    }

    public long historianDualWriteSecondaryFailures() {
        return historianDualWriteSecondaryFailures.get();
    }

    public Map<String, Object> automationSnapshot() {
        Map<String, Object> section = new LinkedHashMap<>();
        section.put("eventsFiredTotal", eventsFiredTotal());
        section.put("alertFiresTotal", alertFiresCount.get());
        section.put("alertRuleFailuresTotal", alertRuleFailuresCount.get());
        section.put("correlatorTriggersTotal", correlatorTriggersCount.get());
        section.put("correlatorErrorsTotal", correlatorErrorsCount.get());
        section.put("correlatorDispatchDroppedTotal", correlatorDispatchDroppedCount.get());
        section.put("correlatorActionDroppedTotal", correlatorActionDroppedCount.get());
        int dispatchQueueSize = 0;
        for (BlockingQueue<?> queue : correlatorDispatchQueues) {
            dispatchQueueSize += queue.size();
        }
        section.put("correlatorDispatchQueueSize", dispatchQueueSize);
        section.put("correlatorActionQueueSize", correlatorActionQueue == null ? 0 : correlatorActionQueue.size());
        section.put("workflowStartsTotal", workflowStartsTotal());
        section.put("objectChangeQueueSize", objectChangeQueueSize());
        section.put("objectChangeDroppedTotal", objectChangeDroppedCount.get());
        section.put("objectChangeProcessedTotal", objectChangeProcessed.get());
        Map<String, Integer> laneQueueSizes = new LinkedHashMap<>();
        objectChangeQueuesByLane.forEach((lane, queue) -> laneQueueSizes.put(lane, queue.size()));
        section.put("objectChangeQueueByLane", laneQueueSizes);
        Map<String, Integer> laneWorkers = new LinkedHashMap<>();
        objectChangeWorkersByLane.forEach((lane, workers) -> laneWorkers.put(lane, workers.get()));
        section.put("objectChangeWorkersByLane", laneWorkers);
        section.put("eventJournalFailuresTotal", eventJournalFailures.get());
        section.put("eventJournalRetriesTotal", eventJournalRetries.get());
        section.put("eventJournalQueueSize", eventJournalQueueSize());
        section.put("eventJournalFlushedTotal", eventJournalFlushedCount.get());
        section.put("eventJournalSyncFallbackTotal", eventJournalSyncFallbackCount.get());
        section.put("variableHistoryQueueSize", variableHistoryQueueSize());
        section.put("variableHistoryFlushedTotal", variableHistoryFlushedCount.get());
        section.put("variableHistorySyncFallbackTotal", variableHistorySyncFallbackCount.get());
        section.put("historianDualWriteSecondaryFailures", historianDualWriteSecondaryFailures.get());
        section.put("telemetryBindingBypassTotal", telemetryBindingBypassCount.get());
        section.put("telemetryHistorianOnlyTotal", telemetryHistorianOnlyCount.get());
        section.put("telemetryCoalesceDropsTotal", telemetryCoalesceDropCount.get());
        section.put("sqlBindingRefreshFailuresTotal", sqlBindingRefreshFailuresTotal());
        return section;
    }

    public long eventsFiredTotal() {
        return eventsFiredBySource.values().stream().mapToLong(AtomicLong::get).sum();
    }

    public long sqlBindingRefreshFailuresTotal() {
        return sqlBindingFailuresByReason.values().stream().mapToLong(AtomicLong::get).sum();
    }

    public long workflowStartsTotal() {
        return workflowStartsByTrigger.values().stream().mapToLong(AtomicLong::get).sum();
    }

    public int objectChangeQueueSize() {
        return objectChangeQueues.stream().mapToInt(BlockingQueue::size).sum();
    }

    public int eventJournalQueueSize() {
        BlockingQueue<?> queue = eventJournalQueue;
        return queue != null ? queue.size() : 0;
    }

    public int variableHistoryQueueSize() {
        BlockingQueue<?> queue = variableHistoryQueue;
        return queue != null ? queue.size() : 0;
    }

    public long variableHistoryFlushedTotal() {
        return variableHistoryFlushedCount.get();
    }
}
