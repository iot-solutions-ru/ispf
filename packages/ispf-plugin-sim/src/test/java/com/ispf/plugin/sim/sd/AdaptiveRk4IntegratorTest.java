package com.ispf.plugin.sim.sd;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class AdaptiveRk4IntegratorTest {

    @Test
    void smoothExponentialMatchesFixedRk4AndExactSolution() {
        double k = 0.25;
        double s0 = 4.0;
        double horizon = 10.0;
        double expected = s0 * Math.exp(k * horizon);

        SdModel fixed = growthModel(s0, k);
        new Rk4Integrator(0.05).integrateTo(fixed, horizon);

        SdModel adaptive = growthModel(s0, k);
        AdaptiveRk4Integrator integ = new AdaptiveRk4Integrator(0.5, 1e-4, 1e-8, 1e-12);
        int steps = integ.integrateTo(adaptive, horizon);

        assertThat(steps).isGreaterThan(0);
        assertThat(adaptive.timeMinutes()).isEqualTo(horizon);
        assertThat(adaptive.level("P")).isCloseTo(expected, within(1e-6 * expected));
        assertThat(adaptive.level("P")).isCloseTo(fixed.level("P"), within(1e-5 * expected));
    }

    @Test
    void coarseMaxStepStillBeatsFixedLargeStepOnGrowth() {
        double k = 0.5;
        double s0 = 1.0;
        double horizon = 8.0;
        double expected = s0 * Math.exp(k * horizon);

        SdModel coarseFixed = growthModel(s0, k);
        new Rk4Integrator(1.0).integrateTo(coarseFixed, horizon);

        SdModel adaptive = growthModel(s0, k);
        new AdaptiveRk4Integrator(1.0, 1e-3, 1e-7, 1e-10).integrateTo(adaptive, horizon);

        double fixedErr = Math.abs(coarseFixed.level("P") - expected);
        double adaptErr = Math.abs(adaptive.level("P") - expected);
        assertThat(adaptErr).isLessThanOrEqualTo(fixedErr);
        assertThat(adaptErr).isLessThan(0.01 * expected);
    }

    @Test
    void doesNotOvershootEndpointWhenRemainderBetweenHalfAndMinStep() {
        double k = 0.2;
        double s0 = 3.0;
        // minStep=0.1; end at 1.07 so last remainder is 0.07 ∈ (0.05, 0.1)
        double end = 1.07;
        double expected = s0 * Math.exp(k * end);

        SdModel model = growthModel(s0, k);
        AdaptiveRk4Integrator integ = new AdaptiveRk4Integrator(0.5, 0.1, 1e-8, 1e-12);
        integ.integrateTo(model, end);

        assertThat(model.timeMinutes()).isEqualTo(end);
        assertThat(model.level("P")).isCloseTo(expected, within(1e-6 * expected));
        // Fixed RK4 with tiny step as reference — no overshoot bias
        SdModel fine = growthModel(s0, k);
        new Rk4Integrator(0.01).integrateTo(fine, end);
        assertThat(model.level("P")).isCloseTo(fine.level("P"), within(1e-4));
    }

    @Test
    void compileAdaptiveIntegratorFromSchema() {
        CompiledSystemDynamics sd = new CompiledSystemDynamics(
                List.of(new CompiledSystemDynamics.StockSeed("P", 1.0)),
                List.of(new CompiledSystemDynamics.FlowSeed(
                        "birth", null, "P", m -> 0.1 * m.level("P"))),
                List.of(),
                0.25,
                CompiledSystemDynamics.IntegratorKind.ADAPTIVE_RK4,
                Map.of(),
                Map.of(),
                Map.of()
        );
        assertThat(CompiledSystemDynamics.parseIntegrator("adaptive-rk4"))
                .isEqualTo(CompiledSystemDynamics.IntegratorKind.ADAPTIVE_RK4);
        assertThat(sd.newIntegrator()).isInstanceOf(AdaptiveRk4Integrator.class);
        SdModel model = sd.newModel();
        sd.newIntegrator().integrateTo(model, 5.0);
        assertThat(model.level("P")).isGreaterThan(1.0);
    }

    private static SdModel growthModel(double s0, double k) {
        Stock population = new Stock("P", s0);
        Flow birth = new Flow("birth", null, "P", m -> k * m.level("P"));
        return new SdModel(List.of(population), List.of(birth));
    }
}
