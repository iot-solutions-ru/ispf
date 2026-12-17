package com.ispf.plugin.sim.experiment;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExperimentRunnerTest {

    @Test
    void crnUsesSameReplicationSeedsAcrossScenarios() {
        ExperimentSpec spec = ExperimentSpec.builder()
                .baseSeed(4242L)
                .seedPolicy(SeedPolicy.CRN)
                .minReplications(5)
                .maxReplications(5)
                .build();
        Map<String, Double> paramsA = Map.of("serversCount", 1.0);
        Map<String, Double> paramsB = Map.of("serversCount", 2.0);
        for (int i = 0; i < 5; i++) {
            long seedA = ExperimentRunner.replicationSeed(spec, i, paramsA);
            long seedB = ExperimentRunner.replicationSeed(spec, i, paramsB);
            assertThat(seedA).isEqualTo(seedB);
        }
        // Independent policy must diverge when scenario params differ
        ExperimentSpec indep = ExperimentSpec.builder()
                .baseSeed(4242L)
                .seedPolicy(SeedPolicy.INDEPENDENT)
                .minReplications(3)
                .maxReplications(3)
                .build();
        assertThat(ExperimentRunner.replicationSeed(indep, 0, paramsA))
                .isNotEqualTo(ExperimentRunner.replicationSeed(indep, 0, paramsB));
    }

    @Test
    void ciStopRuleRunsFewerReplicationsThanFixedMax() {
        CompiledSimModel model = compileMm(1, 0.5, 1.0, 8_000);
        ExperimentRunner runner = new ExperimentRunner(model);
        ExperimentSpec fixed = ExperimentSpec.builder()
                .baseSeed(99L)
                .stopRule(StopRule.FIXED)
                .minReplications(40)
                .maxReplications(40)
                .primaryKpi("sojourn.mean")
                .kpiNames(List.of("sojourn.mean"))
                .build();
        MonteCarloResult fixedResult = runner.runMonteCarlo(fixed, Map.of(), new AtomicBoolean(false));
        assertThat(fixedResult.replicationsRun()).isEqualTo(40);

        ExperimentSpec ci = ExperimentSpec.builder()
                .baseSeed(99L)
                .stopRule(StopRule.CI_HALFWIDTH)
                .minReplications(5)
                .maxReplications(40)
                .primaryKpi("sojourn.mean")
                .ciHalfWidthTarget(0.08)
                .kpiNames(List.of("sojourn.mean"))
                .build();
        MonteCarloResult ciResult = runner.runMonteCarlo(ci, Map.of(), new AtomicBoolean(false));
        assertThat(ciResult.replicationsRun()).isLessThan(40);
        assertThat(ciResult.stoppedEarly()).isTrue();
        KpiEstimate est = ciResult.kpiEstimates().stream()
                .filter(e -> "sojourn.mean".equals(e.name()))
                .findFirst()
                .orElseThrow();
        assertThat(est.halfWidth95()).isLessThanOrEqualTo(0.08 + 1e-9);
    }

    @Test
    void oneFactorAtATimeProducesTableRows() {
        CompiledSimModel model = compileMm(2, 1.0, 1.0, 5_000);
        ExperimentRunner runner = new ExperimentRunner(model);
        ExperimentSpec spec = ExperimentSpec.builder()
                .baseSeed(7L)
                .minReplications(4)
                .maxReplications(4)
                .kpiNames(List.of("sojourn.mean", "departures"))
                .factors(List.of(
                        new ExperimentFactor("serversCount", List.of(1.0, 2.0, 3.0))
                ))
                .build();
        List<VariationRow> table = runner.runOneFactorAtATime(spec, new AtomicBoolean(false));
        assertThat(table).hasSize(3);
        assertThat(table).extracting(VariationRow::factor).containsOnly("serversCount");
        assertThat(table).extracting(VariationRow::level).containsExactly(1.0, 2.0, 3.0);
        for (VariationRow row : table) {
            assertThat(row.kpiEstimates()).isNotEmpty();
            assertThat(row.replications()).isEqualTo(4);
        }
    }

    @Test
    void pairedCrnCompareReportsDifference() {
        CompiledSimModel model = compileMm(1, 0.6, 1.0, 10_000);
        ExperimentRunner runner = new ExperimentRunner(model);
        ExperimentSpec spec = ExperimentSpec.builder()
                .baseSeed(1234L)
                .seedPolicy(SeedPolicy.CRN)
                .minReplications(12)
                .maxReplications(12)
                .build();
        CrnPairResult pair = runner.comparePairedCrn(
                spec,
                Map.of("serversCount", 1.0),
                Map.of("serversCount", 2.0),
                "sojourn.mean",
                new AtomicBoolean(false)
        );
        assertThat(pair.replications()).isEqualTo(12);
        assertThat(pair.pairedDifference().n()).isEqualTo(12);
        assertThat(pair.perReplicationDifference()).hasSize(12);
        assertThat(pair.pairedDifference().mean())
                .as("more servers should reduce mean sojourn")
                .isGreaterThan(0);
    }

    @Test
    void parallelFixedMatchesReplicationCount() {
        CompiledSimModel model = compileMm(1, 0.5, 1.0, 4_000);
        ExperimentRunner runner = new ExperimentRunner(model);
        ExperimentSpec spec = ExperimentSpec.builder()
                .baseSeed(21L)
                .stopRule(StopRule.FIXED)
                .minReplications(8)
                .maxReplications(8)
                .kpiNames(List.of("sojourn.mean"))
                .useParallel(true)
                .build();
        MonteCarloResult result = runner.runMonteCarlo(spec, Map.of(), new AtomicBoolean(false));
        assertThat(result.replicationsRun()).isEqualTo(8);
        assertThat(result.replicationSeeds()).hasSize(8);
        assertThat(result.kpiEstimates()).isNotEmpty();
    }

    @Test
    void parallelCancelStopsEarly() {
        CompiledSimModel model = compileMm(1, 0.5, 1.0, 8_000);
        ExperimentSpec spec = ExperimentSpec.builder()
                .baseSeed(1L)
                .minReplications(40)
                .maxReplications(40)
                .kpiNames(List.of("sojourn.mean"))
                .useParallel(true)
                .build();
        AtomicBoolean cancel = new AtomicBoolean(false);
        AtomicInteger started = new AtomicInteger();
        ExperimentRunner runner = new ExperimentRunner(model, compiled -> {
            if (started.incrementAndGet() >= 4) {
                cancel.set(true);
            }
            return new com.ispf.plugin.sim.engine.Replication(compiled);
        });
        MonteCarloResult cancelled = runner.runMonteCarlo(spec, Map.of(), cancel);
        assertThat(cancelled.replicationsRun()).isLessThan(40);
        assertThat(cancelled.stoppedEarly()).isTrue();
    }

    @Test
    void cancelMidRunDiscardsPartialReplication() {
        CompiledSimModel model = compileMm(1, 0.5, 1.0, 8_000);
        ExperimentSpec spec = ExperimentSpec.builder()
                .baseSeed(1L)
                .minReplications(50)
                .maxReplications(50)
                .kpiNames(List.of("sojourn.mean"))
                .build();
        AtomicBoolean cancel = new AtomicBoolean(false);
        AtomicInteger started = new AtomicInteger();
        ExperimentRunner runner = new ExperimentRunner(model, compiled -> {
            if (started.incrementAndGet() >= 3) {
                cancel.set(true);
            }
            return new com.ispf.plugin.sim.engine.Replication(compiled);
        });
        MonteCarloResult cancelled = runner.runMonteCarlo(spec, Map.of(), cancel);
        assertThat(cancelled.replicationsRun()).isEqualTo(2);
    }

    @Test
    void experimentSpecRejectsPrimaryKpiOutsideKpiNamesForCiStop() {
        assertThatThrownBy(() -> ExperimentSpec.builder()
                .stopRule(StopRule.CI_HALFWIDTH)
                .primaryKpi("sojourn.mean")
                .kpiNames(List.of("departures"))
                .minReplications(5)
                .maxReplications(10)
                .build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static CompiledSimModel compileMm(int servers, double arrival, double service, long horizonMin) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "exp-mm");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", horizonMin + "m", "tickResolutionMs", 1_000));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "exponential", "mean", 1.0 / arrival),
                Map.of("id", "svc", "type", "exponential", "mean", 1.0 / service)
        ));
        doc.put("parameters", List.of(Map.of("name", "serversCount", "type", "int", "default", servers)));
        doc.put("resources", List.of(Map.of("id", "servers", "kind", "pool", "capacity", "param.serversCount")));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Job", "interarrival", "dist.arr", "next", "svc"));
        flow.add(Map.of(
                "id", "svc",
                "block", "Service",
                "seize", List.of("servers"),
                "delay", "dist.svc",
                "next", "sink"
        ));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);
        doc.put("outputs", Map.of("kpi", List.of("departures", "sojourn.mean")));
        return new SimModelCompiler().compile(doc);
    }
}