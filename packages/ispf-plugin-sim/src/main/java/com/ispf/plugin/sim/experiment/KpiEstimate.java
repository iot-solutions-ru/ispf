package com.ispf.plugin.sim.experiment;

/** Sample mean and 95% half-width for one KPI across replications. */
public record KpiEstimate(String name, double mean, double sampleStdDev, double halfWidth95, int n) {
}