package com.ispf.plugin.sim.experiment;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExperimentSpecTest {

    @Test
    void omittedPrimaryKpiKeepsDefault() {
        ExperimentSpec spec = ExperimentSpec.builder()
                .minReplications(1)
                .maxReplications(1)
                .build();
        assertThat(spec.primaryKpi()).isEqualTo("sojourn.mean");
    }

    @Test
    void nullPrimaryKpiKeepsDefault() {
        ExperimentSpec spec = ExperimentSpec.builder()
                .primaryKpi(null)
                .minReplications(1)
                .maxReplications(1)
                .build();
        assertThat(spec.primaryKpi()).isEqualTo("sojourn.mean");
    }

    @Test
    void blankPrimaryKpiIsRejected() {
        assertThatThrownBy(() -> ExperimentSpec.builder().primaryKpi(""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("primaryKpi must not be blank");
        assertThatThrownBy(() -> ExperimentSpec.builder().primaryKpi("   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("primaryKpi must not be blank");
    }

    @Test
    void nonBlankPrimaryKpiIsAccepted() {
        ExperimentSpec spec = ExperimentSpec.builder()
                .primaryKpi("queue.length")
                .minReplications(1)
                .maxReplications(1)
                .build();
        assertThat(spec.primaryKpi()).isEqualTo("queue.length");
    }
}
