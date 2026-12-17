package com.ispf.plugin.sim.stats;

import java.util.Arrays;

public final class ObservationStat {
    private final String name;
    private long count;
    private double sum;
    private double sumSq;
    private double min = Double.POSITIVE_INFINITY;
    private double max = Double.NEGATIVE_INFINITY;
    private final double[] hist;
    private final double histMin;
    private final double histMax;

    public ObservationStat(String name, int bins, double histMin, double histMax) {
        this.name = name;
        this.hist = new double[Math.max(1, bins)];
        this.histMin = histMin;
        this.histMax = histMax;
    }

    public void observe(double value) {
        count++;
        sum += value;
        sumSq += value * value;
        min = Math.min(min, value);
        max = Math.max(max, value);
        if (histMax > histMin) {
            int idx = (int) ((value - histMin) / (histMax - histMin) * hist.length);
            if (idx < 0) idx = 0;
            if (idx >= hist.length) idx = hist.length - 1;
            hist[idx]++;
        }
    }

    public String name() { return name; }
    public long count() { return count; }
    public double mean() { return count == 0 ? 0 : sum / count; }
    public double variance() {
        if (count < 2) return 0;
        double m = mean();
        return Math.max(0, sumSq / count - m * m);
    }
    public double min() { return count == 0 ? 0 : min; }
    public double max() { return count == 0 ? 0 : max; }
    public double[] histogram() { return Arrays.copyOf(hist, hist.length); }
}
