package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class RetrieveStockTest {
    private Map<String, Object> simulate(boolean strict) {
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1", "id", "reserve", "version", "1.0.0",
                "time", Map.of("unit", "min", "horizon", "15m", "tickResolutionMs", 60_000),
                "flow", List.of(
                        Map.of("id", "orders", "block", "Source", "agent", "Order", "mode", "historical",
                                "arrivals", List.of(Map.of("t", 1, "tons", 8), Map.of("t", 2, "tons", 8)), "next", "take"),
                        Map.of("id", "supply", "block", "Source", "agent", "Delivery", "mode", "historical",
                                "arrivals", List.of(Map.of("t", 5, "tons", 10)), "next", "add"),
                        Map.of("id", "take", "block", "Retrieve", "storeId", "yard", "waitForStock", strict, "next", "end"),
                        Map.of("id", "add", "block", "Store", "storeId", "yard", "capacityTons", 100, "next", "end"),
                        Map.of("id", "end", "block", "Sink")));
        return new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false)).entityStats();
    }

    @Test
    void retriesWithoutDoubleSpendingOrReenteringTheBlock() {
        var stats = simulate(true);
        assertThat(stats.get("store.yard.tons")).isEqualTo(2.0);
        var rows = (List<?>) stats.get("entities");
        assertThat(rows.stream().filter(r -> "sink".equals(((Map<?, ?>) r).get("disposition"))).count()).isEqualTo(2);
        var trace = (List<?>) stats.get("zoneTrace");
        assertThat(trace.stream().filter(r -> "take".equals(((Map<?, ?>) r).get("zone"))
                && "enter".equals(((Map<?, ?>) r).get("action"))).count()).isEqualTo(2);
    }

    @Test
    void legacyWithdrawalsDoNotWait() {
        assertThat(simulate(false).get("store.yard.tons")).isEqualTo(10.0);
    }
}
