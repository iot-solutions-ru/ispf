package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.distribution.WeatherMarkov;
import com.ispf.plugin.sim.rng.SimRandom;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/**
 * Reconstructed 1-minute-step <strong>NMTP</strong> aggregate baseline for the SYNTHETIC period.
 * <p>
 * Not the customer's {@code nm_simulate} (absent). Not a 3-block toy DES clone.
 * Uses NMTP calendars (shunt / laycan), shared crane/crew pools (unload vs berth),
 * CrewShift crew drain, and the same weather Markov matrix as
 * {@code sim-model-historical.json} (60-minute steps, stream {@code weather}).
 * <p>
 * Still missing vs full DES: Transporter trailerCapacity, PTO mega haul fleet,
 * MoveTo travel, SelectOutput dual unload queues, stochastic service draws.
 * See {@code examples/nmtp-sim/synthetic/ASSUMPTIONS.md}.
 */
final class NmtpAggregateBaseline {

    record Kpis(double dailyLoadingTonsPerDay, double shipDwellMeanMin, double inboundTonsCredited,
                int shipsCompleted) {
    }

    static final int CRANES = 4;
    static final int CREWS = 8;
    static final int BERTHS = 2;
    static final int WAGON_UNLOAD_MEAN = 37;
    static final int TRUCK_HANDLE_MEAN = 20;
    /** craneCycle triangular mean (8+12+18)/3 ≈ 12.7, plus Retrieve handoff slack. */
    static final int SHIP_SERVICE_MEAN = 15;
    static final int WEATHER_STEP = 60;

    private NmtpAggregateBaseline() {
    }

    static Kpis run() {
        return run(1L);
    }

    static Kpis run(long seed) {
        List<Map<String, Object>> wagons = NmtpSyntheticPeriod.wagonArrivals();
        List<Map<String, Object>> trucks = NmtpSyntheticPeriod.truckArrivals();
        List<Map<String, Object>> ships = NmtpSyntheticPeriod.shipArrivals();

        Deque<Job> wagonQ = new ArrayDeque<>();
        Deque<Job> truckQ = new ArrayDeque<>();
        Deque<Job> shipQ = new ArrayDeque<>();
        int wi = 0;
        int ti = 0;
        int si = 0;

        int cranesFree = CRANES;
        int crewsFree = CREWS;
        int berthsFree = BERTHS;

        WeatherMarkov weather = new WeatherMarkov(
                new String[]{"clear", "wind", "storm"},
                new double[][]{
                        {0.9, 0.08, 0.02},
                        {0.3, 0.6, 0.1},
                        {0.2, 0.3, 0.5}
                },
                0
        );
        SimRandom rng = new SimRandom(seed);
        int lastWeatherTick = 0;

        List<Active> active = new ArrayList<>();
        double credited = 0;
        List<Double> shipDwells = new ArrayList<>();
        int nextCrewShift = 0;

        for (int t = 0; t <= NmtpSyntheticPeriod.HORIZON_MIN; t++) {
            while (t - lastWeatherTick >= WEATHER_STEP) {
                weather.step(rng.stream("weather"));
                lastWeatherTick += WEATHER_STEP;
            }

            while (wi < wagons.size() && ((Number) wagons.get(wi).get("t")).intValue() <= t) {
                Map<String, Object> r = wagons.get(wi++);
                wagonQ.addLast(new Job(t, ((Number) r.get("tons")).doubleValue(), Kind.WAGON));
            }
            while (ti < trucks.size() && ((Number) trucks.get(ti).get("t")).intValue() <= t) {
                Map<String, Object> r = trucks.get(ti++);
                truckQ.addLast(new Job(t, ((Number) r.get("tons")).doubleValue(), Kind.TRUCK));
            }
            while (si < ships.size() && ((Number) ships.get(si).get("t")).intValue() <= t) {
                shipQ.addLast(new Job(t, 0, Kind.SHIP));
                si++;
            }

            for (int i = active.size() - 1; i >= 0; i--) {
                Active a = active.get(i);
                if (t < a.freeAt) {
                    continue;
                }
                if (a.job.kind == Kind.WAGON || a.job.kind == Kind.TRUCK) {
                    credited += a.job.tons;
                } else if (a.job.kind == Kind.SHIP) {
                    shipDwells.add((double) (a.freeAt - a.job.arrive));
                }
                cranesFree += a.cranes;
                crewsFree += a.crews;
                berthsFree += a.berths;
                active.remove(i);
            }

            boolean shunt = shuntOpen(t);
            boolean clear = "clear".equals(weather.state());
            boolean laycan = laycanOpen(t);

            if (t >= nextCrewShift && crewsFree >= 2) {
                crewsFree -= 2;
                active.add(new Active(new Job(t, 0, Kind.CREW_SHIFT), t + 30, 0, 2, 0));
                nextCrewShift += 720;
            }

            if (shunt && clear) {
                while (!wagonQ.isEmpty() && cranesFree > 0 && crewsFree > 0) {
                    Job j = wagonQ.removeFirst();
                    cranesFree--;
                    crewsFree--;
                    active.add(new Active(j, t + WAGON_UNLOAD_MEAN, 1, 1, 0));
                }
            }
            // Trucks: no crane in DES gate path — aggregate treats as always progressing when clear.
            if (clear) {
                while (!truckQ.isEmpty()) {
                    Job j = truckQ.removeFirst();
                    active.add(new Active(j, t + TRUCK_HANDLE_MEAN, 0, 0, 0));
                }
            }
            if (laycan && clear) {
                while (!shipQ.isEmpty() && berthsFree > 0 && cranesFree > 0 && crewsFree > 0) {
                    Job j = shipQ.removeFirst();
                    berthsFree--;
                    cranesFree--;
                    crewsFree--;
                    active.add(new Active(j, t + SHIP_SERVICE_MEAN, 1, 1, 1));
                }
            }
        }

        double daily = credited / NmtpSyntheticPeriod.DAYS;
        double dwell = shipDwells.stream().mapToDouble(d -> d).average().orElse(Double.NaN);
        return new Kpis(daily, dwell, credited, shipDwells.size());
    }

    static boolean shuntOpen(int t) {
        int tod = t % 1440;
        return (tod >= 60 && tod < 180) || (tod >= 360 && tod < 480) || (tod >= 600 && tod < 720);
    }

    static boolean laycanOpen(int t) {
        int p = t % 10080;
        return (p >= 0 && p < 2880) || (p >= 5760 && p < 8640);
    }

    private enum Kind { WAGON, TRUCK, SHIP, CREW_SHIFT }

    private static final class Job {
        final int arrive;
        final double tons;
        final Kind kind;

        Job(int arrive, double tons, Kind kind) {
            this.arrive = arrive;
            this.tons = tons;
            this.kind = kind;
        }
    }

    private static final class Active {
        final Job job;
        final int freeAt;
        final int cranes;
        final int crews;
        final int berths;

        Active(Job job, int freeAt, int cranes, int crews, int berths) {
            this.job = job;
            this.freeAt = freeAt;
            this.cranes = cranes;
            this.crews = crews;
            this.berths = berths;
        }
    }
}
