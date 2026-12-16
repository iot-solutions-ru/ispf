package com.ispf.plugin.sim.experiment;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CalibrationApiTest {

    @Test
    void fitsNormalMeanAndSdFromSyntheticSamples() {
        Map<String, Object> out = CalibrationApi.submitCalibration(Map.of(
                "distribution", "normal",
                "generateSynthetic", true,
                "trueParams", Map.of("mean", 10.0, "sd", 2.0),
                "syntheticCount", 5_000,
                "syntheticSeed", 99L,
                "paramsToFit", List.of("mean", "sd")
        ));
        assertThat(out.get("status")).isEqualTo("COMPLETED");
        @SuppressWarnings("unchecked")
        Map<String, Double> fitted = (Map<String, Double>) out.get("fittedParams");
        assertThat(fitted.get("mean")).isBetween(9.7, 10.3);
        assertThat(fitted.get("sd")).isBetween(1.7, 2.3);
        assertThat(((Number) out.get("cdfRmse")).doubleValue()).isLessThan(0.05);
    }

    @Test
    void fitsExponentialMeanViaMle() {
        CalibrationApi.CalibrationResult result = CalibrationApi.calibrate(
                CalibrationApi.CalibrationRequest.fromMap(Map.of(
                        "distribution", "exponential",
                        "generateSynthetic", true,
                        "trueParams", Map.of("mean", 4.0),
                        "syntheticCount", 8_000,
                        "syntheticSeed", 7L
                ))
        );
        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.fittedParams().get("mean")).isBetween(3.8, 4.2);
        assertThat(result.negativeLogLikelihood()).isFinite();
    }

    @Test
    void notStubStatus() {
        Map<String, Object> out = CalibrationApi.submitCalibration(Map.of(
                "distribution", "normal",
                "samples", List.of(1.0, 2.0, 3.0, 2.5, 1.5),
                "paramsToFit", List.of("mean", "sd")
        ));
        assertThat(out.get("status")).isNotEqualTo("STUB");
        assertThat(out.get("fittedParams")).isInstanceOf(Map.class);
    }

    @Test
    void fromMapRejectsNonNumericSamples() {
        assertThatThrownBy(() -> CalibrationApi.CalibrationRequest.fromMap(Map.of(
                "distribution", "normal",
                "samples", List.of(1.0, "bad", 3.0)
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("samples must be numbers");
    }
}
