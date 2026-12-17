package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class RetrieveStockTest {
    private Map<String, Object> simulate(boolean strict) {
        return run(strict, List.of(Map.of("t", 1, "tons", 8), Map.of("t", 2, "tons", 8)),
                List.of(Map.of("t", 5, "tons", 10)), 100);
    }

    private Map<String, Object> run(boolean strict, List<?> orders, List<?> deliveries, int capacity) {
        return run(strict, orders, deliveries, capacity, false);
    }

    private Map<String, Object> run(boolean strict, List<?> orders, List<?> deliveries, int capacity, boolean takeAgain) {
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1", "id", "reserve", "version", "1.0.0",
                "time", Map.of("unit", "min", "horizon", "15m", "tickResolutionMs", 60_000),
                "flow", List.of(
                        Map.of("id", "orders", "block", "Source", "agent", "Order", "mode", "historical",
                                "arrivals", orders, "next", "take"),
                        Map.of("id", "supply", "block", "Source", "agent", "Delivery", "mode", "historical",
                                "arrivals", deliveries, "next", "add"),
                        Map.of("id", "take", "block", "Retrieve", "storeId", "yard", "waitForStock", strict,
                                "next", takeAgain ? "again" : "end"),
                        Map.of("id", "again", "block", "Retrieve", "storeId", "yard", "next", "end"),
                        Map.of("id", "add", "block", "Store", "storeId", "yard", "capacityTons", capacity, "next", "end"),
                        Map.of("id", "end", "block", "Sink")));
        return new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false)).entityStats();
    }

    @Test
    void decimalDeliveriesExactlyCoverQueuedAndImmediateOrders() {
        for (int tick : List.of(1, 5)) {
            var stats = run(true, List.of(Map.of("t", 2, "tons", 0.1), Map.of("t", 3, "tons", 0.2)),
                    List.of(Map.of("t", tick, "tons", 0.3)), 10);
            assertThat(stats.get("store.yard.tons")).isEqualTo(0.0);
            var rows = (List<?>) stats.get("entities");
            assertThat(rows.stream().filter(r -> "sink".equals(((Map<?, ?>) r).get("disposition"))).count()).isEqualTo(3);
        }
    }

    @Test
    void olderDeliveryGetsFreedSpaceBeforeDownstreamWithdrawal() {
        var stats = run(true, List.of(Map.of("t", 3, "tons", 12)),
                List.of(Map.of("t", 1, "tons", 6), Map.of("t", 2, "tons", 5), Map.of("t", 4, "tons", 6)), 10, true);
        assertThat(stats.get("store.yard.tons")).isEqualTo(0.0);
        var rows = (List<?>) stats.get("entities");
        assertThat(rows.stream().filter(r -> "sink".equals(((Map<?, ?>) r).get("disposition"))).count()).isEqualTo(4);
    }

    @Test
    void drainsALongQueueOfBlockedDeliveriesInOneWake() {
        var deliveries = new java.util.ArrayList<Map<String, Object>>();
        deliveries.add(Map.of("t", 1, "tons", 1));
        for (int i = 0; i < 2000; i++) deliveries.add(Map.of("t", 2, "tons", 0.0004));
        var stats = run(true, List.of(Map.of("t", 3, "tons", 1)), deliveries, 1);
        assertThat(stats.get("store.yard.tons")).isEqualTo(0.8);
    }

    @Test
    void nestedWakeCanSeeTheNextBlockedDelivery() {
        var stats = run(true, List.of(Map.of("t", 5, "tons", 12)),
                List.of(Map.of("t", 1, "tons", 6), Map.of("t", 2, "tons", 6), Map.of("t", 3, "tons", 5)), 10, true);
        assertThat(stats.get("store.yard.tons")).isEqualTo(0.0);
        var rows = (List<?>) stats.get("entities");
        assertThat(rows.stream().filter(r -> "sink".equals(((Map<?, ?>) r).get("disposition"))).count()).isEqualTo(4);
    }

    @Test
    void matchesAcrossCapacityInEitherArrivalOrder() {
        for (int tick : List.of(2, 6)) {
            var stats = run(true, List.of(Map.of("t", tick, "tons", 8)),
                    List.of(Map.of("t", 1, "tons", 6), Map.of("t", 4, "tons", 6)), 10);
            assertThat(stats.get("store.yard.tons")).isEqualTo(4.0);
            var rows = (List<?>) stats.get("entities");
            assertThat(rows.stream().filter(r -> "sink".equals(((Map<?, ?>) r).get("disposition"))).count()).isEqualTo(3);
        }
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
