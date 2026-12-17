package com.ispf.plugin.sim.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic SYNTHETIC 7-day NMTP arrival tables (not customer data).
 * See {@code examples/nmtp-sim/synthetic/ASSUMPTIONS.md}.
 */
final class NmtpSyntheticPeriod {

    static final int HORIZON_MIN = 7 * 24 * 60; // 10080
    static final double DAYS = 7.0;
    static final int WAGON_UNLOAD_MIN = 35;
    static final int TRUCK_HANDLE_MIN = 20;
    static final int SHIP_BERTH_MIN = 120;
    static final int BERTHS = 2;

    private NmtpSyntheticPeriod() {
    }

    static List<Map<String, Object>> wagonArrivals() {
        List<Map<String, Object>> rows = new ArrayList<>();
        int i = 0;
        for (int t = 30; t < HORIZON_MIN; t += 60) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("t", t);
            row.put("tons", 65 + (i % 5));
            row.put("kind", (i % 2 == 0) ? "gondola" : "hopper");
            rows.add(row);
            i++;
        }
        return rows;
    }

    static List<Map<String, Object>> truckArrivals() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int t = 15; t < HORIZON_MIN; t += 45) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("t", t);
            row.put("tons", 25);
            rows.add(row);
        }
        return rows;
    }

    static List<Map<String, Object>> shipArrivals() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int t = 120; t < HORIZON_MIN; t += 720) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("t", t);
            row.put("tons", 1); // Retrieve unit; dwell is the KPI
            row.put("cargoTons", 2000);
            rows.add(row);
        }
        return rows;
    }

    static double totalInboundTons() {
        double tons = 0;
        for (Map<String, Object> r : wagonArrivals()) {
            tons += ((Number) r.get("tons")).doubleValue();
        }
        for (Map<String, Object> r : truckArrivals()) {
            tons += ((Number) r.get("tons")).doubleValue();
        }
        return tons;
    }
}
