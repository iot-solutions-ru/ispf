package com.ispf.server.platform.analytics.engine;

import com.ispf.analytics.engine.AnalyticsTagDefinition;
import com.ispf.server.config.AnalyticsProperties;
import com.ispf.server.config.ClusterProperties;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.PlatformLeaderLockService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Leader-elected periodic analytics engine scheduler on a dedicated thread pool (BL-203).
 */
@Component
public class AnalyticsEngineScheduler {

    private static final Logger log = LoggerFactory.getLogger(AnalyticsEngineScheduler.class);
    private static final String LOCK_NAME = "analytics_engine_scheduler";
    private static final Duration LOCK_TTL = Duration.ofSeconds(30);

    private final AnalyticsEngineService engineService;
    private final AnalyticsTagCatalogService catalogService;
    private final AnalyticsScheduleRegistry scheduleRegistry;
    private final PlatformLeaderLockService leaderLockService;
    private final ClusterProperties clusterProperties;
    private final AnalyticsProperties analyticsProperties;
    private final ObjectManager objectManager;
    private final ThreadPoolTaskScheduler taskScheduler = new ThreadPoolTaskScheduler();
    private final AtomicReference<ScheduledFuture<?>> wakeTask = new AtomicReference<>();
    private final AtomicBoolean catalogSyncedAfterReady = new AtomicBoolean(false);
    private final AtomicReference<Instant> retryNotBefore = new AtomicReference<>();

    public AnalyticsEngineScheduler(
            AnalyticsEngineService engineService,
            AnalyticsTagCatalogService catalogService,
            AnalyticsScheduleRegistry scheduleRegistry,
            PlatformLeaderLockService leaderLockService,
            ClusterProperties clusterProperties,
            AnalyticsProperties analyticsProperties,
            ObjectManager objectManager
    ) {
        this.engineService = engineService;
        this.catalogService = catalogService;
        this.scheduleRegistry = scheduleRegistry;
        this.leaderLockService = leaderLockService;
        this.clusterProperties = clusterProperties;
        this.analyticsProperties = analyticsProperties;
        this.objectManager = objectManager;
        taskScheduler.setPoolSize(1);
        taskScheduler.setThreadNamePrefix("analytics-engine-");
        taskScheduler.initialize();
    }

    /**
     * Runs after {@link com.ispf.server.object.PlatformObjectReadinessGate#markObjectTreeReady}
     * when possible; if the tree is not ready yet, {@link #ensureCatalogSyncedAfterReady()} rebuilds
     * once {@link ObjectManager#isInitialized()} becomes true.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Order(Ordered.LOWEST_PRECEDENCE)
    public void onReady() {
        if (!engineService.isEnabled()) {
            return;
        }
        if (!objectManager.isInitialized()) {
            log.info("Analytics engine scheduler deferring catalog sync until object tree is ready");
            return;
        }
        rebuildCatalogAndSchedule("ApplicationReady");
    }

    public synchronized void reschedule() {
        cancelWake();
        if (!engineService.isEnabled() || scheduleRegistry.countEnabled() == 0) {
            return;
        }
        Instant nextWakeAt = scheduleRegistry.nextWakeAt();
        if (nextWakeAt == null) {
            return;
        }
        long delayMs = Math.max(1L, Duration.between(Instant.now(), nextWakeAt).toMillis());
        Instant hold = retryNotBefore.get();
        if (hold != null) {
            delayMs = Math.max(delayMs, Duration.between(Instant.now(), hold).toMillis());
        }
        wakeTask.set(taskScheduler.schedule(this::runDueAndReschedule, Instant.now().plusMillis(Math.max(delayMs, 1L))));
    }

    public void syncSchedules() {
        scheduleRegistry.syncAll(catalogService.listEnabledTags());
        reschedule();
    }

    /** Test hook and manual trigger. */
    public void tick() {
        runDueAndReschedule();
    }

    @Scheduled(fixedDelay = 15_000)
    public void leaderFailoverProbe() {
        if (!objectManager.isInitialized()) {
            return;
        }
        ensureCatalogSyncedAfterReady();
        if (!engineService.isEnabled() || scheduleRegistry.countEnabled() == 0 || isWakeScheduled()) {
            return;
        }
        reschedule();
    }

    private void runDueAndReschedule() {
        if (!objectManager.isInitialized()) {
            reschedule();
            return;
        }
        ensureCatalogSyncedAfterReady();
        if (!engineService.isEnabled() || !clusterProperties.isSchedulerActive()) {
            reschedule();
            return;
        }
        try {
            leaderLockService.runExclusiveIfLeader(LOCK_NAME, LOCK_TTL, this::evaluateDueTags);
        } finally {
            reschedule();
        }
    }

    private void evaluateDueTags() {
        Instant now = Instant.now();
        List<String> duePaths = scheduleRegistry.dueTagPaths(now);
        if (duePaths.isEmpty()) {
            return;
        }
        List<AnalyticsTagDefinition> dueTags = catalogService.listEnabledTags().stream()
                .filter(tag -> duePaths.contains(tag.tagPath()))
                .toList();
        try {
            engineService.evaluateTags(dueTags);
            retryNotBefore.set(null);
            for (AnalyticsTagDefinition tag : dueTags) {
                scheduleRegistry.markRan(tag.tagPath(), tag.periodicMs(), now, null);
            }
        } catch (RuntimeException ex) {
            long waitMs = dueTags.stream()
                    .mapToLong(AnalyticsTagDefinition::periodicMs)
                    .filter(ms -> ms > 0)
                    .min()
                    .orElse(1_000L);
            retryNotBefore.set(Instant.now().plusMillis(waitMs));
            log.error(
                    "Analytics due-tag evaluation failed ({} tag(s)); due was not advanced",
                    dueTags.size(),
                    ex
            );
        }
    }

    /**
     * If ApplicationReady ran before the object tree was marked ready (or catalog stayed empty),
     * invalidate and rebuild once initialization completes.
     */
    private void ensureCatalogSyncedAfterReady() {
        if (!engineService.isEnabled() || !objectManager.isInitialized()) {
            return;
        }
        if (catalogSyncedAfterReady.get()) {
            return;
        }
        rebuildCatalogAndSchedule("object-tree-ready");
    }

    private void rebuildCatalogAndSchedule(String reason) {
        catalogService.invalidateCatalog();
        List<AnalyticsTagDefinition> tags = catalogService.listEnabledTags();
        scheduleRegistry.syncAll(tags);
        catalogSyncedAfterReady.set(true);
        log.info(
                "Analytics engine scheduler ready ({}): {} enabled historian tag(s)",
                reason,
                tags.size()
        );
        reschedule();
    }

    private boolean isWakeScheduled() {
        ScheduledFuture<?> future = wakeTask.get();
        return future != null && !future.isDone();
    }

    private void cancelWake() {
        ScheduledFuture<?> future = wakeTask.getAndSet(null);
        if (future != null) {
            future.cancel(false);
        }
    }
}
