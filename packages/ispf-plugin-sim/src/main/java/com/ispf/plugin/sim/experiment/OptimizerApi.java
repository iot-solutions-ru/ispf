package com.ispf.plugin.sim.experiment;

import com.ispf.expression.ExpressionEngine;
import com.ispf.plugin.sim.engine.CompiledSimModel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Simulation-based optimization over experiment designs.
 *
 * <p>Shipped methods:</p>
 * <ul>
 *   <li>{@code GRID} — discrete Cartesian enumeration of integer/double factor levels</li>
 *   <li>{@code GA} — simple real-coded genetic algorithm for continuous bounds (shipped metaheuristic)</li>
 *   <li>{@code CMA_ES} — basic diagonal CMA-ES (lab-quality; not a claim of Hansen full CMA-ES perfection)</li>
 * </ul>
 *
 * <p>Objective is either a KPI mean ({@code primaryKpi} + {@code sense}) or a CEL expression over
 * {@code context.kpi["name"]} and {@code context.params["name"]}.</p>
 */
public final class OptimizerApi {

    public static final int MAX_GRID_CELLS = 2_000;
    public static final int MAX_EVALUATIONS = 500;
    public static final int MAX_POPULATION_SIZE = 200;
    public static final int DEFAULT_REPLICATIONS = 5;

    /** Test-only override; {@code <= 0} uses {@link #MAX_EVALUATIONS}. Not a product API. */
    private static int evaluationCapOverride = 0;

    private OptimizerApi() {
    }

    /** Test-only: {@code <= 0} clears the override. Not a product API. */
    public static void setEvaluationCapOverrideForTests(int capOrZeroToClear) {
        evaluationCapOverride = capOrZeroToClear;
    }

    static int evaluationCap() {
        return evaluationCapOverride > 0 ? evaluationCapOverride : MAX_EVALUATIONS;
    }

    public static OptimizationResult optimize(
            CompiledSimModel model,
            OptimizationRequest request,
            AtomicBoolean cancel
    ) {
        return optimize(model, request, cancel, new ExperimentRunner(model));
    }

    public static OptimizationResult optimize(CompiledSimModel model, OptimizationRequest request,
                                               AtomicBoolean cancel, ExperimentRunner runner) {
        if (model == null) {
            throw new IllegalArgumentException("compiled model required");
        }
        if (request == null) {
            throw new IllegalArgumentException("optimization request required");
        }
        AtomicBoolean effectiveCancel = cancel != null ? cancel : new AtomicBoolean(false);
        ExpressionEngine engine = model.expressionEngine();
        Objective objective = Objective.from(request, engine);

        return switch (request.method()) {
            case GRID -> runGrid(runner, request, objective, effectiveCancel);
            case GA -> runGenetic(runner, request, objective, effectiveCancel);
            case CMA_ES -> runCmaEs(runner, request, objective, effectiveCancel);
        };
    }

    private static OptimizationResult runGrid(
            ExperimentRunner runner,
            OptimizationRequest request,
            Objective objective,
            AtomicBoolean cancel
    ) {
        List<ExperimentFactor> factors = request.factors();
        if (factors == null || factors.isEmpty()) {
            throw new IllegalArgumentException("GRID optimizer requires factors with levels");
        }
        List<Map<String, Double>> cells = cartesian(factors);
        List<CandidateEval> evaluated = new ArrayList<>();
        int evals = 0;
        int cap = evaluationCap();
        boolean truncated = false;
        for (Map<String, Double> cell : cells) {
            if (cancel.get()) {
                break;
            }
            if (evals >= cap) {
                truncated = true;
                break;
            }
            CandidateEval ev = evaluateCandidate(runner, request, objective, cell, cancel);
            if (ev != null) {
                evaluated.add(ev);
                evals++;
            }
        }
        return OptimizationResult.fromEvaluations("GRID", request, evaluated, cancel.get(), truncated, cap);
    }

    private static OptimizationResult runGenetic(
            ExperimentRunner runner,
            OptimizationRequest request,
            Objective objective,
            AtomicBoolean cancel
    ) {
        List<ContinuousBound> bounds = request.continuousBounds();
        if (bounds == null || bounds.isEmpty()) {
            throw new IllegalArgumentException("GA optimizer requires continuousBounds");
        }
        int pop = Math.max(4, Math.min(MAX_POPULATION_SIZE, request.populationSize()));
        int gens = Math.max(1, request.generations());
        double mutationRate = request.mutationRate() > 0 ? request.mutationRate() : 0.15;
        long rngSeed = request.searchSeed() != 0 ? request.searchSeed() : request.experimentSpec().baseSeed();
        java.util.Random rng = new java.util.Random(rngSeed);

        List<double[]> population = new ArrayList<>(pop);
        for (int i = 0; i < pop; i++) {
            population.add(randomPoint(bounds, rng));
        }

        List<CandidateEval> history = new ArrayList<>();
        CandidateEval best = null;
        int evals = 0;
        int cap = evaluationCap();
        boolean truncated = false;

        for (int gen = 0; gen < gens && !cancel.get(); gen++) {
            // Cap mid-search (remaining gens/individuals skipped) → TRUNCATED.
            // Finishing the planned search exactly on the evaluation cap is COMPLETED.
            if (evals >= cap) {
                truncated = true;
                break;
            }
            List<Scored> scored = new ArrayList<>();
            for (double[] genes : population) {
                if (cancel.get()) {
                    break;
                }
                if (evals >= cap) {
                    truncated = true;
                    break;
                }
                Map<String, Double> params = genesToParams(bounds, genes);
                CandidateEval ev = evaluateCandidate(runner, request, objective, params, cancel);
                if (ev == null) {
                    continue;
                }
                history.add(ev);
                scored.add(new Scored(genes, ev));
                evals++;
                if (best == null || isBetter(ev.objectiveValue(), best.objectiveValue(), objective.minimize())) {
                    best = ev;
                }
            }
            if (scored.isEmpty() || cancel.get() || truncated) {
                break;
            }
            scored.sort(Comparator.comparingDouble(s -> objective.minimize()
                    ? s.eval().objectiveValue()
                    : -s.eval().objectiveValue()));
            List<double[]> next = new ArrayList<>(pop);
            int elite = Math.max(1, pop / 4);
            for (int i = 0; i < elite && i < scored.size(); i++) {
                next.add(scored.get(i).genes().clone());
            }
            while (next.size() < pop) {
                double[] p1 = scored.get(rng.nextInt(Math.min(elite * 2, scored.size()))).genes();
                double[] p2 = scored.get(rng.nextInt(Math.min(elite * 2, scored.size()))).genes();
                double[] child = crossover(p1, p2, rng);
                mutate(child, bounds, mutationRate, rng);
                next.add(child);
            }
            population = next;
        }
        return OptimizationResult.fromEvaluations("GA", request, history, cancel.get(), truncated, cap);
    }

    private static OptimizationResult runCmaEs(
            ExperimentRunner runner,
            OptimizationRequest request,
            Objective objective,
            AtomicBoolean cancel
    ) {
        List<ContinuousBound> bounds = request.continuousBounds();
        if (bounds == null || bounds.isEmpty()) {
            throw new IllegalArgumentException("CMA_ES optimizer requires continuousBounds");
        }
        int dim = bounds.size();
        int requestedLambda = request.populationSize() > 0
                ? request.populationSize()
                : 4 + (int) Math.floor(3 * Math.log(dim));
        int lambda = Math.max(4, Math.min(MAX_POPULATION_SIZE, requestedLambda));
        int mu = Math.max(1, lambda / 2);
        int gens = Math.max(1, request.generations());
        long rngSeed = request.searchSeed() != 0 ? request.searchSeed() : request.experimentSpec().baseSeed();
        java.util.Random rng = new java.util.Random(rngSeed);

        double[] mean = new double[dim];
        double[] sigma = new double[dim];
        for (int d = 0; d < dim; d++) {
            ContinuousBound b = bounds.get(d);
            mean[d] = 0.5 * (b.min() + b.max());
            sigma[d] = Math.max(1e-9, 0.3 * (b.max() - b.min()));
        }

        List<CandidateEval> history = new ArrayList<>();
        int evals = 0;
        int cap = evaluationCap();
        boolean truncated = false;
        for (int gen = 0; gen < gens && !cancel.get(); gen++) {
            // Cap mid-search (remaining gens/individuals skipped) → TRUNCATED.
            // Finishing the planned search exactly on the evaluation cap is COMPLETED.
            if (evals >= cap) {
                truncated = true;
                break;
            }
            List<Scored> scored = new ArrayList<>(lambda);
            for (int i = 0; i < lambda && !cancel.get(); i++) {
                if (evals >= cap) {
                    truncated = true;
                    break;
                }
                double[] x = new double[dim];
                for (int d = 0; d < dim; d++) {
                    x[d] = clamp(mean[d] + sigma[d] * rng.nextGaussian(), bounds.get(d));
                }
                Map<String, Double> params = genesToParams(bounds, x);
                CandidateEval ev = evaluateCandidate(runner, request, objective, params, cancel);
                if (ev == null) {
                    continue;
                }
                history.add(ev);
                scored.add(new Scored(x, ev));
                evals++;
            }
            if (scored.isEmpty() || truncated) {
                break;
            }
            scored.sort(Comparator.comparingDouble(s -> objective.minimize()
                    ? s.eval().objectiveValue()
                    : -s.eval().objectiveValue()));
            double[] newMean = new double[dim];
            double weightSum = 0;
            for (int i = 0; i < mu && i < scored.size(); i++) {
                double w = Math.log(mu + 0.5) - Math.log(i + 1);
                weightSum += w;
                double[] g = scored.get(i).genes();
                for (int d = 0; d < dim; d++) {
                    newMean[d] += w * g[d];
                }
            }
            for (int d = 0; d < dim; d++) {
                newMean[d] /= weightSum;
            }
            for (int d = 0; d < dim; d++) {
                double var = 0;
                for (int i = 0; i < mu && i < scored.size(); i++) {
                    double w = (Math.log(mu + 0.5) - Math.log(i + 1)) / weightSum;
                    double diff = scored.get(i).genes()[d] - newMean[d];
                    var += w * diff * diff;
                }
                sigma[d] = Math.max(1e-9, Math.sqrt(Math.max(var, 1e-18)));
                // Keep step size from exploding outside bounds span.
                double span = bounds.get(d).max() - bounds.get(d).min();
                sigma[d] = Math.min(sigma[d], Math.max(1e-9, 0.5 * span));
                mean[d] = clamp(newMean[d], bounds.get(d));
            }
        }
        return OptimizationResult.fromEvaluations("CMA_ES", request, history, cancel.get(), truncated, cap);
    }

    private static CandidateEval evaluateCandidate(
            ExperimentRunner runner,
            OptimizationRequest request,
            Objective objective,
            Map<String, Double> params,
            AtomicBoolean cancel
    ) {
        if (cancel.get()) {
            return null;
        }
        ExperimentSpec cellSpec = request.experimentSpec();
        MonteCarloResult mc = runner.runMonteCarlo(cellSpec, params, cancel);
        if (cancel.get() && mc.replicationsRun() == 0) {
            return null;
        }
        double value = objective.evaluate(params, mc);
        return new CandidateEval(Map.copyOf(params), value, mc);
    }

    /**
     * Rejects GRID factor lists whose Cartesian product exceeds {@link #MAX_GRID_CELLS}.
     * Used at enqueue validation and again before allocating cells in {@link #cartesian}.
     */
    public static void validateGridCellCount(List<ExperimentFactor> factors) {
        if (factors == null || factors.isEmpty()) {
            throw new IllegalArgumentException("GRID optimizer requires factors with levels");
        }
        long product = 1L;
        for (ExperimentFactor factor : factors) {
            int levels = factor.levels().size();
            if (levels < 1) {
                throw new IllegalArgumentException(
                        "GRID factor " + factor.parameterName() + " requires at least one level");
            }
            if (product > (long) MAX_GRID_CELLS / levels) {
                throw new IllegalArgumentException(
                        "GRID cell count exceeds cap " + MAX_GRID_CELLS);
            }
            product *= levels;
        }
        if (product > MAX_GRID_CELLS) {
            throw new IllegalArgumentException(
                    "GRID cell count " + product + " exceeds cap " + MAX_GRID_CELLS);
        }
    }

    private static List<Map<String, Double>> cartesian(List<ExperimentFactor> factors) {
        validateGridCellCount(factors);
        long product = 1L;
        for (ExperimentFactor factor : factors) {
            product *= factor.levels().size();
        }
        List<Map<String, Double>> out = new ArrayList<>((int) product);
        out.add(new LinkedHashMap<>());
        for (ExperimentFactor factor : factors) {
            List<Map<String, Double>> next = new ArrayList<>(out.size() * factor.levels().size());
            for (Map<String, Double> prefix : out) {
                for (double level : factor.levels()) {
                    Map<String, Double> cell = new LinkedHashMap<>(prefix);
                    cell.put(factor.parameterName(), level);
                    next.add(cell);
                }
            }
            out = next;
        }
        return out;
    }

    private static double[] randomPoint(List<ContinuousBound> bounds, java.util.Random rng) {
        double[] x = new double[bounds.size()];
        for (int i = 0; i < bounds.size(); i++) {
            ContinuousBound b = bounds.get(i);
            x[i] = b.min() + rng.nextDouble() * (b.max() - b.min());
        }
        return x;
    }

    private static Map<String, Double> genesToParams(List<ContinuousBound> bounds, double[] genes) {
        Map<String, Double> params = new LinkedHashMap<>();
        for (int i = 0; i < bounds.size(); i++) {
            params.put(bounds.get(i).parameterName(), genes[i]);
        }
        return params;
    }

    private static double[] crossover(double[] a, double[] b, java.util.Random rng) {
        double[] child = new double[a.length];
        for (int i = 0; i < a.length; i++) {
            child[i] = rng.nextBoolean() ? a[i] : b[i];
        }
        return child;
    }

    private static void mutate(double[] genes, List<ContinuousBound> bounds, double rate, java.util.Random rng) {
        for (int i = 0; i < genes.length; i++) {
            if (rng.nextDouble() < rate) {
                ContinuousBound b = bounds.get(i);
                double span = b.max() - b.min();
                genes[i] = clamp(genes[i] + rng.nextGaussian() * 0.1 * span, b);
            }
        }
    }

    private static double clamp(double v, ContinuousBound b) {
        return Math.min(b.max(), Math.max(b.min(), v));
    }

    private static boolean isBetter(double candidate, double incumbent, boolean minimize) {
        if (Double.isNaN(incumbent)) {
            return !Double.isNaN(candidate);
        }
        if (Double.isNaN(candidate)) {
            return false;
        }
        return minimize ? candidate < incumbent : candidate > incumbent;
    }

    public enum Method {
        GRID,
        GA,
        CMA_ES;

        static Method parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return GRID;
            }
            String n = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_');
            if ("GENETIC".equals(n) || "GENETIC_ALGORITHM".equals(n)) {
                return GA;
            }
            if ("CMAES".equals(n) || "CMA".equals(n)) {
                return CMA_ES;
            }
            return Method.valueOf(n);
        }
    }

    public enum Sense {
        MINIMIZE,
        MAXIMIZE;

        static Sense parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return MINIMIZE;
            }
            return Sense.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        }
    }

    public record ContinuousBound(String parameterName, double min, double max) {
        public ContinuousBound {
            if (parameterName == null || parameterName.isBlank()) {
                throw new IllegalArgumentException("parameterName required");
            }
            if (!(max > min)) {
                throw new IllegalArgumentException("max must be > min for " + parameterName);
            }
        }
    }

    public record OptimizationRequest(
            Method method,
            Sense sense,
            String primaryKpi,
            String celObjective,
            ExperimentSpec experimentSpec,
            List<ExperimentFactor> factors,
            List<ContinuousBound> continuousBounds,
            int populationSize,
            int generations,
            double mutationRate,
            long searchSeed
    ) {
        @SuppressWarnings("unchecked")
        public static OptimizationRequest fromMap(Map<String, Object> raw) {
            Method method = Method.parse(stringVal(raw.get("method")));
            Sense sense = Sense.parse(stringVal(raw.get("sense")));
            String primaryKpi = stringVal(raw.get("primaryKpi"));
            if (primaryKpi == null || primaryKpi.isBlank()) {
                primaryKpi = "sojourn.mean";
            }
            String cel = stringVal(raw.get("celObjective"));
            if (cel == null) {
                cel = stringVal(raw.get("objectiveCel"));
            }

            int reps = intVal(raw.get("replicationsPerCandidate"), DEFAULT_REPLICATIONS);
            reps = Math.max(1, Math.min(reps, 200));
            long baseSeed = longVal(raw.get("baseSeed"), System.currentTimeMillis());
            boolean useParallel = boolVal(raw.get("useParallel"), false);
            List<String> kpiNames = new ArrayList<>();
            if (raw.get("kpiNames") instanceof List<?> names) {
                for (Object name : names) {
                    kpiNames.add(String.valueOf(name));
                }
            }
            // Empty kpiNames means "all KPIs" (ExperimentRunner). Only when the caller
            // supplies an explicit list, ensure primaryKpi is included so CEL/KPI objectives
            // and FIXED-stop Monte Carlo still see it — without dropping the others.
            if (!kpiNames.isEmpty() && !kpiNames.contains(primaryKpi)) {
                kpiNames.add(primaryKpi);
            }
            Map<String, Double> baseParams = doubleMap(raw.get("baseParams"));
            ExperimentSpec spec = ExperimentSpec.builder()
                    .baseParams(baseParams)
                    .baseSeed(baseSeed)
                    .seedPolicy(SeedPolicy.INDEPENDENT)
                    .stopRule(StopRule.FIXED)
                    .minReplications(reps)
                    .maxReplications(reps)
                    .primaryKpi(primaryKpi)
                    .kpiNames(kpiNames)
                    .useParallel(useParallel)
                    .build();

            List<ExperimentFactor> factors = new ArrayList<>();
            if (raw.get("factors") instanceof List<?> fl) {
                for (Object fo : fl) {
                    if (fo instanceof Map<?, ?> fm) {
                        String pname = stringVal(fm.get("parameterName"));
                        if (pname == null) {
                            pname = stringVal(fm.get("name"));
                        }
                        Object levels = fm.get("levels");
                        if (pname != null && levels instanceof List<?> lv) {
                            List<Double> parsedLevels = new ArrayList<>();
                            for (Object v : lv) {
                                if (!(v instanceof Number n)) {
                                    throw new IllegalArgumentException(
                                            "GRID factor levels must be numbers for " + pname);
                                }
                                parsedLevels.add(n.doubleValue());
                            }
                            factors.add(new ExperimentFactor(pname, parsedLevels));
                        }
                    }
                }
            }

            List<ContinuousBound> bounds = new ArrayList<>();
            if (raw.get("continuousBounds") instanceof List<?> bl) {
                for (Object bo : bl) {
                    if (bo instanceof Map<?, ?> bm) {
                        String pname = stringVal(bm.get("parameterName"));
                        if (pname == null) {
                            pname = stringVal(bm.get("name"));
                        }
                        Object minObj = bm.get("min");
                        Object maxObj = bm.get("max");
                        if (!(minObj instanceof Number minNum) || !(maxObj instanceof Number maxNum)) {
                            throw new IllegalArgumentException(
                                    "continuousBounds require numeric min and max"
                                            + (pname != null ? " for " + pname : ""));
                        }
                        bounds.add(new ContinuousBound(pname, minNum.doubleValue(), maxNum.doubleValue()));
                    }
                }
            }

            int populationSize = Math.max(0, Math.min(MAX_POPULATION_SIZE, intVal(raw.get("populationSize"), 12)));
            return new OptimizationRequest(
                    method,
                    sense,
                    primaryKpi,
                    cel,
                    spec,
                    factors,
                    bounds,
                    populationSize,
                    intVal(raw.get("generations"), 8),
                    doubleVal(raw.get("mutationRate"), 0.15),
                    longVal(raw.get("searchSeed"), baseSeed)
            );
        }
    }

    public record CandidateEval(Map<String, Double> params, double objectiveValue, MonteCarloResult monteCarlo) {
    }

    public record OptimizationResult(
            String status,
            String method,
            boolean minimize,
            String primaryKpi,
            String celObjective,
            Map<String, Double> bestParams,
            double bestObjective,
            int evaluations,
            boolean cancelled,
            boolean truncated,
            List<Map<String, Object>> topCandidates,
            String note
    ) {
        static OptimizationResult fromEvaluations(
                String method,
                OptimizationRequest request,
                List<CandidateEval> evaluated,
                boolean cancelled,
                boolean truncated
        ) {
            return fromEvaluations(method, request, evaluated, cancelled, truncated, evaluationCap());
        }

        static OptimizationResult fromEvaluations(
                String method,
                OptimizationRequest request,
                List<CandidateEval> evaluated,
                boolean cancelled,
                boolean truncated,
                int evaluationCap
        ) {
            boolean minimize = request.sense() == Sense.MINIMIZE;
            List<CandidateEval> sorted = new ArrayList<>(evaluated);
            sorted.sort(Comparator.comparingDouble(e -> minimize ? e.objectiveValue() : -e.objectiveValue()));
            CandidateEval best = sorted.isEmpty() ? null : sorted.getFirst();
            List<Map<String, Object>> top = new ArrayList<>();
            for (int i = 0; i < Math.min(10, sorted.size()); i++) {
                CandidateEval e = sorted.get(i);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("params", e.params());
                row.put("objective", e.objectiveValue());
                row.put("replicationsRun", e.monteCarlo().replicationsRun());
                row.put("kpiEstimates", e.monteCarlo().kpiEstimates().stream().map(k -> Map.of(
                        "name", k.name(),
                        "mean", k.mean(),
                        "halfWidth95", k.halfWidth95(),
                        "n", k.n()
                )).toList());
                top.add(row);
            }
            String note = switch (method) {
                case "GA" -> "Shipped metaheuristic: real-coded genetic algorithm (not CMA-ES).";
                case "CMA_ES" -> "Basic diagonal CMA-ES for continuous params — lab-quality, not Hansen full CMA-ES.";
                default -> "Discrete/grid enumeration of factor levels.";
            };
            if (truncated && !cancelled) {
                note = note + " Search stopped at evaluation cap (" + evaluationCap
                        + "); result is partial, not a full search.";
            }
            String status = cancelled ? "CANCELLED" : (truncated ? "TRUNCATED" : "COMPLETED");
            return new OptimizationResult(
                    status,
                    method,
                    minimize,
                    request.primaryKpi(),
                    request.celObjective(),
                    best != null ? best.params() : Map.of(),
                    best != null ? best.objectiveValue() : Double.NaN,
                    evaluated.size(),
                    cancelled,
                    truncated && !cancelled,
                    top,
                    note
            );
        }

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", status);
            out.put("method", method);
            out.put("minimize", minimize);
            out.put("primaryKpi", primaryKpi);
            if (celObjective != null && !celObjective.isBlank()) {
                out.put("celObjective", celObjective);
            }
            out.put("bestParams", bestParams);
            out.put("bestObjective", bestObjective);
            out.put("evaluations", evaluations);
            out.put("cancelled", cancelled);
            out.put("truncated", truncated);
            out.put("topCandidates", topCandidates);
            out.put("note", note);
            return out;
        }
    }

    private record Scored(double[] genes, CandidateEval eval) {
    }

    private static final class Objective {
        private final boolean minimize;
        private final String primaryKpi;
        private final String cel;
        private final ExpressionEngine engine;

        private Objective(boolean minimize, String primaryKpi, String cel, ExpressionEngine engine) {
            this.minimize = minimize;
            this.primaryKpi = primaryKpi;
            this.cel = cel;
            this.engine = engine;
        }

        static Objective from(OptimizationRequest request, ExpressionEngine engine) {
            return new Objective(
                    request.sense() == Sense.MINIMIZE,
                    request.primaryKpi(),
                    request.celObjective(),
                    engine
            );
        }

        boolean minimize() {
            return minimize;
        }

        double evaluate(Map<String, Double> params, MonteCarloResult mc) {
            if (cel != null && !cel.isBlank()) {
                Map<String, Object> kpiMeans = new LinkedHashMap<>();
                for (KpiEstimate e : mc.kpiEstimates()) {
                    kpiMeans.put(e.name(), e.mean());
                }
                Map<String, Object> ctx = new LinkedHashMap<>();
                ctx.put("kpi", kpiMeans);
                ctx.put("params", new LinkedHashMap<>(params));
                Object out = engine.evaluate(cel, null, ctx);
                if (out instanceof Number n) {
                    return n.doubleValue();
                }
                if (out instanceof Boolean b) {
                    return b ? 1.0 : 0.0;
                }
                throw new IllegalArgumentException("CEL objective must return a number, got: " + out);
            }
            for (KpiEstimate e : mc.kpiEstimates()) {
                if (primaryKpi.equals(e.name())) {
                    return e.mean();
                }
            }
            return Double.NaN;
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

    private static double doubleVal(Object o, double def) {
        return o instanceof Number n ? n.doubleValue() : def;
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
