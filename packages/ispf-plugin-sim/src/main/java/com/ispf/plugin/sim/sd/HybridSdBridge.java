package com.ispf.plugin.sim.sd;

import java.util.Map;
import java.util.Objects;

/**
 * Hybrid simulation hook: discrete-event (DES) or agent-based (ABM) layers can inject
 * instantaneous stock adjustments between Euler segments while continuous dynamics run
 * in {@link SdModel}.
 *
 * <p>Intended integration pattern (not implemented in Replication yet):
 * <ol>
 *   <li>DES schedules event at {@code simTime}.</li>
 *   <li>Integrator advances SD from current time to {@code simTime}
 *       ({@code integrateTo(simTime)} before the bridge call).</li>
 *   <li>{@link #onDesEvent} applies deltas (batch completion, manual withdrawal, etc.).</li>
 *   <li>DES calendar continues; ABM agents may call {@link #readLevel} for decisions.</li>
 * </ol>
 *
 * <p>{@link RecordingStub} requires {@code simTimeMinutes == model.timeMinutes()} and
 * validates every delta key before mutating any stock.
 */
public interface HybridSdBridge {

    /**
     * Apply a discrete adjustment at {@code simTimeMinutes}. Keys are stock ids; values are
     * level deltas (not rates). Callers must first advance the SD model to {@code simTimeMinutes}.
     */
    void onDesEvent(double simTimeMinutes, String eventKind, Map<String, Double> stockDeltas);

    /** Current level for hybrid guards or routing. */
    double readLevel(String stockId);

    /**
     * Bridge that records the last event for tests and applies stock deltas to the model.
     * Rejects time skew and unknown/non-finite deltas without partial mutation.
     */
    final class RecordingStub implements HybridSdBridge {

        private final SdModel model;
        private double lastSimTime = Double.NaN;
        private String lastEventKind;
        private Map<String, Double> lastDeltas = Map.of();

        public RecordingStub(SdModel model) {
            this.model = Objects.requireNonNull(model, "model");
        }

        @Override
        public void onDesEvent(double simTimeMinutes, String eventKind, Map<String, Double> stockDeltas) {
            Objects.requireNonNull(eventKind, "eventKind");
            Objects.requireNonNull(stockDeltas, "stockDeltas");
            if (!Double.isFinite(simTimeMinutes)) {
                throw new IllegalArgumentException("simTimeMinutes must be finite");
            }
            if (Double.compare(simTimeMinutes, model.timeMinutes()) != 0) {
                throw new IllegalStateException(
                        "simTimeMinutes (" + simTimeMinutes + ") must equal model.timeMinutes() ("
                                + model.timeMinutes() + "); call integrateTo(simTime) first");
            }
            for (Map.Entry<String, Double> e : stockDeltas.entrySet()) {
                String stockId = e.getKey();
                if (stockId == null || !model.hasStock(stockId)) {
                    throw new IllegalArgumentException("unknown stock '" + stockId + "' in DES deltas");
                }
                Double delta = e.getValue();
                if (delta == null || !Double.isFinite(delta)) {
                    throw new IllegalArgumentException("non-finite delta for stock '" + stockId + "'");
                }
            }
            Map<String, Double> accepted = Map.copyOf(stockDeltas);
            for (Map.Entry<String, Double> e : accepted.entrySet()) {
                model.addLevel(e.getKey(), e.getValue());
            }
            this.lastSimTime = simTimeMinutes;
            this.lastEventKind = eventKind;
            this.lastDeltas = accepted;
        }

        @Override
        public double readLevel(String stockId) {
            return model.level(stockId);
        }

        public double lastSimTime() {
            return lastSimTime;
        }

        public String lastEventKind() {
            return lastEventKind;
        }

        public Map<String, Double> lastDeltas() {
            return lastDeltas;
        }
    }
}
