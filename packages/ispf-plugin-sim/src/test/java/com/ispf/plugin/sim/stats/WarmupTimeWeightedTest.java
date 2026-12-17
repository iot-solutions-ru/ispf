package com.ispf.plugin.sim.stats;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class WarmupTimeWeightedTest {

    @Test
    void lateSeriesUsesWarmupBaselineNotTickZero() {
        SimStatistics stats = new SimStatistics();
        // Cross warmup at tick 100; no series yet.
        stats.resetForWarmup(100L);
        // First observation of a new series after warmup.
        stats.timeWeighted("store.late").setLevel(100L, 10.0);
        stats.timeWeighted("store.late").setLevel(200L, 10.0);
        // Average must divide by (200-100)=100, not by 200 from tick 0.
        assertThat(stats.timeWeighted("store.late").average(200L)).isCloseTo(10.0, within(1e-9));
        assertThat(stats.kpiMap(200L).get("store.late.avg")).isCloseTo(10.0, within(1e-9));
    }
}
