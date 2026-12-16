package com.ispf.plugin.sim.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/**
 * Reconstructed 1-minute-step aggregate baseline for the SYNTHETIC NMTP period.
 * <p>
 * This is <strong>not</strong> the customer's {@code nm_simulate} PL/pgSQL
 * (absent from this repository). Assumptions:
 * {@code examples/nmtp-sim/synthetic/ASSUMPTIONS.md}.
 */
final class NmtpAggregateBaseline {

    record Kpis(double dailyLoadingTonsPerDay, double shipDwellMeanMin, double inboundTons, int shipsCompleted) {
    }

    private NmtpAggregateBaseline() {
    }

    static Kpis run() {
        List<Map<String, Object>> wagons = NmtpSyntheticPeriod.wagonArrivals();
        List<Map<String, Object>> trucks = NmtpSyntheticPeriod.truckArrivals();
        List<Map<String, Object>> ships = NmtpSyntheticPeriod.shipArrivals();

        Deque<Job> wagonQ = new ArrayDeque<>();
        Deque<Job> truckQ = new ArrayDeque<>();
        Deque<Job> shipQ = new ArrayDeque<>();
        int wi = 0;
        int ti = 0;
        int si = 0;

        // Parallel unload slots ≈ loader/crew capacity in the DES synthetic model.
        final int wagonServers = 4;
        final int truckServers = 2;
        Server[] wagonSrv = new Server[wagonServers];
        Server[] truckSrv = new Server[truckServers];
        for (int i = 0; i < wagonServers; i++) {
            wagonSrv[i] = new Server();
        }
        for (int i = 0; i < truckServers; i++) {
            truckSrv[i] = new Server();
        }
        Server[] berths = new Server[NmtpSyntheticPeriod.BERTHS];
        for (int i = 0; i < berths.length; i++) {
            berths[i] = new Server();
        }

        double loadedTons = 0;
        List<Double> shipDwells = new ArrayList<>();

        for (int t = 0; t <= NmtpSyntheticPeriod.HORIZON_MIN; t++) {
            while (wi < wagons.size() && ((Number) wagons.get(wi).get("t")).intValue() <= t) {
                Map<String, Object> r = wagons.get(wi++);
                wagonQ.addLast(new Job(t, ((Number) r.get("tons")).doubleValue()));
            }
            while (ti < trucks.size() && ((Number) trucks.get(ti).get("t")).intValue() <= t) {
                Map<String, Object> r = trucks.get(ti++);
                truckQ.addLast(new Job(t, ((Number) r.get("tons")).doubleValue()));
            }
            while (si < ships.size() && ((Number) ships.get(si).get("t")).intValue() <= t) {
                Map<String, Object> r = ships.get(si++);
                shipQ.addLast(new Job(t, 0));
            }

            loadedTons += advanceServers(wagonSrv, wagonQ, t, NmtpSyntheticPeriod.WAGON_UNLOAD_MIN);
            loadedTons += advanceServers(truckSrv, truckQ, t, NmtpSyntheticPeriod.TRUCK_HANDLE_MIN);

            // Free finished berths and record dwell.
            for (Server b : berths) {
                if (b.busy && t >= b.freeAt) {
                    shipDwells.add((double) (b.freeAt - b.job.arrive));
                    b.busy = false;
                    b.job = null;
                }
            }
            // Assign waiting ships to free berths.
            for (Server b : berths) {
                if (!b.busy && !shipQ.isEmpty()) {
                    Job ship = shipQ.removeFirst();
                    b.busy = true;
                    b.job = ship;
                    b.freeAt = t + NmtpSyntheticPeriod.SHIP_BERTH_MIN;
                }
            }
        }

        double daily = loadedTons / NmtpSyntheticPeriod.DAYS;
        double dwell = shipDwells.stream().mapToDouble(d -> d).average().orElse(Double.NaN);
        return new Kpis(daily, dwell, loadedTons, shipDwells.size());
    }

    private static double advanceServers(Server[] servers, Deque<Job> q, int t, int serviceMin) {
        double credited = 0;
        for (Server s : servers) {
            if (s.busy && t >= s.freeAt) {
                credited += s.job.tons;
                s.busy = false;
                s.job = null;
            }
        }
        for (Server s : servers) {
            if (!s.busy && !q.isEmpty()) {
                Job j = q.removeFirst();
                s.busy = true;
                s.job = j;
                s.freeAt = t + serviceMin;
            }
        }
        return credited;
    }

    private static final class Job {
        final int arrive;
        final double tons;

        Job(int arrive, double tons) {
            this.arrive = arrive;
            this.tons = tons;
        }
    }

    private static final class Server {
        boolean busy;
        int freeAt;
        Job job;
    }
}
