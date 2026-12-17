package com.ispf.plugin.sim.distribution;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/** Factory for continuous/discrete distributions used by ISPF Sim. */
public final class Distributions {
    private Distributions() {}

    public static Distribution fromSpec(Map<String, Object> spec) {
        if (spec == null) {
            throw new IllegalArgumentException("distribution spec required");
        }
        String type = String.valueOf(spec.getOrDefault("type", "")).toLowerCase();
        return switch (type) {
            case "uniform" -> uniform(d(spec, "min", 0), d(spec, "max", 1));
            case "exponential", "exp" -> exponential(d(spec, "mean", 1));
            case "normal" -> normal(d(spec, "mean", 0), d(spec, "sd", 1));
            case "truncatednormal", "truncated_normal" -> truncatedNormal(
                    d(spec, "mean", 0), d(spec, "sd", 1), d(spec, "min", Double.NEGATIVE_INFINITY), d(spec, "max", Double.POSITIVE_INFINITY));
            case "lognormal" -> lognormal(d(spec, "mu", 0), d(spec, "sigma", 1));
            case "triangular" -> triangular(d(spec, "min", 0), d(spec, "mode", 0.5), d(spec, "max", 1));
            case "pert" -> pert(d(spec, "min", 0), d(spec, "mode", 0.5), d(spec, "max", 1));
            case "gamma" -> gamma(d(spec, "shape", 1), d(spec, "scale", 1));
            case "erlang" -> erlang(i(spec, "k", 1), d(spec, "mean", 1));
            case "weibull" -> weibull(d(spec, "shape", 1), d(spec, "scale", 1));
            case "beta" -> beta(d(spec, "alpha", 1), d(spec, "beta", 1));
            case "empirical", "empirical_continuous" -> empiricalContinuous(spec);
            case "bernoulli" -> bernoulli(d(spec, "p", 0.5));
            case "binomial" -> binomial(i(spec, "n", 1), d(spec, "p", 0.5));
            case "poisson" -> poisson(d(spec, "lambda", 1));
            case "geometric" -> geometric(d(spec, "p", 0.5));
            case "empirical_discrete" -> empiricalDiscrete(spec);
            case "constant" -> rng -> d(spec, "value", 0);
            default -> throw new IllegalArgumentException("Unknown distribution type: " + type);
        };
    }

    public static Distribution uniform(double min, double max) {
        return rng -> min + (max - min) * rng.nextDouble();
    }

    public static Distribution exponential(double mean) {
        double rate = 1.0 / mean;
        return rng -> {
            double u = Math.max(rng.nextDouble(), 1e-16);
            return -Math.log(u) / rate;
        };
    }

    public static Distribution normal(double mean, double sd) {
        return rng -> mean + sd * rng.nextGaussian();
    }

    public static Distribution truncatedNormal(double mean, double sd, double min, double max) {
        return rng -> {
            for (int i = 0; i < 1000; i++) {
                double x = mean + sd * rng.nextGaussian();
                if (x >= min && x <= max) {
                    return x;
                }
            }
            return Math.min(max, Math.max(min, mean));
        };
    }

    public static Distribution lognormal(double mu, double sigma) {
        return rng -> Math.exp(mu + sigma * rng.nextGaussian());
    }

    public static Distribution triangular(double min, double mode, double max) {
        double fc = (mode - min) / (max - min);
        return rng -> {
            double u = rng.nextDouble();
            if (u < fc) {
                return min + Math.sqrt(u * (max - min) * (mode - min));
            }
            return max - Math.sqrt((1 - u) * (max - min) * (max - mode));
        };
    }

    public static Distribution pert(double min, double mode, double max) {
        double mean = (min + 4 * mode + max) / 6.0;
        double alpha = 1 + 4 * (mean - min) / (max - min);
        double betaP = 1 + 4 * (max - mean) / (max - min);
        Distribution b = beta(alpha, betaP);
        return rng -> min + (max - min) * b.sample(rng);
    }

    public static Distribution gamma(double shape, double scale) {
        return rng -> scale * sampleGamma(rng, shape);
    }

    public static Distribution erlang(int k, double mean) {
        double scale = mean / k;
        return rng -> {
            double s = 0;
            for (int i = 0; i < k; i++) {
                s += exponential(scale).sample(rng);
            }
            return s;
        };
    }

    public static Distribution weibull(double shape, double scale) {
        return rng -> {
            double u = Math.max(rng.nextDouble(), 1e-16);
            return scale * Math.pow(-Math.log(u), 1.0 / shape);
        };
    }

    public static Distribution beta(double alpha, double beta) {
        return rng -> {
            double x = sampleGamma(rng, alpha);
            double y = sampleGamma(rng, beta);
            return x / (x + y);
        };
    }

    public static Distribution bernoulli(double p) {
        return rng -> rng.nextDouble() < p ? 1.0 : 0.0;
    }

    public static Distribution binomial(int n, double p) {
        return rng -> {
            int c = 0;
            for (int i = 0; i < n; i++) {
                if (rng.nextDouble() < p) {
                    c++;
                }
            }
            return c;
        };
    }

    public static Distribution poisson(double lambda) {
        return rng -> {
            double L = Math.exp(-lambda);
            int k = 0;
            double p = 1.0;
            do {
                k++;
                p *= rng.nextDouble();
            } while (p > L);
            return k - 1;
        };
    }

    public static Distribution geometric(double p) {
        return rng -> {
            double u = Math.max(rng.nextDouble(), 1e-16);
            return Math.floor(Math.log(u) / Math.log(1 - p));
        };
    }

    @SuppressWarnings("unchecked")
    private static Distribution empiricalContinuous(Map<String, Object> spec) {
        List<Number> xs = (List<Number>) spec.getOrDefault("x", List.of(0, 1));
        List<Number> cdf = (List<Number>) spec.getOrDefault("cdf", List.of(0, 1));
        return rng -> {
            double u = rng.nextDouble();
            for (int i = 1; i < cdf.size(); i++) {
                double c0 = cdf.get(i - 1).doubleValue();
                double c1 = cdf.get(i).doubleValue();
                if (u <= c1) {
                    double t = (u - c0) / Math.max(1e-16, c1 - c0);
                    double x0 = xs.get(i - 1).doubleValue();
                    double x1 = xs.get(i).doubleValue();
                    return x0 + t * (x1 - x0);
                }
            }
            return xs.get(xs.size() - 1).doubleValue();
        };
    }

    @SuppressWarnings("unchecked")
    private static Distribution empiricalDiscrete(Map<String, Object> spec) {
        List<Map<String, Object>> table = (List<Map<String, Object>>) spec.getOrDefault("table", List.of());
        double[] values = new double[table.size()];
        double[] probs = new double[table.size()];
        double sum = 0;
        for (int i = 0; i < table.size(); i++) {
            values[i] = ((Number) table.get(i).get("value")).doubleValue();
            probs[i] = ((Number) table.get(i).get("p")).doubleValue();
            sum += probs[i];
        }
        for (int i = 0; i < probs.length; i++) {
            probs[i] /= sum;
        }
        return rng -> {
            double u = rng.nextDouble();
            double acc = 0;
            for (int i = 0; i < probs.length; i++) {
                acc += probs[i];
                if (u <= acc) {
                    return values[i];
                }
            }
            return values[values.length - 1];
        };
    }

    /** Marsaglia-Tsang for shape >= 1; boost for shape < 1. */
    private static double sampleGamma(RandomGenerator rng, double shape) {
        if (shape < 1.0) {
            return sampleGamma(rng, shape + 1.0) * Math.pow(rng.nextDouble(), 1.0 / shape);
        }
        double d = shape - 1.0 / 3.0;
        double c = 1.0 / Math.sqrt(9.0 * d);
        while (true) {
            double x, v;
            do {
                x = rng.nextGaussian();
                v = 1.0 + c * x;
            } while (v <= 0);
            v = v * v * v;
            double u = rng.nextDouble();
            if (u < 1.0 - 0.0331 * (x * x) * (x * x)) {
                return d * v;
            }
            if (Math.log(u) < 0.5 * x * x + d * (1.0 - v + Math.log(v))) {
                return d * v;
            }
        }
    }

    private static double d(Map<String, Object> m, String k, double def) {
        Object v = m.get(k);
        return v instanceof Number n ? n.doubleValue() : def;
    }

    private static int i(Map<String, Object> m, String k, int def) {
        Object v = m.get(k);
        return v instanceof Number n ? n.intValue() : def;
    }

    /** Non-stationary Poisson: intensity(tick) -> next interarrival. */
    public static double nextNonstationaryPoisson(RandomGenerator rng, double intensityPerTick, double maxDt) {
        if (intensityPerTick <= 0) {
            return maxDt;
        }
        return Math.min(maxDt, exponential(1.0 / intensityPerTick).sample(rng));
    }
}
