package com.ispf.plugin.sim.sd;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.ToDoubleFunction;

/**
 * Immutable SD blueprint compiled from {@code systemDynamics} in sim-model-v1.
 * Each replication calls {@link #newModel(Map)} / {@link #newIntegrator()} for fresh state
 * with that run's effective parameters.
 */
public final class CompiledSystemDynamics {

    public enum IntegratorKind {
        EULER,
        RK4,
        ADAPTIVE_RK4
    }

    private final List<StockSeed> stocks;
    private final List<FlowSeed> flows;
    private final List<AuxSeed> aux;
    private final double stepMinutes;
    private final IntegratorKind integratorKind;
    /** Stock id → level delta applied via {@link HybridSdBridge} when an entity reaches Sink. */
    private final Map<String, Double> onSinkDeltas;
    /**
     * Stock id → level delta applied via {@link HybridSdBridge} on each ABM/statechart
     * transition ({@code eventKind = "stateTransition"}).
     */
    private final Map<String, Double> onStateTransitionDeltas;
    /** Document default parameters merged by {@link #newModel()} / {@link #newModel(Map)}. */
    private final Map<String, Double> defaultParams;
    private final double adaptiveRelTol;
    private final double adaptiveAbsTol;
    private final double adaptiveMinStepMinutes;

    public CompiledSystemDynamics(
            List<StockSeed> stocks,
            List<FlowSeed> flows,
            List<AuxSeed> aux,
            double stepMinutes,
            IntegratorKind integratorKind,
            Map<String, Double> onSinkDeltas
    ) {
        this(stocks, flows, aux, stepMinutes, integratorKind, onSinkDeltas, Map.of(), Map.of());
    }

    public CompiledSystemDynamics(
            List<StockSeed> stocks,
            List<FlowSeed> flows,
            List<AuxSeed> aux,
            double stepMinutes,
            IntegratorKind integratorKind,
            Map<String, Double> onSinkDeltas,
            Map<String, Double> defaultParams
    ) {
        this(stocks, flows, aux, stepMinutes, integratorKind, onSinkDeltas, Map.of(), defaultParams);
    }

    public CompiledSystemDynamics(
            List<StockSeed> stocks,
            List<FlowSeed> flows,
            List<AuxSeed> aux,
            double stepMinutes,
            IntegratorKind integratorKind,
            Map<String, Double> onSinkDeltas,
            Map<String, Double> onStateTransitionDeltas,
            Map<String, Double> defaultParams
    ) {
        this(
                stocks,
                flows,
                aux,
                stepMinutes,
                integratorKind,
                onSinkDeltas,
                onStateTransitionDeltas,
                defaultParams,
                1e-6,
                1e-9,
                Double.NaN
        );
    }

    public CompiledSystemDynamics(
            List<StockSeed> stocks,
            List<FlowSeed> flows,
            List<AuxSeed> aux,
            double stepMinutes,
            IntegratorKind integratorKind,
            Map<String, Double> onSinkDeltas,
            Map<String, Double> onStateTransitionDeltas,
            Map<String, Double> defaultParams,
            double adaptiveRelTol,
            double adaptiveAbsTol,
            double adaptiveMinStepMinutes
    ) {
        this.stocks = List.copyOf(Objects.requireNonNull(stocks, "stocks"));
        this.flows = List.copyOf(Objects.requireNonNull(flows, "flows"));
        this.aux = aux == null ? List.of() : List.copyOf(aux);
        if (!(stepMinutes > 0.0) || !Double.isFinite(stepMinutes)) {
            throw new IllegalArgumentException("stepMinutes must be positive and finite");
        }
        this.stepMinutes = stepMinutes;
        this.integratorKind = Objects.requireNonNull(integratorKind, "integratorKind");
        this.onSinkDeltas = onSinkDeltas == null || onSinkDeltas.isEmpty()
                ? Map.of()
                : Map.copyOf(onSinkDeltas);
        this.onStateTransitionDeltas = onStateTransitionDeltas == null || onStateTransitionDeltas.isEmpty()
                ? Map.of()
                : Map.copyOf(onStateTransitionDeltas);
        this.defaultParams = defaultParams == null || defaultParams.isEmpty()
                ? Map.of()
                : Map.copyOf(defaultParams);
        this.adaptiveRelTol = Double.isFinite(adaptiveRelTol) && adaptiveRelTol > 0.0 ? adaptiveRelTol : 1e-6;
        this.adaptiveAbsTol = Double.isFinite(adaptiveAbsTol) && adaptiveAbsTol >= 0.0 ? adaptiveAbsTol : 1e-9;
        this.adaptiveMinStepMinutes = Double.isFinite(adaptiveMinStepMinutes) && adaptiveMinStepMinutes > 0.0
                ? adaptiveMinStepMinutes
                : stepMinutes / 1024.0;
    }

    public double stepMinutes() {
        return stepMinutes;
    }

    public IntegratorKind integratorKind() {
        return integratorKind;
    }

    public Map<String, Double> onSinkDeltas() {
        return onSinkDeltas;
    }

    public Map<String, Double> onStateTransitionDeltas() {
        return onStateTransitionDeltas;
    }

    public boolean hasOnSinkCoupling() {
        return !onSinkDeltas.isEmpty();
    }

    public boolean hasOnStateTransitionCoupling() {
        return !onStateTransitionDeltas.isEmpty();
    }

    /** Fresh mutable stock-flow model for one replication using compiled default params. */
    public SdModel newModel() {
        return newModel(Map.of());
    }

    /**
     * Fresh mutable stock-flow model for one replication.
     *
     * @param params scenario / {@code run(..., params, ...)} overrides merged over compiled
     *               {@link #defaultParams()}; CEL formulas read the result via {@link SdModel#params()}
     */
    public SdModel newModel(Map<String, Double> params) {
        Map<String, Double> effective = new LinkedHashMap<>(defaultParams);
        if (params != null && !params.isEmpty()) {
            effective.putAll(params);
        }
        List<Stock> stockList = new ArrayList<>(stocks.size());
        for (StockSeed s : stocks) {
            stockList.add(new Stock(s.id(), s.initial()));
        }
        List<SdAux> auxList = new ArrayList<>(aux.size());
        for (AuxSeed a : aux) {
            auxList.add(new SdAux(a.id(), a.formula()));
        }
        List<Flow> flowList = new ArrayList<>(flows.size());
        for (FlowSeed f : flows) {
            flowList.add(new Flow(f.id(), f.sourceId(), f.targetId(), f.rate()));
        }
        return new SdModel(stockList, flowList, auxList, effective);
    }

    public Map<String, Double> defaultParams() {
        return defaultParams;
    }

    public SdIntegrator newIntegrator() {
        return switch (integratorKind) {
            case EULER -> new EulerIntegrator(stepMinutes);
            case RK4 -> new Rk4Integrator(stepMinutes);
            case ADAPTIVE_RK4 -> new AdaptiveRk4Integrator(
                    stepMinutes, adaptiveMinStepMinutes, adaptiveRelTol, adaptiveAbsTol);
        };
    }

    public static IntegratorKind parseIntegrator(Object raw) {
        if (raw == null) {
            return IntegratorKind.EULER;
        }
        String s = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        return switch (s) {
            case "euler" -> IntegratorKind.EULER;
            case "rk4", "runge-kutta", "runge_kutta" -> IntegratorKind.RK4;
            case "adaptive-rk4", "adaptive_rk4", "adaptive", "rk4-adaptive", "rk4_adaptive" ->
                    IntegratorKind.ADAPTIVE_RK4;
            default -> throw new IllegalArgumentException(
                    "unknown systemDynamics.integrator '" + raw + "' (use euler|rk4|adaptive-rk4)");
        };
    }

    public record StockSeed(String id, double initial) {}

    public record FlowSeed(
            String id,
            String sourceId,
            String targetId,
            ToDoubleFunction<SdModel> rate
    ) {}

    public record AuxSeed(String id, ToDoubleFunction<SdModel> formula) {}

    /** Build stock-delta map from a JSON object (stockId → number). */
    public static Map<String, Double> parseDeltas(Object raw) {
        return parseDeltas(raw, "systemDynamics.desCoupling deltas");
    }

    public static Map<String, Double> parseDeltas(Object raw, String label) {
        if (!(raw instanceof Map<?, ?> m) || m.isEmpty()) {
            return Map.of();
        }
        Map<String, Double> out = new LinkedHashMap<>();
        for (var e : m.entrySet()) {
            if (!(e.getValue() instanceof Number n)) {
                throw new IllegalArgumentException(label + " values must be numbers");
            }
            out.put(String.valueOf(e.getKey()), n.doubleValue());
        }
        return out;
    }
}
