package com.ispf.server.sim;

import com.ispf.plugin.sim.experiment.ExperimentFactor;
import com.ispf.plugin.sim.experiment.ExperimentSpec;
import com.ispf.plugin.sim.experiment.StopRule;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SimExperimentDesignServiceSpecTest {

    @Test
    void specRoundTripsBaseParamsThroughPlanJson() throws Exception {
        ExperimentSpec original = ExperimentSpec.builder()
                .baseParams(Map.of("serversCount", 2.0))
                .baseSeed(42L)
                .stopRule(StopRule.FIXED)
                .minReplications(3)
                .maxReplications(3)
                .kpiNames(List.of("sojourn.mean"))
                .factors(List.of(new ExperimentFactor("serversCount", List.of(1.0, 2.0))))
                .useParallel(true)
                .build();
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("spec", SimExperimentDesignService.specToMap(original));

        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(plan);
        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = mapper.readValue(json, Map.class);

        ExperimentSpec restored = SimExperimentDesignService.specFromPlan(parsed);
        assertThat(restored.baseParams()).isEqualTo(original.baseParams());
        assertThat(restored.baseSeed()).isEqualTo(original.baseSeed());
        assertThat(restored.factors()).hasSize(1);
        assertThat(restored.useParallel()).isTrue();
    }

    @Test
    void useParallelRoundTripsFalseWhenOmittedAndTrueWhenSet() {
        ExperimentSpec without = ExperimentSpec.builder()
                .minReplications(2)
                .maxReplications(2)
                .build();
        ExperimentSpec restoredWithout = SimExperimentDesignService.specFromPlan(
                Map.of("spec", SimExperimentDesignService.specToMap(without)));
        assertThat(restoredWithout.useParallel()).isFalse();

        ExperimentSpec with = ExperimentSpec.builder()
                .minReplications(2)
                .maxReplications(2)
                .useParallel(true)
                .build();
        ExperimentSpec restoredWith = SimExperimentDesignService.specFromPlan(
                Map.of("spec", SimExperimentDesignService.specToMap(with)));
        assertThat(restoredWith.useParallel()).isTrue();
    }

    @Test
    void validateMonteCarloRejectsExcessiveReplications() {
        ExperimentSpec huge = ExperimentSpec.builder()
                .minReplications(1)
                .maxReplications(SimExperimentDesignService.MAX_REPLICATIONS + 1)
                .build();
        assertThatThrownBy(() -> SimExperimentDesignService.validateMonteCarloSpec(huge))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("replications");
    }

    @Test
    void toSpecRejectsMinGreaterThanMax() {
        var request = new SimExperimentDesignService.MonteCarloDesignRequest(
                null, null, null, null, null, null, null, null, 20, 5, null);
        assertThatThrownBy(() -> SimExperimentDesignService.toSpec(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("minReplications must not exceed maxReplications");
    }

    @Test
    void validateSensitivityRejectsTotalReplicationProduct() {
        // 10 factors × 50 levels × 200 reps = 100_000 > 50_000
        List<ExperimentFactor> factors = java.util.stream.IntStream.range(0, 10)
                .mapToObj(i -> new ExperimentFactor(
                        "f" + i,
                        java.util.stream.IntStream.range(0, 50).asDoubleStream().boxed().toList()))
                .toList();
        ExperimentSpec huge = ExperimentSpec.builder()
                .minReplications(200)
                .maxReplications(200)
                .factors(factors)
                .build();
        assertThatThrownBy(() -> SimExperimentDesignService.validateSensitivitySpec(huge))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("total replications");
    }

    @Test
    void resolveReplicationCountFillsMissingBoundFromOther() {
        assertThat(SimExperimentDesignService.resolveReplicationCount(25, null)).isEqualTo(25);
        assertThat(SimExperimentDesignService.resolveReplicationCount(null, 30)).isEqualTo(30);
        assertThat(SimExperimentDesignService.resolveReplicationCount(null, null)).isEqualTo(10);
    }

    @Test
    void toSpecRejectsBlankPrimaryKpi() {
        var request = new SimExperimentDesignService.MonteCarloDesignRequest(
                null, null, null, null, null, null, "   ", null, 5, 5, null);
        assertThatThrownBy(() -> SimExperimentDesignService.toSpec(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("primaryKpi must not be blank");
    }

    @Test
    void toSpecKeepsDefaultWhenPrimaryKpiOmitted() {
        var request = new SimExperimentDesignService.MonteCarloDesignRequest(
                null, null, null, null, null, null, null, null, 5, 5, null);
        ExperimentSpec spec = SimExperimentDesignService.toSpec(request);
        assertThat(spec.primaryKpi()).isEqualTo("sojourn.mean");
    }
}