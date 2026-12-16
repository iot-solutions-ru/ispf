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
 *   <li>Integrator advances SD from current time to {@code simTime}.</li>
 *   <li>{@link #onDesEvent} applies deltas (batch completion, manual withdrawal, etc.).</li>
 *   <li>DES calendar continues; ABM agents may call {@link #readLevel} for decisions.</li>
 * </ol>
 */
public interface HybridSdBridge {

    /**
     * Apply a discrete adjustment at {@code simTimeMinutes}. Keys are stock ids; values are
     * level deltas (not rates).
     */
    void onDesEvent(double simTimeMinutes, String eventKind, Map<String, Double> stockDeltas);

    /** Current level for hybrid guards or routing. */
    double readLevel(String stockId);

    /**
     * No-op bridge that still records the last event for tests; stock deltas apply to the model.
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
            this.lastSimTime = simTimeMinutes;
            this.lastEventKind = eventKind;
            this.lastDeltas = Map.copyOf(stockDeltas);
            for (Map.Entry<String, Double> e : stockDeltas.entrySet()) {
                model.addLevel(e.getKey(), e.getValue());
            }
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