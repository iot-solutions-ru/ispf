package com.ispf.server.history;

import com.ispf.server.config.VariableHistoryProperties;
import com.ispf.server.persistence.entity.VariableSampleEntity;
import com.ispf.server.platform.AutomationMetricsRecorder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class VariableHistoryAsyncWriterTest {

    @Mock
    private VariableHistoryBatchPersister batchPersister;

    @Mock
    private AutomationMetricsRecorder automationMetricsRecorder;

    private VariableHistoryProperties properties;
    private VariableHistoryAsyncWriter writer;

    @BeforeEach
    void setUp() {
        reset(batchPersister, automationMetricsRecorder);
        properties = new VariableHistoryProperties();
        properties.setAsyncEnabled(true);
        properties.setQueueCapacity(4);
        properties.setBatchSize(2);
        properties.setFlushIntervalMs(60_000);
        properties.setWriterThreads(1);
        properties.setElasticWriterEnabled(false);
        properties.setOverflowCoalesceEnabled(false);
        writer = new VariableHistoryAsyncWriter(properties, batchPersister, automationMetricsRecorder);
        writer.start();
    }

    @AfterEach
    void tearDown() {
        if (writer != null) {
            writer.shutdown();
        }
    }

    @Test
    void partialCommitRetriesOnlyPendingRowsAndCountsBoth() {
        var hot = sample("root.hot", "temperature", "value", 1.0);
        var cold = sample("root.cold", "temperature", "value", 2.0);
        var pending = VariableHistoryWriteRecord.fromEntity(cold);
        org.mockito.Mockito.doThrow(new TierRoutingVariableHistoryWriteStore.PartialWriteException(
                List.of(pending), new IllegalStateException("warm store unavailable")))
                .when(batchPersister).persistBatch(anyList());
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(writer, "flushBatch", List.of(hot, cold));
        verify(automationMetricsRecorder, times(2)).recordVariableHistoryFlushed(1);
        verify(batchPersister).retryRecord(pending);
        verify(batchPersister, times(1)).retryRecord(org.mockito.ArgumentMatchers.any());
        verify(batchPersister, never()).persistOne(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void enqueueReturnsBeforePersistence() throws InterruptedException {
        writer.shutdown();
        properties.setFlushIntervalMs(3_600_000);
        writer = new VariableHistoryAsyncWriter(properties, batchPersister, automationMetricsRecorder);
        CountDownLatch persistEntered = new CountDownLatch(1);
        CountDownLatch allowPersist = new CountDownLatch(1);
        doAnswer(invocation -> {
            persistEntered.countDown();
            if (!allowPersist.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("allowPersist timeout");
            }
            return null;
        }).when(batchPersister).persistBatch(anyList());
        writer.start();

        assertTimeoutPreemptively(java.time.Duration.ofMillis(250), () ->
                writer.enqueue(List.of(
                        sample("root.a", "temperature", "value", 1.0),
                        sample("root.a", "temperature", "value", 2.0)
                ))
        );

        assertTrue(persistEntered.await(5, TimeUnit.SECONDS), "worker should enter persistBatch while enqueue returns");
        allowPersist.countDown();
        writer.awaitQueueDrain(5, TimeUnit.SECONDS);
        // Worker may flush 1+1 if the second offer races the first poll — still async.
        verify(batchPersister, atLeastOnce()).persistBatch(anyList());
    }

    @Test
    void flushesBatchWhenBatchSizeReached() throws Exception {
        // enqueue() offers samples one-by-one; a fast worker may flush 1+1 instead of a single
        // batch of 2. Assert on totals, not a single recordVariableHistoryFlushed(2) call.
        writer.enqueue(List.of(
                sample("root.a", "temperature", "value", 1.0),
                sample("root.a", "temperature", "value", 2.0)
        ));

        ArgumentCaptor<List<VariableSampleEntity>> batchCaptor = ArgumentCaptor.forClass(List.class);
        verify(batchPersister, timeout(5000).atLeastOnce()).persistBatch(batchCaptor.capture());
        int totalPersisted = batchCaptor.getAllValues().stream().mapToInt(List::size).sum();
        assertTrue(totalPersisted >= 2, "expected at least 2 samples persisted, got " + totalPersisted);

        ArgumentCaptor<Long> flushedCaptor = ArgumentCaptor.forClass(Long.class);
        verify(automationMetricsRecorder, timeout(5000).atLeastOnce())
                .recordVariableHistoryFlushed(flushedCaptor.capture());
        long totalFlushed = flushedCaptor.getAllValues().stream().mapToLong(Long::longValue).sum();
        assertTrue(totalFlushed >= 2, "expected flushed metric >= 2, got " + totalFlushed
                + " from calls " + flushedCaptor.getAllValues());
    }

    @Test
    void overflowCoalesceWhenQueueFull() throws Exception {
        writer.shutdown();
        properties.setQueueCapacity(1);
        properties.setBatchSize(1);
        properties.setFlushIntervalMs(3_600_000);
        properties.setElasticWriterEnabled(false);
        properties.setOverflowCoalesceEnabled(true);
        writer = new VariableHistoryAsyncWriter(properties, batchPersister, automationMetricsRecorder);
        CountDownLatch blockFlush = new CountDownLatch(1);
        doAnswer(invocation -> {
            blockFlush.await(5, TimeUnit.SECONDS);
            return null;
        }).when(batchPersister).persistBatch(anyList());
        writer.start();

        writer.enqueue(List.of(sample("root.a", "temperature", "value", 1.0)));
        Thread.sleep(30);
        writer.enqueue(List.of(
                sample("root.b", "temperature", "value", 2.0),
                sample("root.c", "temperature", "value", 3.0)
        ));

        verify(batchPersister, never()).persistOne(org.mockito.ArgumentMatchers.any());
        verify(automationMetricsRecorder, atLeastOnce()).recordVariableHistoryOverflowCoalesced();
        blockFlush.countDown();
        writer.awaitQueueDrain(5, TimeUnit.SECONDS);
    }

    @Test
    void syncFallbackWhenQueueFullAndOverflowDisabled() throws Exception {
        writer.shutdown();
        properties.setQueueCapacity(1);
        properties.setBatchSize(1);
        properties.setFlushIntervalMs(3600_000);
        properties.setOverflowCoalesceEnabled(false);
        properties.setElasticWriterEnabled(false);
        writer = new VariableHistoryAsyncWriter(properties, batchPersister, automationMetricsRecorder);
        CountDownLatch persistEntered = new CountDownLatch(1);
        CountDownLatch allowPersist = new CountDownLatch(1);
        doAnswer(invocation -> {
            persistEntered.countDown();
            allowPersist.await(5, TimeUnit.SECONDS);
            return null;
        }).when(batchPersister).persistBatch(anyList());
        writer.start();

        writer.enqueue(List.of(sample("root.a", "temperature", "value", 1.0)));
        assertTrue(persistEntered.await(5, TimeUnit.SECONDS), "worker should block on first batch flush");

        writer.enqueue(List.of(
                sample("root.b", "temperature", "value", 2.0),
                sample("root.c", "temperature", "value", 3.0)
        ));

        verify(batchPersister, timeout(5000).atLeastOnce()).persistOne(org.mockito.ArgumentMatchers.any());
        verify(automationMetricsRecorder, timeout(5000).atLeastOnce()).recordVariableHistorySyncFallback();
        allowPersist.countDown();
    }

    @Test
    void batchSecondaryFailureDoesNotFanOutPerSampleRetries() throws Exception {
        doThrow(new HistorianSecondaryWriteFailedException("secondary down", new IllegalStateException("CH down")))
                .when(batchPersister).persistBatch(anyList());
        // Three samples with batchSize 2 flush in two or three batches; wait for all of them.
        CountDownLatch flushedSamples = new CountDownLatch(3);
        doAnswer(invocation -> {
            for (long count = invocation.getArgument(0); count > 0; count--) {
                flushedSamples.countDown();
            }
            return null;
        }).when(automationMetricsRecorder).recordVariableHistoryFlushed(anyLong());

        writer.enqueue(List.of(
                sample("root.a", "temperature", "value", 1.0),
                sample("root.b", "temperature", "value", 2.0),
                sample("root.c", "temperature", "value", 3.0)
        ));

        assertTrue(flushedSamples.await(5, TimeUnit.SECONDS),
                "expected flushed metric >= 3, got " + (3 - flushedSamples.getCount()));
        verify(batchPersister, atLeastOnce()).persistBatch(anyList());
        verify(batchPersister, never()).persistOne(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void syncPersistWhenAsyncDisabled() {
        writer.shutdown();
        properties.setAsyncEnabled(false);
        writer = new VariableHistoryAsyncWriter(properties, batchPersister, automationMetricsRecorder);
        writer.start();

        writer.enqueue(List.of(sample("root.a", "temperature", "value", 4.0)));

        verify(batchPersister, times(1)).persistBatch(anyList());
        verify(automationMetricsRecorder, times(1)).recordVariableHistoryFlushed(1);
    }

    @Test
    void clickHouseSpoolBlocksInsteadOfSyncFallbackWhenQueueFull() throws Exception {
        writer.shutdown();
        properties.setStore("clickhouse");
        properties.getSpool().setEnabled(true);
        properties.setQueueCapacity(1);
        properties.setBatchSize(1);
        properties.setFlushIntervalMs(3_600_000);
        properties.setOverflowCoalesceEnabled(false);
        properties.setElasticWriterEnabled(false);
        writer = new VariableHistoryAsyncWriter(properties, batchPersister, automationMetricsRecorder);
        CountDownLatch persistEntered = new CountDownLatch(1);
        CountDownLatch allowPersist = new CountDownLatch(1);
        doAnswer(invocation -> {
            persistEntered.countDown();
            allowPersist.await(5, TimeUnit.SECONDS);
            return null;
        }).when(batchPersister).persistBatch(anyList());
        writer.start();

        writer.enqueue(List.of(sample("root.a", "temperature", "value", 1.0)));
        assertTrue(persistEntered.await(5, TimeUnit.SECONDS), "worker should block on first batch flush");
        // Fill the capacity-1 queue while the worker still holds the first sample.
        writer.enqueue(List.of(sample("root.b", "temperature", "value", 2.0)));

        Thread blocked = new Thread(() -> writer.enqueue(List.of(sample("root.c", "temperature", "value", 3.0))));
        blocked.start();
        Thread.sleep(80);
        assertTrue(blocked.isAlive(), "spool mode should block on queue.put instead of sync fallback");
        verify(batchPersister, never()).persistOne(org.mockito.ArgumentMatchers.any());
        allowPersist.countDown();
        blocked.join(5_000);
        writer.awaitQueueDrain(5, TimeUnit.SECONDS);
    }

    private static VariableSampleEntity sample(String path, String variable, String field, double value) {
        VariableSampleEntity entity = new VariableSampleEntity();
        entity.setObjectPath(path);
        entity.setVariableName(variable);
        entity.setFieldName(field);
        entity.setSampledAt(Instant.now());
        entity.setValueDouble(value);
        return entity;
    }
}
