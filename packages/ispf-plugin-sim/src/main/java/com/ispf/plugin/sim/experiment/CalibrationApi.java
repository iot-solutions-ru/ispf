package com.ispf.plugin.sim.experiment;

import com.ispf.plugin.sim.distribution.Distributions;
import com.ispf.plugin.sim.rng.SimRandom;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * Fit 1–2 distribution parameters against synthetic (or supplied) samples.
 *
 * <p>Supports {@code normal} (mean, sd) and {@code exponential} (mean) via closed-form MLE,
 * with an optional least-squares refinement of the second parameter against the empirical CDF
 * for two-parameter cases. No customer telemetry — designed for synthetic lab samples.</p>
 */
public final class CalibrationApi {

    public static final int MAX_SAMPLES = 100_000;

    private CalibrationApi() {
    }

    public static Map<String, Object> submitCalibration(Map<String, Object> request) {
        CalibrationRequest req = CalibrationRequest.fromMap(request != null ? request : Map.of());
        CalibrationResult result = calibrate(req);
        return result.toMap();
    }

    public static CalibrationResult calibrate(CalibrationRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("calibration request required");
        }
        List<Double> samples = request.samples();
        if (samples == null || samples.isEmpty()) {
            samples = generateSynthetic(request);
        }
        if (samples.size() > MAX_SAMPLES) {
            throw new IllegalArgumentException("sample count exceeds " + MAX_SAMPLES);
        }
        if (samples.size() < 2) {
            throw new IllegalArgumentException("at least 2 samples required");
        }

        return switch (request.distribution()) {
            case NORMAL -> fitNormal(samples, request.paramsToFit());
            case EXPONENTIAL -> fitExponential(samples, request.paramsToFit());
        };
    }

    private static List<Double> generateSynthetic(CalibrationRequest request) {
        if (!request.generateSynthetic()) {
            throw new IllegalArgumentException("samples required (or set generateSynthetic with trueParams)");
        }
        Map<String, Double> truth = request.trueParams();
        if (truth == null || truth.isEmpty()) {
            throw new IllegalArgumentException("trueParams required when generateSynthetic=true");
        }
        int n = Math.max(2, Math.min(request.syntheticCount(), MAX_SAMPLES));
        RandomGenerator rng = new SimRandom(request.syntheticSeed()).master();
        var dist = switch (request.distribution()) {
            case NORMAL -> Distributions.normal(
                    truth.getOrDefault("mean", 0.0),
                    Math.max(1e-12, truth.getOrDefault("sd", 1.0)));
            case EXPONENTIAL -> Distributions.exponential(Math.max(1e-12, truth.getOrDefault("mean", 1.0)));
        };
        List<Double> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(dist.sample(rng));
        }
        return out;
    }

    private static CalibrationResult fitNormal(List<Double> samples, List<String> paramsToFit) {
        int n = samples.size();
        double sum = 0;
        for (double v : samples) {
            sum += v;
        }
        double mleMean = sum / n;
        double sumSq = 0;
        for (double v : samples) {
            double d = v - mleMean;
            sumSq += d * d;
        }
        // MLE variance uses /n (not /n-1).
        double mleSd = Math.sqrt(sumSq / n);

        List<String> fit = normalizeParams(paramsToFit, List.of("mean", "sd"));
        Map<String, Double> fitted = new LinkedHashMap<>();
        fitted.put("mean", mleMean);
        if (fit.contains("sd")) {
            // Optional LSQ refinement of sd against empirical CDF with mean held at MLE.
            fitted.put("sd", refineSdLeastSquares(samples, mleMean, mleSd));
        } else {
            fitted.put("sd", mleSd);
        }

        double nll = normalNll(samples, fitted.get("mean"), fitted.get("sd"));
        double rmse = cdfRmse(samples, x -> normalCdf(x, fitted.get("mean"), fitted.get("sd")));
        return new CalibrationResult(
                "COMPLETED",
                "normal",
                fit,
                fitted,
                n,
                nll,
                rmse,
                "MLE mean/sd with optional LSQ sd refinement vs empirical CDF (synthetic samples only)."
        );
    }

    private static CalibrationResult fitExponential(List<Double> samples, List<String> paramsToFit) {
        int n = samples.size();
        double sum = 0;
        for (double v : samples) {
            if (v < 0) {
                throw new IllegalArgumentException("exponential samples must be non-negative");
            }
            sum += v;
        }
        double mleMean = sum / n;
        List<String> fit = normalizeParams(paramsToFit, List.of("mean"));
        Map<String, Double> fitted = new LinkedHashMap<>();
        fitted.put("mean", mleMean);
        if (fit.size() == 2 && fit.contains("rate")) {
            fitted.put("rate", 1.0 / Math.max(1e-12, mleMean));
        }
        double nll = exponentialNll(samples, mleMean);
        double rmse = cdfRmse(samples, x -> 1.0 - Math.exp(-x / Math.max(1e-12, mleMean)));
        return new CalibrationResult(
                "COMPLETED",
                "exponential",
                fit,
                fitted,
                n,
                nll,
                rmse,
                "Closed-form MLE for exponential mean (synthetic samples only)."
        );
    }

    /** One-dimensional golden-section style search for sd minimizing CDF RMSE. */
    private static double refineSdLeastSquares(List<Double> samples, double mean, double mleSd) {
        double lo = Math.max(1e-9, mleSd * 0.25);
        double hi = Math.max(lo * 2, mleSd * 4);
        double best = mleSd;
        double bestRmse = cdfRmse(samples, x -> normalCdf(x, mean, mleSd));
        // Coarse grid then local polish — enough for 1-param LSQ without claiming a full optimizer.
        for (int i = 0; i <= 40; i++) {
            double sd = lo + (hi - lo) * i / 40.0;
            double rmse = cdfRmse(samples, x -> normalCdf(x, mean, sd));
            if (rmse < bestRmse) {
                bestRmse = rmse;
                best = sd;
            }
        }
        return best;
    }

    private static double normalNll(List<Double> samples, double mean, double sd) {
        double s = Math.max(1e-12, sd);
        double nll = samples.size() * (Math.log(s) + 0.5 * Math.log(2 * Math.PI));
        double inv2s2 = 1.0 / (2 * s * s);
        for (double v : samples) {
            double d = v - mean;
            nll += inv2s2 * d * d;
        }
        return nll;
    }

    private static double exponentialNll(List<Double> samples, double mean) {
        double m = Math.max(1e-12, mean);
        double nll = samples.size() * Math.log(m);
        for (double v : samples) {
            nll += v / m;
        }
        return nll;
    }

    private static double normalCdf(double x, double mean, double sd) {
        double z = (x - mean) / Math.max(1e-12, sd);
        return 0.5 * (1.0 + erf(z / Math.sqrt(2.0)));
    }

    /** Abramowitz–Stegun erf approximation. */
    private static double erf(double x) {
        double sign = x < 0 ? -1 : 1;
        double ax = Math.abs(x);
        double t = 1.0 / (1.0 + 0.3275911 * ax);
        double y = 1.0 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592)
                * t * Math.exp(-ax * ax);
        return sign * y;
    }

    private static double cdfRmse(List<Double> samples, java.util.function.DoubleUnaryOperator modelCdf) {
        List<Double> sorted = new ArrayList<>(samples);
        sorted.sort(Double::compareTo);
        int n = sorted.size();
        double sumSq = 0;
        for (int i = 0; i < n; i++) {
            double empirical = (i + 1.0) / n;
            double model = modelCdf.applyAsDouble(sorted.get(i));
            double d = empirical - model;
            sumSq += d * d;
        }
        return Math.sqrt(sumSq / n);
    }

    private static List<String> normalizeParams(List<String> requested, List<String> defaults) {
        if (requested == null || requested.isEmpty()) {
            return List.copyOf(defaults);
        }
        List<String> out = new ArrayList<>();
        for (String p : requested) {
            if (p != null && !p.isBlank()) {
                out.add(p.trim().toLowerCase(Locale.ROOT));
            }
        }
        if (out.isEmpty()) {
            return List.copyOf(defaults);
        }
        if (out.size() > 2) {
            throw new IllegalArgumentException("paramsToFit supports at most 2 parameters");
        }
        return List.copyOf(out);
    }

    public enum DistributionKind {
        NORMAL,
        EXPONENTIAL;

        static DistributionKind parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return NORMAL;
            }
            String n = raw.trim().toLowerCase(Locale.ROOT);
            return switch (n) {
                case "normal", "gaussian" -> NORMAL;
                case "exponential", "exp" -> EXPONENTIAL;
                default -> throw new IllegalArgumentException(
                        "unsupported distribution for calibration: " + raw + " (supported: normal, exponential)");
            };
        }
    }

    public record CalibrationRequest(
            DistributionKind distribution,
            List<Double> samples,
            List<String> paramsToFit,
            boolean generateSynthetic,
            Map<String, Double> trueParams,
            int syntheticCount,
            long syntheticSeed
    ) {
        @SuppressWarnings("unchecked")
        public static CalibrationRequest fromMap(Map<String, Object> raw) {
            DistributionKind kind = DistributionKind.parse(stringVal(raw.get("distribution")));
            List<Double> samples = null;
            if (raw.get("samples") instanceof List<?> list) {
                samples = new ArrayList<>(list.size());
                for (Object v : list) {
                    if (!(v instanceof Number n)) {
                        throw new IllegalArgumentException(
                                "samples must be numbers (got "
                                        + (v == null ? "null" : v.getClass().getSimpleName())
                                        + ")");
                    }
                    samples.add(n.doubleValue());
                }
            } else if (raw.get("samples") != null) {
                throw new IllegalArgumentException("samples must be a list of numbers");
            }
            List<String> paramsToFit = null;
            if (raw.get("paramsToFit") instanceof List<?> list) {
                paramsToFit = list.stream().map(String::valueOf).toList();
            }
            boolean gen = boolVal(raw.get("generateSynthetic"), samples == null || samples.isEmpty());
            Map<String, Double> truth = doubleMap(raw.get("trueParams"));
            int count = intVal(raw.get("syntheticCount"), 1_000);
            long seed = longVal(raw.get("syntheticSeed"), 42L);
            return new CalibrationRequest(kind, samples, paramsToFit, gen, truth, count, seed);
        }
    }

    public record CalibrationResult(
            String status,
            String distribution,
            List<String> paramsFitted,
            Map<String, Double> fittedParams,
            int sampleCount,
            double negativeLogLikelihood,
            double cdfRmse,
            String note
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", status);
            out.put("distribution", distribution);
            out.put("paramsFitted", paramsFitted);
            out.put("fittedParams", fittedParams);
            out.put("sampleCount", sampleCount);
            out.put("negativeLogLikelihood", negativeLogLikelihood);
            out.put("cdfRmse", cdfRmse);
            out.put("note", note);
            return out;
        }
    }

    private static String stringVal(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static int intVal(Object o, int def) {
        return o instanceof Number n ? n.intValue() : def;
    }

    private static long longVal(Object o, long def) {
        return o instanceof Number n ? n.longValue() : def;
    }

    private static boolean boolVal(Object o, boolean def) {
        if (o instanceof Boolean b) {
            return b;
        }
        if (o instanceof String s) {
            return Boolean.parseBoolean(s);
        }
        return def;
    }

    private static Map<String, Double> doubleMap(Object raw) {
        Map<String, Double> out = new LinkedHashMap<>();
        if (raw instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getValue() instanceof Number n) {
                    out.put(String.valueOf(e.getKey()), n.doubleValue());
                }
            }
        }
        return out;
    }
}
