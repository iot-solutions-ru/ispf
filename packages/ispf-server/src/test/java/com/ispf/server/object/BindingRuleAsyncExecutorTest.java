package com.ispf.server.object;

import com.ispf.core.binding.BindingRule;
import com.ispf.core.binding.BindingTarget;
import com.ispf.server.config.BindingProperties;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class BindingRuleAsyncExecutorTest {

    @Test
    void coalescesBurstSubmissionsPerBindingWhenEnabled() throws Exception {
        BindingProperties properties = new BindingProperties();
        properties.setAsyncCoalesceEnabled(true);
        BindingRuleAsyncExecutor executor = new BindingRuleAsyncExecutor(properties);
        BindingRule rule = sampleRule();
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(1);

        for (int i = 0; i < 100; i++) {
            executor.schedule("root.test.device", rule, () -> {
                runs.incrementAndGet();
                done.countDown();
            });
        }

        assertThat(done.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(runs.get()).isLessThan(100);
        assertThat(runs.get()).isGreaterThanOrEqualTo(1);
        executor.shutdown();
    }

    @Test
    void processesEverySubmissionWhenCoalesceDisabled() throws Exception {
        BindingProperties properties = new BindingProperties();
        properties.setAsyncCoalesceEnabled(false);
        BindingRuleAsyncExecutor executor = new BindingRuleAsyncExecutor(properties);
        BindingRule rule = sampleRule();
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(100);

        for (int i = 0; i < 100; i++) {
            executor.schedule("root.test.device", rule, () -> {
                runs.incrementAndGet();
                done.countDown();
            });
        }

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(runs.get()).isEqualTo(100);
        executor.shutdown();
    }

    @Test
    void defaultDoesNotCoalesce() throws Exception {
        BindingRuleAsyncExecutor executor = new BindingRuleAsyncExecutor(new BindingProperties());
        BindingRule rule = sampleRule();
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(50);

        for (int i = 0; i < 50; i++) {
            executor.schedule("root.test.device", rule, () -> {
                runs.incrementAndGet();
                done.countDown();
            });
        }

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(runs.get()).isEqualTo(50);
        executor.shutdown();
    }

    @Test
    void ruleFailureIsNotSwallowedAsAWarning() throws Exception {
        BindingRuleAsyncExecutor executor = new BindingRuleAsyncExecutor(new BindingProperties());
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(BindingRuleAsyncExecutor.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            executor.schedule("root.test.device", sampleRule(), () -> {
                throw new IllegalStateException("binding boom");
            });
            org.assertj.core.api.Assertions.assertThat(waitForError(appender)).isTrue();
            assertThat(appender.list)
                    .anyMatch(event -> event.getLevel() == ch.qos.logback.classic.Level.ERROR
                            && event.getFormattedMessage().contains(
                                    "Async binding root.test.device|test-rule failed: binding boom"));
            assertThat(appender.list)
                    .noneMatch(event -> event.getLevel() == ch.qos.logback.classic.Level.WARN
                            && event.getFormattedMessage().contains("Async binding"));
        } finally {
            logger.detachAppender(appender);
            executor.shutdown();
        }
    }

    private static boolean waitForError(
            ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender
    ) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < deadline) {
            try {
                // Async append can mutate ListAppender.list while we scan — retry on CME.
                for (ch.qos.logback.classic.spi.ILoggingEvent event : List.copyOf(appender.list)) {
                    if (event.getLevel() == ch.qos.logback.classic.Level.ERROR) {
                        return true;
                    }
                }
            } catch (java.util.ConcurrentModificationException ignored) {
                // race with async logger; retry
            }
            Thread.sleep(20);
        }
        return false;
    }

    @Test
    void fifoDropsPastCapacityAndRemovesIdleRunner() throws Exception {
        BindingProperties properties = new BindingProperties();
        properties.setAsyncElasticEnabled(false);
        properties.setAsyncThreads(1);
        properties.setAsyncFifoCapacity(2);
        BindingRuleAsyncExecutor executor = new BindingRuleAsyncExecutor(properties);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        executor.schedule("root.test.device", sampleRule(), () -> {
            started.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
        for (int i = 0; i < 10; i++) {
            executor.schedule("root.test.device", sampleRule(), () -> { });
        }
        assertThat(executor.droppedSubmissions()).isGreaterThanOrEqualTo(8);
        release.countDown();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (executor.runnerCount() > 0 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(executor.runnerCount()).isZero();
        executor.shutdown();
    }

    private static BindingRule sampleRule() {
        return new BindingRule(
                "test-rule",
                "Test",
                true,
                0,
                null,
                "",
                "true",
                new BindingTarget("value", "value")
        );
    }
}
