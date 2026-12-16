package com.ispf.plugin.sim.sd;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class SdCalibrationTest {

    @Test
    void recoversGrowthRateFromSyntheticStockSeries() {
        double trueK = 0.35;
        double p0 = 10.0;
        double step = 0.1;
        List<SdCalibration.ReferencePoint> series = new ArrayList<>();
        for (int i = 0; i <= 20; i++) {
            double t = i * 0.5;
            series.add(new SdCalibration.ReferencePoint(t, "P", p0 * Math.exp(trueK * t)));
        }

        SdCalibration.CalibrationRequest req = new SdCalibration.CalibrationRequest(
                series,
                List.of(new SdCalibration.ParamBound("k", 0.05, 1.0, 0.1)),
                params -> {
                    double k = params.get("k");
                    return new SdModel(
                            List.of(new Stock("P", p0)),
                            List.of(new Flow("birth", null, "P", m -> k * m.level("P"))));
                },
                params -> new Rk4Integrator(step),
                5,
                28
        );

        SdCalibration.CalibrationResult result = req.fit();
        assertThat(result.fittedParams().get("k")).isCloseTo(trueK, within(0.02));
        assertThat(result.sse()).isLessThan(1.0);
        assertThat(result.toMap()).containsEntry("kind", "sd-trajectory-lsq");
    }

    @Test
    void fromMapSubmitFitsSyntheticSeries() {
        List<Map<String, Object>> series = new ArrayList<>();
        double trueK = 0.2;
        double p0 = 5.0;
        for (int i = 0; i <= 15; i++) {
            double t = i * 0.5;
            series.add(Map.of("t", t, "y", p0 * Math.exp(trueK * t)));
        }
        Map<String, Object> body = Map.of(
                "series", series,
                "initialLevel", p0,
                "params", List.of(Map.of("name", "k", "lo", 0.01, "hi", 1.0, "initial", 0.5)),
                "stepMinutes", 0.1,
                "coordinateRounds", 4,
                "lineSearchIters", 20
        );
        Map<String, Object> out = SdCalibration.submit(body);
        @SuppressWarnings("unchecked")
        Map<String, Double> fitted = (Map<String, Double>) out.get("fittedParams");
        assertThat(fitted.get("k")).isCloseTo(trueK, within(0.03));
        assertThat(out).containsEntry("demo", true);
    }

    @Test
    void fromMapRejectsModelPathAndMultiParamsAndTinyStep() {
        List<Map<String, Object>> series = List.of(
                Map.of("t", 0.0, "y", 1.0),
                Map.of("t", 1.0, "y", 1.2)
        );
        assertThatThrownBy(() -> SdCalibration.submit(Map.of(
                "series", series,
                "modelPath", "root.platform.devices.x"
        ))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("modelPath");

        assertThatThrownBy(() -> SdCalibration.submit(Map.of(
                "series", series,
                "params", List.of(
                        Map.of("name", "k", "lo", 0.0, "hi", 1.0, "initial", 0.2),
                        Map.of("name", "extra", "lo", 0.0, "hi", 1.0, "initial", 0.1)
                )
        ))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exactly one parameter");

        assertThatThrownBy(() -> SdCalibration.submit(Map.of(
                "series", series,
                "stepMinutes", 1e-6
        ))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("stepMinutes");

        assertThatThrownBy(() -> SdCalibration.submit(Map.of(
                "series", List.of(Map.of("t", 1.0, "y", 2.0)),
                "params", List.of(Map.of("name", "k", "lo", 0.0, "hi", 1.0, "initial", 0.2))
        ))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("initialLevel");
    }
}
