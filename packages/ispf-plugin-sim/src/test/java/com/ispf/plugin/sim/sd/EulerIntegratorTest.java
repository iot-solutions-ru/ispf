package com.ispf.plugin.sim.sd;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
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
        integrator.integrateTo(model, 10.0);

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
}