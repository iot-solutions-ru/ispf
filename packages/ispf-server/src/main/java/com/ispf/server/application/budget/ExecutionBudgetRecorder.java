package com.ispf.server.application.budget;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Reports exceeded execution budgets: a WARN log line per application and budget at most once per
 * {@code log-interval}, and the counter {@value #METRIC} for every exceedance.
 */
@Component
public class ExecutionBudgetRecorder {

    public static final String METRIC = "ispf.applications.execution.budget.exceeded";

    private static final Logger log = LoggerFactory.getLogger(ExecutionBudgetRecorder.class);
    /** Bounds the throttle map when scopes are object paths rather than application ids. */
    private static final int MAX_THROTTLE_KEYS = 10_000;

    public enum Action {
        /** Reported only; the work went on (warn mode, a still-running sweep, or a call that already finished). */
        WARNED("warned"),
        /** Enforce mode: the statement was cancelled, its rows refused or the call stopped. */
        ENFORCED("enforced");

        private final String tag;

        Action(String tag) {
            this.tag = tag;
        }

        public String tag() {
            return tag;
        }
    }

    private final ObjectProvider<MeterRegistry> meterRegistry;
    private final ConcurrentHashMap<String, Throttle> throttles = new ConcurrentHashMap<>();
    private final LongAdder total = new LongAdder();
    private volatile long logIntervalNanos;

    public ExecutionBudgetRecorder(ObjectProvider<MeterRegistry> meterRegistry) {
        this.meterRegistry = meterRegistry;
        this.logIntervalNanos = Duration.ofSeconds(60).toNanos();
    }

    void setLogInterval(Duration interval) {
        this.logIntervalNanos = interval == null ? 0L : interval.toNanos();
    }

    /** Exceedances recorded since start, all budgets and modes. */
    public long totalExceeded() {
        return total.sum();
    }

    void exceeded(
            ExecutionBudget budget,
            String scope,
            String source,
            Action action,
            long limit,
            long observed,
            String detail
    ) {
        total.increment();
        MeterRegistry registry = meterRegistry.getIfAvailable();
        if (registry != null) {
            Counter.builder(METRIC)
                    .description("Application code that exceeded an execution budget")
                    .tag("budget", budget.tag())
                    .tag("action", action.tag())
                    .tag("source", source)
                    .register(registry)
                    .increment();
        }
        long suppressed = admitLog(scope + '\u0000' + budget.tag());
        if (suppressed < 0) {
            return;
        }
        log.warn("Application execution budget {} exceeded by {} ({}): observed {}{}, limit {}{}; {}{}{}",
                budget.tag(), scope, source, observed, budget.unit(), limit, budget.unit(),
                action == Action.ENFORCED ? "stopped" : "allowed to continue",
                detail == null || detail.isBlank() ? "" : ". " + detail,
                suppressed > 0 ? " (" + suppressed + " more since the last report)" : "");
    }

    /** Returns -1 to stay quiet, otherwise the number of reports skipped since the last log line. */
    private long admitLog(String key) {
        long now = System.nanoTime();
        if (throttles.size() > MAX_THROTTLE_KEYS) {
            throttles.clear();
        }
        Throttle throttle = throttles.computeIfAbsent(key, ignored -> new Throttle());
        long last = throttle.lastLogNanos.get();
        if (last != Long.MIN_VALUE && now - last < logIntervalNanos) {
            throttle.suppressed.incrementAndGet();
            return -1;
        }
        if (!throttle.lastLogNanos.compareAndSet(last, now)) {
            throttle.suppressed.incrementAndGet();
            return -1;
        }
        return throttle.suppressed.getAndSet(0);
    }

    private static final class Throttle {
        private final AtomicLong lastLogNanos = new AtomicLong(Long.MIN_VALUE);
        private final AtomicLong suppressed = new AtomicLong();
    }
}
