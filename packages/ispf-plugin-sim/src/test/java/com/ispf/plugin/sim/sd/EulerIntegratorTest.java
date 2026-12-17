package com.ispf.plugin.sim.sd;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class EulerIntegratorTest {

    @Test
    void closedTwoStockSystemConservesTotalMass() {
        Stock a = new Stock("tankA", 100.0);
        Stock b = new Stock("tankB", 0.0);
        Flow transfer = Flow.constant("pipe", "tankA", "tankB", 4.0);
        SdModel model = new SdModel(List.of(a, b), List.of(transfer));

        EulerIntegrator integrator = new EulerIntegrator(0.5);
        double initialMass = model.totalMass();
        int steps = integrator.integrateTo(model, 10.0);

        assertThat(steps).isEqualTo(20);
        assertThat(model.totalMass()).isCloseTo(initialMass, within(1e-9));
        assertThat(model.level("tankA")).isCloseTo(60.0, within(1e-9));
        assertThat(model.level("tankB")).isCloseTo(40.0, within(1e-9));
    }

    @Test
    void exponentialGrowthMatchesAnalyticWithinTolerance() {
        double k = 0.2;
        double s0 = 5.0;
        double horizon = 12.0;
        Stock population = new Stock("P", s0);
        Flow birth = new Flow("birth", null, "P", m -> k * m.level("P"));
        SdModel model = new SdModel(List.of(population), List.of(birth));

        EulerIntegrator integrator = new EulerIntegrator(0.01);
        integrator.integrateTo(model, horizon);

        double expected = s0 * Math.exp(k * horizon);
        assertThat(model.level("P")).isCloseTo(expected, within(0.05 * expected));
    }

    @Test
    void exponentialDecayMatchesAnalyticWithinTolerance() {
        double k = 0.35;
        double s0 = 80.0;
        double horizon = 8.0;
        Stock inventory = new Stock("I", s0);
        Flow drain = new Flow("drain", "I", null, m -> k * m.level("I"));
        SdModel model = new SdModel(List.of(inventory), List.of(drain));

        EulerIntegrator integrator = new EulerIntegrator(0.01);
        integrator.integrateTo(model, horizon);

        double expected = s0 * Math.exp(-k * horizon);
        assertThat(model.level("I")).isCloseTo(expected, within(0.05 * expected));
    }

    @Test
    void hybridBridgeAppliesDesDeltaBetweenSegments() {
        Stock wip = new Stock("wip", 10.0);
        Stock finished = new Stock("finished", 0.0);
        Flow process = Flow.constant("process", "wip", "finished", 1.0);
        SdModel model = new SdModel(List.of(wip, finished), List.of(process));
        HybridSdBridge.RecordingStub bridge = new HybridSdBridge.RecordingStub(model);
        EulerIntegrator integrator = new EulerIntegrator(1.0);

        integrator.integrateTo(model, 3.0);
        bridge.onDesEvent(3.0, "batchComplete", Map.of("finished", 7.0, "wip", -2.0));
        integrator.integrateTo(model, 6.0);

        assertThat(bridge.lastEventKind()).isEqualTo("batchComplete");
        assertThat(bridge.readLevel("wip")).isCloseTo(2.0, within(1e-9));
        assertThat(bridge.readLevel("finished")).isCloseTo(13.0, within(1e-9));
        assertThat(model.timeMinutes()).isEqualTo(6.0);
    }

    @Test
    void duplicateStockIdRejected() {
        Stock a = new Stock("tank", 1.0);
        Stock dup = new Stock("tank", 2.0);
        assertThatThrownBy(() -> new SdModel(List.of(a, dup), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate stock id");
    }

    @Test
    void unknownFlowEndpointRejected() {
        Stock a = new Stock("tankA", 1.0);
        Flow bad = Flow.constant("pipe", "tankA", "missing", 1.0);
        assertThatThrownBy(() -> new SdModel(List.of(a), List.of(bad)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown target stock");
    }

    @Test
    void endTimeBeforeCurrentRejected() {
        SdModel model = new SdModel(List.of(new Stock("P", 1.0)), List.of());
        model.setTimeMinutes(5.0);
        EulerIntegrator integrator = new EulerIntegrator(0.5);
        assertThatThrownBy(() -> integrator.integrateTo(model, 4.0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("endTimeMinutes");
    }

    @Test
    void nonFiniteFlowRateRejectedDuringStep() {
        Stock p = new Stock("P", 1.0);
        Flow bad = new Flow("boom", null, "P", m -> Double.NaN);
        SdModel model = new SdModel(List.of(p), List.of(bad));
        EulerIntegrator integrator = new EulerIntegrator(0.1);
        assertThatThrownBy(() -> integrator.integrateTo(model, 1.0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("non-finite rate");
    }

    @Test
    void truncatedLastStepAdvancesExactEndTime() {
        Stock tank = new Stock("tank", 100.0);
        Flow drain = Flow.constant("out", "tank", null, 2.0);
        SdModel model = new SdModel(List.of(tank), List.of(drain));
        EulerIntegrator integrator = new EulerIntegrator(0.5);

        int steps = integrator.integrateTo(model, 10.3);

        assertThat(steps).isEqualTo(21); // 20 * 0.5 + final 0.3
        assertThat(model.timeMinutes()).isEqualTo(10.3);
        assertThat(model.level("tank")).isCloseTo(100.0 - 2.0 * 10.3, within(1e-9));
    }

    @Test
    void stocksSnapshotIsOrderedLevelCopy() {
        Stock a = new Stock("a", 1.0);
        Stock b = new Stock("b", 2.0);
        Stock c = new Stock("c", 3.0);
        SdModel model = new SdModel(List.of(a, b, c), List.of());
        Map<String, Double> snap = model.stocksSnapshot();
        assertThat(new ArrayList<>(snap.keySet())).containsExactly("a", "b", "c");
        assertThat(snap.get("b")).isEqualTo(2.0);
        model.setLevel("b", 9.0);
        assertThat(snap.get("b")).isEqualTo(2.0);
    }

    @Test
    void nonFiniteStockLevelRejected() {
        assertThatThrownBy(() -> new Stock("x", Double.POSITIVE_INFINITY))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("finite");
        SdModel model = new SdModel(List.of(new Stock("x", 1.0)), List.of());
        assertThatThrownBy(() -> model.setLevel("x", Double.NaN))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("finite");
    }

    @Test
    void hybridBridgeRejectsTimeSkewAndUnknownKeysWithoutPartialApply() {
        Stock wip = new Stock("wip", 10.0);
        Stock finished = new Stock("finished", 0.0);
        SdModel model = new SdModel(List.of(wip, finished), List.of());
        HybridSdBridge.RecordingStub bridge = new HybridSdBridge.RecordingStub(model);

        assertThatThrownBy(() -> bridge.onDesEvent(1.0, "early", Map.of("wip", -1.0)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("integrateTo");

        model.setTimeMinutes(2.0);
        assertThatThrownBy(() -> bridge.onDesEvent(
                        2.0, "bad", Map.of("finished", 1.0, "ghost", 5.0)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown stock");
        assertThat(model.level("finished")).isEqualTo(0.0);
        assertThat(bridge.lastEventKind()).isNull();
    }
}
