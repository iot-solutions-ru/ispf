package com.ispf.server.platform;

import com.ispf.server.config.BootstrapProperties;
import com.ispf.server.config.ClusterProperties;
import com.ispf.server.persistence.ObjectNodeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates demo fixture bootstrap across cluster replicas: one leader seeds fixtures,
 * followers wait for a stable DB snapshot then reload the in-memory object tree.
 */
@Service
public class ClusterPlatformBootstrapService {

    private static final Logger log = LoggerFactory.getLogger(ClusterPlatformBootstrapService.class);
    static final String FIXTURE_BOOTSTRAP_LOCK = "platform_fixture_bootstrap";
    static final String OWNER_BACKFILL_LOCK = "platform_owner_backfill";
    private static final Duration FIXTURE_LOCK_TTL = Duration.ofMinutes(45);
    private static final Duration OWNER_BACKFILL_LOCK_TTL = Duration.ofMinutes(10);
    private static final String DEVICE_PATH_PREFIX = "root.platform.devices.";

    private final ClusterProperties clusterProperties;
    private final BootstrapProperties bootstrapProperties;
    private final PlatformLeaderLockService leaderLockService;
    private final ObjectNodeRepository nodeRepository;
    private final AtomicBoolean fixtureLeaderResolved = new AtomicBoolean();
    private volatile boolean fixtureBootstrapLeader;
    private int fixtureWaitAttempts = 120;
    private Duration fixtureWaitPoll = Duration.ofSeconds(2);
    /** Empty when this replica did not time out, or cluster fixture wait does not apply. */
    private volatile String fixtureBootstrapFailure = "";

    public ClusterPlatformBootstrapService(
            ClusterProperties clusterProperties,
            BootstrapProperties bootstrapProperties,
            PlatformLeaderLockService leaderLockService,
            ObjectNodeRepository nodeRepository
    ) {
        this.clusterProperties = clusterProperties;
        this.bootstrapProperties = bootstrapProperties;
        this.leaderLockService = leaderLockService;
        this.nodeRepository = nodeRepository;
    }

    /**
     * Resolves fixture bootstrap role once per JVM (call before {@link #shouldRunFixtureBootstrap()}).
     */
    public void prepareFixtureBootstrapRole() {
        if (!fixtureLeaderResolved.compareAndSet(false, true)) {
            return;
        }
        if (!clusterProperties.enabled() || !bootstrapProperties.isFixturesEnabled()) {
            fixtureBootstrapLeader = bootstrapProperties.isFixturesEnabled();
            return;
        }
        fixtureBootstrapLeader = leaderLockService.tryAcquire(FIXTURE_BOOTSTRAP_LOCK, FIXTURE_LOCK_TTL);
        log.info(
                "Cluster fixture bootstrap role: {} (replica fixtures={})",
                fixtureBootstrapLeader ? "leader" : "follower",
                bootstrapProperties.isFixturesEnabled()
        );
    }

    public boolean isClusterActive() {
        return clusterProperties.enabled();
    }

    /**
     * Runs the one-time upgrade owner backfill. Independent of demo fixtures: a single node, or in a cluster the
     * replica holding the {@value #OWNER_BACKFILL_LOCK} lease, which is renewed in the background for as long as
     * {@code task} runs. The task receives a check that turns false when this replica lost the lease, so a long
     * pass stops instead of overlapping with another replica.
     *
     * @return false when another replica holds the lease and the task did not run
     */
    public boolean runOwnerBackfill(java.util.function.Consumer<java.util.function.BooleanSupplier> task) {
        if (!clusterProperties.enabled()) {
            task.accept(() -> true);
            return true;
        }
        boolean[] ran = {false};
        try {
            return leaderLockService.runIfLeader(OWNER_BACKFILL_LOCK, OWNER_BACKFILL_LOCK_TTL, () -> {
                ran[0] = true;
                task.accept(() -> leaderLockService.isHeld(OWNER_BACKFILL_LOCK));
            });
        } finally {
            if (ran[0]) {
                leaderLockService.release(OWNER_BACKFILL_LOCK);
            }
        }
    }

    public boolean shouldRunFixtureBootstrap() {
        if (!bootstrapProperties.isFixturesEnabled()) {
            return false;
        }
        if (!clusterProperties.enabled()) {
            return true;
        }
        if (!fixtureLeaderResolved.get()) {
            prepareFixtureBootstrapRole();
        }
        return fixtureBootstrapLeader;
    }

    public boolean isFixtureBootstrapLeader() {
        if (!fixtureLeaderResolved.get()) {
            prepareFixtureBootstrapRole();
        }
        return fixtureBootstrapLeader;
    }

    public void releaseFixtureBootstrapLock() {
        if (clusterProperties.enabled() && fixtureBootstrapLeader) {
            leaderLockService.release(FIXTURE_BOOTSTRAP_LOCK);
        }
    }

    /**
     * Followers (and replicas with fixtures disabled) wait until device fixtures in DB stop changing.
     */
    public void waitForFixtureBootstrapComplete() {
        if (!clusterProperties.enabled()) {
            return;
        }
        if (shouldRunFixtureBootstrap()) {
            return;
        }
        log.info("Waiting for cluster fixture bootstrap to complete in shared database...");
        long lastCount = -1;
        int stablePolls = 0;
        for (int attempt = 0; attempt < fixtureWaitAttempts; attempt++) {
            long deviceNodes = countDeviceNodesInDatabase();
            if (deviceNodes > 0 && deviceNodes == lastCount) {
                stablePolls++;
                if (stablePolls >= 3) {
                    fixtureBootstrapFailure = "";
                    log.info("Cluster fixture bootstrap complete ({} device nodes in DB)", deviceNodes);
                    return;
                }
            } else {
                stablePolls = 0;
            }
            lastCount = deviceNodes;
            sleepQuietly(fixtureWaitPoll);
        }
        fixtureBootstrapFailure = "Timed out waiting for cluster fixture bootstrap ("
                + lastCount + " device nodes)";
        log.error("{}, readiness is down, startup continues", fixtureBootstrapFailure);
    }

    public boolean isFixtureBootstrapReady() {
        return fixtureBootstrapFailure.isEmpty();
    }

    public String fixtureBootstrapFailure() {
        return fixtureBootstrapFailure;
    }

    /** Tests shorten the follower wait. Production keeps 120 polls of 2 seconds. */
    void setFixtureWait(int attempts, Duration poll) {
        this.fixtureWaitAttempts = attempts;
        this.fixtureWaitPoll = poll;
    }

    long countDeviceNodesInDatabase() {
        return nodeRepository.findAllByOrderByPathAsc().stream()
                .filter(entity -> entity.getPath().startsWith(DEVICE_PATH_PREFIX))
                .count();
    }

    private static void sleepQuietly(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
