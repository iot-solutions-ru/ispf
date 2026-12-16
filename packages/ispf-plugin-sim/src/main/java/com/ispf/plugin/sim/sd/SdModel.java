package com.ispf.plugin.sim.sd;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Stock-flow diagram: named stocks, flows, and model time (minutes). Library API only —
 * not wired into {@link com.ispf.plugin.sim.engine.Replication} in this foundation slice.
 *
 * <p>Stock levels are not clamped to {@code >= 0}; see {@link Stock}. Prefer smaller Euler
 * steps when physical non-negativity matters.
 */
public final class SdModel {

    private final Map<String, Stock> stocks = new LinkedHashMap<>();
    private final List<Flow> flows = new ArrayList<>();
    private double timeMinutes;

    public SdModel(List<Stock> stocks, List<Flow> flows) {
        Objects.requireNonNull(stocks, "stocks");
        Objects.requireNonNull(flows, "flows");
        for (Stock s : stocks) {
            if (this.stocks.putIfAbsent(s.id(), s) != null) {
                throw new IllegalArgumentException("duplicate stock id '" + s.id() + "'");
            }
        }
        for (Flow f : flows) {
            validateEndpoints(f);
            this.flows.add(f);
        }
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

    public List<Flow> flows() {
        return List.copyOf(flows);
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

    /**
     * Net rate into a stock: inflows minus outflows (model units per minute).
     * Prefer {@link #applyEulerStep} inside the integrator so each flow rate is evaluated
     * once per step rather than once per stock.
     */
    public double netRate(String stockId) {
        requireStock(stockId);
        double net = 0.0;
        for (Flow f : flows) {
            double r = f.rateAt(this);
            if (stockId.equals(f.targetId())) {
                net += r;
            }
            if (stockId.equals(f.sourceId())) {
                net -= r;
            }
        }
        return net;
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
        Map<String, Double> deltas = new LinkedHashMap<>(stocks.size());
        for (String id : stocks.keySet()) {
            deltas.put(id, 0.0);
        }
        for (Flow f : flows) {
            double contrib = f.rateAt(this) * dtMinutes;
            if (f.targetId() != null) {
                deltas.merge(f.targetId(), contrib, Double::sum);
            }
            if (f.sourceId() != null) {
                deltas.merge(f.sourceId(), -contrib, Double::sum);
            }
        }
        for (Map.Entry<String, Double> e : deltas.entrySet()) {
            double d = e.getValue();
            if (d != 0.0) {
                stocks.get(e.getKey()).add(d);
            }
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
