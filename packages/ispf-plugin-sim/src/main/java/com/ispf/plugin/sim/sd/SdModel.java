package com.ispf.plugin.sim.sd;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Stock-flow diagram: named stocks, flows, optional algebraic aux, and model time (minutes).
 * Wired into {@link com.ispf.plugin.sim.engine.Replication} when the sim-model declares
 * {@code systemDynamics}; each replication builds a fresh instance via
 * {@link CompiledSystemDynamics#newModel(Map)}.
 *
 * <p>Stock levels are not clamped to {@code >= 0}; see {@link Stock}. Prefer smaller
 * integrator steps when physical non-negativity matters.
 *
 * <p>Per-run scenario parameters ({@link #params()}) are available to CEL rate/aux formulas
 * so replications and optimizers can vary SD without recompiling the blueprint.
 */
public final class SdModel {

    private final Map<String, Stock> stocks = new LinkedHashMap<>();
    private final List<Flow> flows = new ArrayList<>();
    private final Map<String, SdAux> aux = new LinkedHashMap<>();
    private final List<SdAux> auxOrder = new ArrayList<>();
    private final Map<String, Double> params;
    private double timeMinutes;

    public SdModel(List<Stock> stocks, List<Flow> flows) {
        this(stocks, flows, List.of(), Map.of());
    }

    public SdModel(List<Stock> stocks, List<Flow> flows, List<SdAux> auxiliaries) {
        this(stocks, flows, auxiliaries, Map.of());
    }

    public SdModel(List<Stock> stocks, List<Flow> flows, List<SdAux> auxiliaries, Map<String, Double> params) {
        Objects.requireNonNull(stocks, "stocks");
        Objects.requireNonNull(flows, "flows");
        Objects.requireNonNull(auxiliaries, "auxiliaries");
        for (Stock s : stocks) {
            if (this.stocks.putIfAbsent(s.id(), s) != null) {
                throw new IllegalArgumentException("duplicate stock id '" + s.id() + "'");
            }
        }
        for (SdAux a : auxiliaries) {
            if (this.stocks.containsKey(a.id())) {
                throw new IllegalArgumentException("aux id '" + a.id() + "' collides with a stock");
            }
            if (this.aux.putIfAbsent(a.id(), a) != null) {
                throw new IllegalArgumentException("duplicate aux id '" + a.id() + "'");
            }
            this.auxOrder.add(a);
        }
        for (Flow f : flows) {
            validateEndpoints(f);
            this.flows.add(f);
        }
        this.params = params == null || params.isEmpty() ? Map.of() : Map.copyOf(params);
    }

    private void validateEndpoints(Flow f) {
        if (f.sourceId() != null && !stocks.containsKey(f.sourceId())) {
            throw new IllegalArgumentException("unknown source stock '" + f.sourceId() + "' for flow '" + f.id() + "'");
        }
        if (f.targetId() != null && !stocks.containsKey(f.targetId())) {
            throw new IllegalArgumentException("unknown target stock '" + f.targetId() + "' for flow '" + f.id() + "'");
        }
    }

    public double timeMinutes() {
        return timeMinutes;
    }

    public void setTimeMinutes(double timeMinutes) {
        if (!Double.isFinite(timeMinutes)) {
            throw new IllegalArgumentException("time must be finite");
        }
        this.timeMinutes = timeMinutes;
    }

    public double level(String stockId) {
        return requireStock(stockId).level();
    }

    public void setLevel(String stockId, double level) {
        requireStock(stockId).setLevel(level);
    }

    void addLevel(String stockId, double delta) {
        requireStock(stockId).add(delta);
    }

    public boolean hasStock(String stockId) {
        return stocks.containsKey(stockId);
    }

    public boolean hasAux(String auxId) {
        return aux.containsKey(auxId);
    }

    /** Immutable per-run parameter map (scenario / optimizer overrides). */
    public Map<String, Double> params() {
        return params;
    }

    /**
     * Evaluate aux in declaration order (later aux may read earlier aux via {@link #auxValue}).
     */
    public double auxValue(String auxId) {
        SdAux a = aux.get(auxId);
        if (a == null) {
            throw new IllegalArgumentException("unknown aux '" + auxId + "'");
        }
        return a.valueAt(this);
    }

    public List<Flow> flows() {
        return List.copyOf(flows);
    }

    public List<String> auxIds() {
        List<String> ids = new ArrayList<>(auxOrder.size());
        for (SdAux a : auxOrder) {
            ids.add(a.id());
        }
        return List.copyOf(ids);
    }

    /**
     * Ordered snapshot of stock levels (insertion order). Values are plain doubles — not
     * live {@link Stock} handles — so later integration does not mutate the returned map.
     */
    public Map<String, Double> stocksSnapshot() {
        Map<String, Double> snap = new LinkedHashMap<>(stocks.size());
        for (Map.Entry<String, Stock> e : stocks.entrySet()) {
            snap.put(e.getKey(), e.getValue().level());
        }
        // unmodifiable LinkedHashMap — Map.copyOf does not preserve encounter order
        return Collections.unmodifiableMap(snap);
    }

    /** SdAux values at the current stock levels (declaration order). */
    public Map<String, Double> auxSnapshot() {
        Map<String, Double> snap = new LinkedHashMap<>(auxOrder.size());
        for (SdAux a : auxOrder) {
            snap.put(a.id(), a.valueAt(this));
        }
        return Collections.unmodifiableMap(snap);
    }

    /**
     * Net rate into a stock: inflows minus outflows (model units per minute).
     * Prefer {@link #netRatesSnapshot} / integrator steps so each flow rate is evaluated
     * once per step rather than once per stock.
     */
    public double netRate(String stockId) {
        requireStock(stockId);
        Double net = netRatesSnapshot().get(stockId);
        return net != null ? net : 0.0;
    }

    /**
     * One pass: evaluate every flow rate once and accumulate net rates per stock
     * (model units per minute).
     */
    Map<String, Double> netRatesSnapshot() {
        Map<String, Double> rates = new LinkedHashMap<>(stocks.size());
        for (String id : stocks.keySet()) {
            rates.put(id, 0.0);
        }
        for (Flow f : flows) {
            double r = f.rateAt(this);
            if (f.targetId() != null) {
                rates.merge(f.targetId(), r, Double::sum);
            }
            if (f.sourceId() != null) {
                rates.merge(f.sourceId(), -r, Double::sum);
            }
        }
        return rates;
    }

    /**
     * One forward-Euler update: evaluate every flow rate once, then apply {@code rate * dt}
     * to sources/targets. Does not advance {@link #timeMinutes()}.
     */
    void applyEulerStep(double dtMinutes) {
        if (!Double.isFinite(dtMinutes) || dtMinutes < 0.0) {
            throw new IllegalArgumentException("dtMinutes must be finite and >= 0");
        }
        if (dtMinutes == 0.0 || flows.isEmpty()) {
            return;
        }
        Map<String, Double> rates = netRatesSnapshot();
        for (Map.Entry<String, Double> e : rates.entrySet()) {
            double d = e.getValue() * dtMinutes;
            if (d != 0.0) {
                stocks.get(e.getKey()).add(d);
            }
        }
    }

    /**
     * Classical RK4 step for autonomous stock ODEs. Does not advance {@link #timeMinutes()}.
     */
    void applyRk4Step(double dtMinutes) {
        if (!Double.isFinite(dtMinutes) || dtMinutes < 0.0) {
            throw new IllegalArgumentException("dtMinutes must be finite and >= 0");
        }
        if (dtMinutes == 0.0 || flows.isEmpty()) {
            return;
        }
        Map<String, Double> y0 = stocksSnapshot();
        Map<String, Double> k1 = netRatesSnapshot();

        applyScaled(y0, k1, dtMinutes * 0.5);
        Map<String, Double> k2 = netRatesSnapshot();

        applyScaled(y0, k2, dtMinutes * 0.5);
        Map<String, Double> k3 = netRatesSnapshot();

        applyScaled(y0, k3, dtMinutes);
        Map<String, Double> k4 = netRatesSnapshot();

        for (String id : stocks.keySet()) {
            double dy = (dtMinutes / 6.0) * (
                    k1.get(id) + 2.0 * k2.get(id) + 2.0 * k3.get(id) + k4.get(id));
            stocks.get(id).setLevel(y0.get(id) + dy);
        }
    }

    /** Temporarily set levels to {@code y0 + scale * rates}, for RK4 stage evaluation. */
    private void applyScaled(Map<String, Double> y0, Map<String, Double> rates, double scale) {
        for (String id : stocks.keySet()) {
            stocks.get(id).setLevel(y0.get(id) + scale * rates.get(id));
        }
    }

    /** Sum of all stock levels (conservation checks in tests). */
    public double totalMass() {
        double sum = 0.0;
        for (Stock s : stocks.values()) {
            sum += s.level();
        }
        return sum;
    }

    private Stock requireStock(String stockId) {
        Stock s = stocks.get(stockId);
        if (s == null) {
            throw new IllegalArgumentException("unknown stock '" + stockId + "'");
        }
        return s;
    }
}
