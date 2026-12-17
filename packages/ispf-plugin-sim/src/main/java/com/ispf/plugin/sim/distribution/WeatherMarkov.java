package com.ispf.plugin.sim.distribution;

import java.util.random.RandomGenerator;

/** Discrete-time weather Markov chain over named states. */
public final class WeatherMarkov {
    private final String[] states;
    private final double[][] transition;
    private int index;

    public WeatherMarkov(String[] states, double[][] transition, int startIndex) {
        this.states = states;
        this.transition = transition;
        this.index = startIndex;
    }

    public String state() {
        return states[index];
    }

    public int index() {
        return index;
    }

    public String step(RandomGenerator rng) {
        double u = rng.nextDouble();
        double acc = 0;
        double[] row = transition[index];
        for (int j = 0; j < row.length; j++) {
            acc += row[j];
            if (u <= acc) {
                index = j;
                return states[index];
            }
        }
        index = row.length - 1;
        return states[index];
    }
}
