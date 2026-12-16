package com.ispf.plugin.sim.engine;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Results of one replication. */
public final class SimResults {

    private final long masterSeed;
    private final long horizonTicks;
    private final long eventsProcessed;
    private final Map<String, Double> kpi;
    private final Map<String, Object> statistics;
    private final Map<String, Object> entityStats;
    private final List<Map<String, Object>> zoneTrace;
    private final String modelSha256;

    public SimResults(
            long masterSeed,
            long horizonTicks,
            long eventsProcessed,
            Map<String, Double> kpi,
            Map<String, Object> statistics,
            Map<String, Object> entityStats,
            List<Map<String, Object>> zoneTrace,
            String modelSha256
    ) {
        this.masterSeed = masterSeed;
        this.horizonTicks = horizonTicks;
        this.eventsProcessed = eventsProcessed;
        this.kpi = Map.copyOf(kpi);
        this.statistics = statistics;
        this.entityStats = entityStats;
        this.zoneTrace = List.copyOf(zoneTrace);
        this.modelSha256 = modelSha256;
    }

    public long masterSeed() {
        return masterSeed;
    }

    public long horizonTicks() {
        return horizonTicks;
    }

    public long eventsProcessed() {
        return eventsProcessed;
    }

    public Map<String, Double> kpi() {
        return kpi;
    }

    public Map<String, Object> statistics() {
        return statistics;
    }

    public Map<String, Object> entityStats() {
        return entityStats;
    }

    public List<Map<String, Object>> zoneTrace() {
        return zoneTrace;
    }

    public String modelSha256() {
        return modelSha256;
    }

    public String resultsHash() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder();
            sb.append(masterSeed).append('|').append(horizonTicks).append('|').append(eventsProcessed);
            kpi.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e ->
                    sb.append('|').append(e.getKey()).append('=').append(String.format(java.util.Locale.ROOT, "%.10f", e.getValue())));
            md.update(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("masterSeed", masterSeed);
        m.put("horizonTicks", horizonTicks);
        m.put("eventsProcessed", eventsProcessed);
        m.put("kpi", kpi);
        m.put("statistics", statistics);
        m.put("entityStats", entityStats);
        m.put("zoneTrace", zoneTrace);
        m.put("modelSha256", modelSha256);
        m.put("resultsHash", resultsHash());
        return m;
    }

    public static List<Map<String, Object>> emptyTrace() {
        return new ArrayList<>();
    }
}
