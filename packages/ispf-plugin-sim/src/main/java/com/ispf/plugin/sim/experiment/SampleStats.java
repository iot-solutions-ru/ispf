package com.ispf.plugin.sim.experiment;

import java.util.List;

final class SampleStats {

    private SampleStats() {
    }

    static KpiEstimate estimate(String name, List<Double> samples) {
        int n = samples.size();
        if (n == 0) {
            return new KpiEstimate(name, Double.NaN, Double.NaN, Double.NaN, 0);
        }
        double mean = 0;
        for (double v : samples) {
            mean += v;
        }
        mean /= n;
        if (n == 1) {
            return new KpiEstimate(name, mean, 0, Double.POSITIVE_INFINITY, n);
        }
        double sumSq = 0;
        for (double v : samples) {
            double d = v - mean;
            sumSq += d * d;
        }
        double std = Math.sqrt(sumSq / (n - 1));
        double half = halfWidth95(std, n);
        return new KpiEstimate(name, mean, std, half, n);
    }

    static double halfWidth95(double sampleStdDev, int n) {
        if (n <= 1) {
            return Double.POSITIVE_INFINITY;
        }
        double t = tCritical95(n - 1);
        return t * sampleStdDev / Math.sqrt(n);
    }

    /** Two-sided 95% Student-t critical value (approximation for df >= 1). */
    static double tCritical95(int df) {
        if (df >= 120) {
            return 1.96;
        }
        // Table for small df; adequate for Monte Carlo stopping MVP.
        return switch (df) {
            case 1 -> 12.706;
            case 2 -> 4.303;
            case 3 -> 3.182;
            case 4 -> 2.776;
            case 5 -> 2.571;
            case 6 -> 2.447;
            case 7 -> 2.365;
            case 8 -> 2.306;
            case 9 -> 2.262;
            case 10 -> 2.228;
            case 11 -> 2.201;
            case 12 -> 2.179;
            case 13 -> 2.160;
            case 14 -> 2.145;
            case 15 -> 2.131;
            case 16 -> 2.120;
            case 17 -> 2.110;
            case 18 -> 2.101;
            case 19 -> 2.093;
            case 20 -> 2.086;
            case 21 -> 2.080;
            case 22 -> 2.074;
            case 23 -> 2.069;
            case 24 -> 2.064;
            case 25 -> 2.060;
            case 26 -> 2.056;
            case 27 -> 2.052;
            case 28 -> 2.048;
            case 29 -> 2.045;
            default -> 1.96 + (2.0 - 1.96) * Math.max(0, 30 - df) / 30.0;
        };
    }

}