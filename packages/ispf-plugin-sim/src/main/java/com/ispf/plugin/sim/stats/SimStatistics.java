package com.ispf.plugin.sim.stats;

import java.util.LinkedHashMap;
import java.util.Map;

public final class SimStatistics {
    private final Map<String, ObservationStat> observations = new LinkedHashMap<>();
    private final Map<String, TimeWeightedStat> timeWeighted = new LinkedHashMap<>();
    private final Map<String, Long> counters = new LinkedHashMap<>();
    private long eventsProcessed;
    /** Warmup boundary tick applied to newly created time-weighted series. */
    private long warmupBaselineTick;

    public ObservationStat observation(String name) {
        return observations.computeIfAbsent(name, n -> new ObservationStat(n, 20, 0, 100));
    }

    public TimeWeightedStat timeWeighted(String name) {
        return timeWeighted.computeIfAbsent(name, n -> {
            TimeWeightedStat s = new TimeWeightedStat(n);
            if (warmupBaselineTick > 0) {
                s.resetAccumulators(warmupBaselineTick);
            }
            return s;
        });
    }

    public void increment(String name) {
        counters.merge(name, 1L, Long::sum);
    }

    public void add(String name, long delta) {
        counters.merge(name, delta, Long::sum);
    }

    public void event() { eventsProcessed++; }

    public long eventsProcessed() { return eventsProcessed; }

    /** Drop KPI samples (used when crossing warmup). Event count is preserved. */
    public void clearSamples() {
        observations.clear();
        timeWeighted.clear();
        counters.clear();
    }

    /**
     * Warmup boundary: clear observation/counter KPI while resetting time-weighted
     * accumulators in place so live store/queue levels survive. New series created
     * after this call inherit {@code now} as their baseline.
     */
    public void resetForWarmup(long now) {
        warmupBaselineTick = now;
        observations.clear();
        counters.clear();
        for (TimeWeightedStat s : timeWeighted.values()) {
            s.resetAccumulators(now);
        }
    }

    public Map<String, Object> snapshot(long now) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("eventsProcessed", eventsProcessed);
        Map<String, Object> ctr = new LinkedHashMap<>();
        ctr.putAll(counters);
        out.put("counters", ctr);
        Map<String, Object> obs = new LinkedHashMap<>();
        for (var e : observations.entrySet()) {
            ObservationStat s = e.getValue();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("count", s.count());
            m.put("mean", s.mean());
            m.put("min", s.min());
            m.put("max", s.max());
            m.put("variance", s.variance());
            obs.put(e.getKey(), m);
        }
        out.put("observations", obs);
        Map<String, Object> tw = new LinkedHashMap<>();
        for (var e : timeWeighted.entrySet()) {
            TimeWeightedStat s = e.getValue();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("average", s.average(now));
            m.put("level", s.level());
            m.put("max", s.max());
            tw.put(e.getKey(), m);
        }
        out.put("timeWeighted", tw);
        return out;
    }

    public Map<String, Double> kpiMap(long now) {
        Map<String, Double> kpi = new LinkedHashMap<>();
        for (var e : counters.entrySet()) {
            kpi.put(e.getKey(), e.getValue().doubleValue());
        }
        for (var e : observations.entrySet()) {
            kpi.put(e.getKey() + ".mean", e.getValue().mean());
            kpi.put(e.getKey() + ".count", (double) e.getValue().count());
        }
        for (var e : timeWeighted.entrySet()) {
            kpi.put(e.getKey() + ".avg", e.getValue().average(now));
        }
        kpi.put("eventsProcessed", (double) eventsProcessed);
        return kpi;
    }
}
