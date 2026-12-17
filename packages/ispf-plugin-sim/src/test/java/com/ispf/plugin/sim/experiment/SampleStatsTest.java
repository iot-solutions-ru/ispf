package com.ispf.plugin.sim.experiment;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SampleStatsTest {

    @Test
    void tCritical95UsesTableBetween30And120() {
        assertThat(SampleStats.tCritical95(29)).isGreaterThan(2.04);
        assertThat(SampleStats.tCritical95(30)).isBetween(2.03, 2.05);
        assertThat(SampleStats.tCritical95(45)).isBetween(2.0, 2.03);
        assertThat(SampleStats.tCritical95(60)).isBetween(1.99, 2.01);
        assertThat(SampleStats.tCritical95(100)).isBetween(1.96, 2.0);
        assertThat(SampleStats.tCritical95(120)).isEqualTo(1.96);
    }
}