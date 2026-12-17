package com.ispf.plugin.sim.sd;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Trajectory least-squares calibration of SD parameters against a reference stock series.
 * <p>
 * Distinct from E3 {@code CalibrationApi} (distribution MLE on i.i.d. samples). This API fits
 * continuous SD rate/aux parameters so a simulated stock trajectory matches reference
 * {@code (t, level)} points under a caller-supplied model factory.
 *
 * <p>Uses coordinate-descent / nested 1-D golden-section search over bounded parameters —
 * lab-quality, not a production optimizer claim.
 *
 * <p>The optional REST {@code fromMap}/{@code submit} path is a <strong>demo</strong> that fits
 * only exponential growth {@code dP/dt = k·P} with a single parameter {@code k}. It rejects
 * {@code modelPath} and multi-parameter bodies. Hard caps bound sync CPU cost.
 */
public final class SdCalibration {

    public static final int MAX_SERIES_POINTS = 500;
    public static final int MAX_COORDINATE_ROUNDS = 8;
    public static final int MAX_LINE_SEARCH_ITERS = 40;
    public static final double MIN_STEP_MINUTES = 1e-3;
    public static final double MAX_SERIES_TIME_MINUTES = 10_000.0;
    /** Cap RK4 steps per SSE evaluation (approx {@code t_max / stepMinutes}). */
    public static final int MAX_RK4_STEPS_PER_EVAL = 50_000;

    private SdCalibration() {
    }

    public static CalibrationResult fit(CalibrationRequest request) {
        Objects.requireNonNull(request, "request");
        if (request.reference().isEmpty()) {
            throw new IllegalArgumentException("reference series required");
        }
        if (request.params().isEmpty()) {
            throw new IllegalArgumentException("at least one parameter to fit");
        }
        Map<String, Double> fitted = new LinkedHashMap<>();
        for (ParamBound p : request.params()) {
            fitted.put(p.name(), clamp(p.initial(), p.lo(), p.hi()));
        }

        double bestSse = Double.POSITIVE_INFINITY;
        Map<String, Double> best = new LinkedHashMap<>(fitted);
        int rounds = Math.max(1, request.coordinateRounds());
        for (int round = 0; round < rounds; round++) {
            for (ParamBound p : request.params()) {
                double lo = p.lo();
                double hi = p.hi();
                double a = lo;
                double b = hi;
                final double phi = (Math.sqrt(5.0) - 1.0) / 2.0;
                double c = b - phi * (b - a);
                double d = a + phi * (b - a);
                for (int it = 0; it < request.lineSearchIters(); it++) {
                    fitted.put(p.name(), c);
                    double fc = sse(request, fitted);
                    fitted.put(p.name(), d);
                    double fd = sse(request, fitted);
                    if (fc < fd) {
                        b = d;
                        d = c;
                        c = b - phi * (b - a);
                    } else {
                        a = c;
                        c = d;
                        d = a + phi * (b - a);
                    }
                }
                double mid = 0.5 * (a + b);
                fitted.put(p.name(), clamp(mid, lo, hi));
            }
            double sse = sse(request, fitted);
            if (sse < bestSse) {
                bestSse = sse;
                best = new LinkedHashMap<>(fitted);
            }
        }
        return new CalibrationResult(Map.copyOf(best), bestSse, request.reference().size());
    }

    public static Map<String, Object> submit(Map<String, Object> body) {
        return CalibrationRequest.fromMap(body).fit().toMap();
    }

    private static double sse(CalibrationRequest request, Map<String, Double> params) {
        SdModel model = request.modelFactory().apply(params);
        SdIntegrator integrator = request.integratorFactory().apply(params);
        double sse = 0.0;
        double tPrev = model.timeMinutes();
        for (ReferencePoint pt : request.reference()) {
            if (pt.timeMinutes() < tPrev) {
                throw new IllegalArgumentException("reference series must be non-decreasing in time");
            }
            if (pt.timeMinutes() > tPrev) {
                integrator.integrateTo(model, pt.timeMinutes());
                tPrev = pt.timeMinutes();
            }
            double y = model.level(pt.stockId());
            double e = y - pt.level();
            sse += e * e;
        }
        return sse;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public record ReferencePoint(double timeMinutes, String stockId, double level) {
        public ReferencePoint {
            if (!Double.isFinite(timeMinutes) || timeMinutes < 0.0) {
                throw new IllegalArgumentException("timeMinutes must be finite and >= 0");
            }
            if (stockId == null || stockId.isBlank()) {
                throw new IllegalArgumentException("stockId required");
            }
            if (!Double.isFinite(level)) {
                throw new IllegalArgumentException("level must be finite");
            }
        }
    }

    public record ParamBound(String name, double lo, double hi, double initial) {
        public ParamBound {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("param name required");
            }
            if (!(lo <= hi) || !Double.isFinite(lo) || !Double.isFinite(hi)) {
                throw new IllegalArgumentException("param bounds must be finite with lo <= hi");
            }
            if (!Double.isFinite(initial)) {
                throw new IllegalArgumentException("initial must be finite");
            }
        }
    }

    public record CalibrationResult(Map<String, Double> fittedParams, double sse, int points) {
        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("fittedParams", fittedParams);
            out.put("sse", sse);
            out.put("points", points);
            out.put("rmse", points > 0 ? Math.sqrt(sse / points) : 0.0);
            out.put("kind", "sd-trajectory-lsq");
            out.put("demo", true);
            return Map.copyOf(out);
        }
    }

    public record CalibrationRequest(
            List<ReferencePoint> reference,
            List<ParamBound> params,
            Function<Map<String, Double>, SdModel> modelFactory,
            Function<Map<String, Double>, SdIntegrator> integratorFactory,
            int coordinateRounds,
            int lineSearchIters
    ) {
        public CalibrationRequest {
            reference = List.copyOf(Objects.requireNonNull(reference, "reference"));
            params = List.copyOf(Objects.requireNonNull(params, "params"));
            Objects.requireNonNull(modelFactory, "modelFactory");
            Objects.requireNonNull(integratorFactory, "integratorFactory");
            if (coordinateRounds < 1 || coordinateRounds > MAX_COORDINATE_ROUNDS) {
                throw new IllegalArgumentException(
                        "coordinateRounds must be in 1.." + MAX_COORDINATE_ROUNDS);
            }
            if (lineSearchIters < 1 || lineSearchIters > MAX_LINE_SEARCH_ITERS) {
                throw new IllegalArgumentException(
                        "lineSearchIters must be in 1.." + MAX_LINE_SEARCH_ITERS);
            }
        }

        public CalibrationResult fit() {
            return SdCalibration.fit(this);
        }

        /**
         * Demo REST request: exponential growth {@code dP/dt = k·P} with exactly one param {@code k}.
         * Rejects {@code modelPath} and multi-param bodies. Caps series length, time, step, and search.
         */
        @SuppressWarnings("unchecked")
        public static CalibrationRequest fromMap(Map<String, Object> body) {
            Objects.requireNonNull(body, "body");
            if (body.get("modelPath") != null && !String.valueOf(body.get("modelPath")).isBlank()) {
                throw new IllegalArgumentException(
                        "sd-calibration is a demo dP/dt=k·P fit; modelPath is not supported "
                                + "(compile a factory via SdCalibration.fit in-process instead)");
            }

            List<ReferencePoint> series = new ArrayList<>();
            Object rawSeries = body.get("series");
            if (!(rawSeries instanceof List<?> list) || list.isEmpty()) {
                throw new IllegalArgumentException("series list required");
            }
            if (list.size() > MAX_SERIES_POINTS) {
                throw new IllegalArgumentException("series length exceeds " + MAX_SERIES_POINTS);
            }
            String stockId = body.get("stockId") != null ? String.valueOf(body.get("stockId")) : "P";
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> m)) {
                    throw new IllegalArgumentException("series rows must be objects");
                }
                Map<String, Object> row = (Map<String, Object>) m;
                Object tRaw = row.containsKey("t") ? row.get("t") : row.get("timeMinutes");
                Object yRaw = row.containsKey("y") ? row.get("y") : row.get("level");
                if (!(tRaw instanceof Number t) || !(yRaw instanceof Number y)) {
                    throw new IllegalArgumentException("series rows need numeric t/y");
                }
                if (t.doubleValue() > MAX_SERIES_TIME_MINUTES) {
                    throw new IllegalArgumentException(
                            "series time exceeds " + MAX_SERIES_TIME_MINUTES + " minutes");
                }
                String sid = row.get("stockId") != null ? String.valueOf(row.get("stockId")) : stockId;
                series.add(new ReferencePoint(t.doubleValue(), sid, y.doubleValue()));
            }

            List<ParamBound> bounds = new ArrayList<>();
            Object rawParams = body.get("params");
            if (rawParams instanceof List<?> plist) {
                for (Object item : plist) {
                    if (!(item instanceof Map<?, ?> m)) {
                        continue;
                    }
                    Map<String, Object> row = (Map<String, Object>) m;
                    String name = String.valueOf(row.getOrDefault("name", "k"));
                    double lo = row.get("lo") instanceof Number n ? n.doubleValue() : 0.0;
                    double hi = row.get("hi") instanceof Number n ? n.doubleValue() : 2.0;
                    double init = row.get("initial") instanceof Number n ? n.doubleValue() : 0.5 * (lo + hi);
                    bounds.add(new ParamBound(name, lo, hi, init));
                }
            }
            if (bounds.isEmpty()) {
                bounds.add(new ParamBound("k", 0.0, 2.0, 0.2));
            }
            if (bounds.size() != 1) {
                throw new IllegalArgumentException(
                        "sd-calibration demo fits exactly one parameter (k); got " + bounds.size());
            }

            double step = body.get("stepMinutes") instanceof Number n ? n.doubleValue() : 0.05;
            if (!(step >= MIN_STEP_MINUTES) || !Double.isFinite(step)) {
                throw new IllegalArgumentException(
                        "stepMinutes must be >= " + MIN_STEP_MINUTES + " and finite");
            }
            double tMax = series.getLast().timeMinutes();
            if (tMax / step > MAX_RK4_STEPS_PER_EVAL) {
                throw new IllegalArgumentException(
                        "t_max/stepMinutes exceeds " + MAX_RK4_STEPS_PER_EVAL
                                + " RK4 steps per evaluation; increase stepMinutes or shorten series");
            }

            // P(0): explicit initialLevel, or first sample must be at t=0.
            final double p0;
            if (body.get("initialLevel") instanceof Number n) {
                p0 = n.doubleValue();
            } else {
                ReferencePoint first = series.getFirst();
                if (first.timeMinutes() != 0.0) {
                    throw new IllegalArgumentException(
                            "initialLevel required when first series point is not at t=0");
                }
                p0 = first.level();
            }
            if (!Double.isFinite(p0)) {
                throw new IllegalArgumentException("initialLevel must be finite");
            }

            String paramName = bounds.getFirst().name();
            Function<Map<String, Double>, SdModel> factory = params -> {
                double k = params.getOrDefault(paramName, 0.1);
                Stock stock = new Stock(stockId, p0);
                Flow growth = new Flow("growth", null, stockId, m -> k * m.level(stockId));
                return new SdModel(List.of(stock), List.of(growth));
            };
            Function<Map<String, Double>, SdIntegrator> integ = params -> new Rk4Integrator(step);

            int rounds = body.get("coordinateRounds") instanceof Number n ? n.intValue() : 4;
            int iters = body.get("lineSearchIters") instanceof Number n ? n.intValue() : 24;
            return new CalibrationRequest(series, bounds, factory, integ, rounds, iters);
        }
    }
}
