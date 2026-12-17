package com.ispf.plugin.sim.sd;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class Rk4IntegratorTest {

    @Test
    void exponentialGrowthCloserThanEulerAtSameStep() {
        double k = 0.25;
        double s0 = 4.0;
        double horizon = 10.0;
        double step = 0.5;
        double expected = s0 * Math.exp(k * horizon);

        SdModel eulerModel = growthModel(s0, k);
        new EulerIntegrator(step).integrateTo(eulerModel, horizon);

        SdModel rk4Model = growthModel(s0, k);
        new Rk4Integrator(step).integrateTo(rk4Model, horizon);

        double eulerErr = Math.abs(eulerModel.level("P") - expected);
        double rk4Err = Math.abs(rk4Model.level("P") - expected);
        assertThat(rk4Err).isLessThan(eulerErr);
        assertThat(rk4Model.level("P")).isCloseTo(expected, within(0.02 * expected));
        assertThat(rk4Model.timeMinutes()).isEqualTo(horizon);
    }

    @Test
    void closedTransferConservesMass() {
        Stock a = new Stock("a", 50.0);
        Stock b = new Stock("b", 10.0);
        Flow pipe = Flow.constant("pipe", "a", "b", 3.0);
        SdModel model = new SdModel(List.of(a, b), List.of(pipe));
        double mass0 = model.totalMass();
        new Rk4Integrator(0.25).integrateTo(model, 8.0);
        assertThat(model.totalMass()).isCloseTo(mass0, within(1e-9));
    }

    private static SdModel growthModel(double s0, double k) {
        Stock population = new Stock("P", s0);
        Flow birth = new Flow("birth", null, "P", m -> k * m.level("P"));
        return new SdModel(List.of(population), List.of(birth));
    }
}
