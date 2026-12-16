package com.ispf.plugin.sim.twin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Rolling-horizon schedule: ordered windows with deterministic forecast re-seed per window.
 * Library API only — integration with live-state refresh is via caller-supplied hooks.
 */
public final class RollingHorizonPlan {

    private final long baseSeed;
    private final long reseedSalt;
    private final List<RollingHorizonWindow> windows;

    public RollingHorizonPlan(long baseSeed, long reseedSalt, List<RollingHorizonWindow> windows) {
        this.baseSeed = baseSeed;
        this.reseedSalt = reseedSalt;
        this.windows = List.copyOf(windows);
        if (this.windows.isEmpty()) {
            throw new IllegalArgumentException("at least one horizon window required");
        }
    }

    public long baseSeed() {
        return baseSeed;
    }

    public long reseedSalt() {
        return reseedSalt;
    }

    public int windowCount() {
        return windows.size();
    }

    public RollingHorizonWindow window(int index) {
        return windows.get(index);
    }

    public List<RollingHorizonWindow> windows() {
        return windows;
    }

    /** Total model minutes covered (sum of window durations). */
    public long totalDurationMinutes() {
        long sum = 0L;
        for (RollingHorizonWindow w : windows) {
            sum += w.durationMinutes();
        }
        return sum;
    }

    /**
     * Deterministic forecast RNG seed for a window index. Adjacent windows differ when {@code reseedSalt != 0}.
     */
    public long forecastSeedForWindow(int windowIndex) {
        if (windowIndex < 0 || windowIndex >= windows.size()) {
            throw new IndexOutOfBoundsException("windowIndex=" + windowIndex);
        }
        long mix = baseSeed ^ (reseedSalt * 31L * (windowIndex + 1));
        return mix ^ (windows.get(windowIndex).startOffsetMinutes() << 16);
    }

    @SuppressWarnings("unchecked")
    public static RollingHorizonPlan fromDocument(Map<String, Object> doc) {
        Objects.requireNonNull(doc, "doc");
        long baseSeed = number(doc.get("baseSeed"), 1L).longValue();
        long reseedSalt = number(doc.get("reseedSalt"), 17L).longValue();
        List<RollingHorizonWindow> windows = new ArrayList<>();
        Object raw = doc.get("windows");
        if (raw instanceof List<?> list) {
            long cursor = 0L;
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> m)) {
                    continue;
                }
                Map<String, Object> wm = (Map<String, Object>) m;
                long duration = number(wm.get("durationMinutes"), number(wm.get("duration"), 60L)).longValue();
                long start = wm.containsKey("startOffsetMinutes")
                        ? number(wm.get("startOffsetMinutes"), cursor).longValue()
                        : cursor;
                windows.add(new RollingHorizonWindow(start, duration));
                cursor = Math.max(cursor, start + duration);
            }
        }
        return new RollingHorizonPlan(baseSeed, reseedSalt, windows);
    }

    public Map<String, Object> scheduleStub() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("windowCount", windowCount());
        out.put("totalDurationMinutes", totalDurationMinutes());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < windowCount(); i++) {
            RollingHorizonWindow w = window(i);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("index", i);
            row.put("startOffsetMinutes", w.startOffsetMinutes());
            row.put("durationMinutes", w.durationMinutes());
            row.put("forecastSeed", forecastSeedForWindow(i));
            rows.add(row);
        }
        out.put("windows", rows);
        return Map.copyOf(out);
    }

    private static Number number(Object raw, Number defaultValue) {
        if (raw instanceof Number n) {
            return n;
        }
        if (raw instanceof String s && !s.isBlank()) {
            return Double.parseDouble(s.trim());
        }
        return defaultValue;
    }
}