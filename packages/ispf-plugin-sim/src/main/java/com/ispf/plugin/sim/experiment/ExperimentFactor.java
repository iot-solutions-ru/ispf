package com.ispf.plugin.sim.experiment;

import java.util.List;

/** One experimental factor (parameter) and discrete levels for sensitivity / design. */
public record ExperimentFactor(String parameterName, List<Double> levels) {
    public ExperimentFactor {
        if (parameterName == null || parameterName.isBlank()) {
            throw new IllegalArgumentException("parameterName is required");
        }
        if (levels == null || levels.isEmpty()) {
            throw new IllegalArgumentException("levels required for factor " + parameterName);
        }
        levels = List.copyOf(levels);
    }
}