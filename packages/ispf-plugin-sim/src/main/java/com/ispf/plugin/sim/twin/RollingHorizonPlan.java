package com.ispf.plugin.sim.twin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Rolling-horizon <em>schedule</em>: ordered windows with deterministic forecast re-seed per window.
 * Library API only — integration with live-state refresh is via caller-supplied hooks.
 * <p>
 * Caps protect synchronous REST/agent callers: {@link #MAX_WINDOWS}, {@link #MAX_WINDOW_DURATION_MINUTES},
 * {@link #MAX_TOTAL_DURATION_MINUTES}. {@link RollingHorizonRunner} uses each window's
 * {@code durationMinutes} as the DES horizon override (with optional warm-start).
 */
public final class RollingHorizonPlan {

    /** Hard cap on schedule length (sync REST / agent). */
    public static final int MAX_WINDOWS = 48;
    /** Hard cap on a single window duration (model minutes). */
    public static final long MAX_WINDOW_DURATION_MINUTES = 24L * 60L;
    /** Hard cap on sum of window durations (model minutes). */
    public static final long MAX_TOTAL_DURATION_MINUTES = 7L * 24L * 60L;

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
        if (this.windows.size() > MAX_WINDOWS) {
            throw new IllegalArgumentException(
                    "windowCount " + this.windows.size() + " exceeds cap " + MAX_WINDOWS);
        }
        long total = 0L;
        for (RollingHorizonWindow w : this.windows) {
            validateWindow(w);
            total += w.durationMinutes();
            if (total > MAX_TOTAL_DURATION_MINUTES) {
                throw new IllegalArgumentException(
                        "totalDurationMinutes " + total + " exceeds cap " + MAX_TOTAL_DURATION_MINUTES);
            }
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

    /** Total scheduled model minutes (sum of window durations; schedule metadata only). */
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
        // Additive mix avoids XOR collisions between salt*index and startOffset<<16.
        RollingHorizonWindow w = windows.get(windowIndex);
        return baseSeed
                + reseedSalt * 31L * (windowIndex + 1L)
                + w.startOffsetMinutes() * 1_000_003L
                + w.durationMinutes() * 17L;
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
                long duration = resolveDurationMinutes(wm);
                long start = wm.containsKey("startOffsetMinutes")
                        ? wholeMinutes(wm.get("startOffsetMinutes"), "startOffsetMinutes")
                        : cursor;
                RollingHorizonWindow window = new RollingHorizonWindow(start, duration);
                validateWindow(window);
                windows.add(window);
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

    private static void validateWindow(RollingHorizonWindow w) {
        if (w.durationMinutes() <= 0) {
            throw new IllegalArgumentException("durationMinutes must be > 0, got " + w.durationMinutes());
        }
        if (w.durationMinutes() > MAX_WINDOW_DURATION_MINUTES) {
            throw new IllegalArgumentException(
                    "durationMinutes " + w.durationMinutes()
                            + " exceeds per-window cap " + MAX_WINDOW_DURATION_MINUTES);
        }
        if (w.startOffsetMinutes() < 0) {
            throw new IllegalArgumentException("startOffsetMinutes must be >= 0, got " + w.startOffsetMinutes());
        }
    }

    private static long resolveDurationMinutes(Map<String, Object> wm) {
        if (wm.containsKey("durationMinutes")) {
            return wholeMinutes(wm.get("durationMinutes"), "durationMinutes");
        }
        if (wm.containsKey("duration")) {
            return wholeMinutes(wm.get("duration"), "durationMinutes");
        }
        return 60L;
    }

    private static long wholeMinutes(Object raw, String fieldName) {
        Number n = number(raw, null);
        if (n == null) {
            throw new IllegalArgumentException(fieldName + " required");
        }
        // Prefer exact integral types so large longs are not rounded through double.
        if (n instanceof Long || n instanceof Integer || n instanceof Short || n instanceof Byte) {
            return n.longValue();
        }
        if (n instanceof java.math.BigInteger bi) {
            try {
                return bi.longValueExact();
            } catch (ArithmeticException ex) {
                throw new IllegalArgumentException(fieldName + " out of long range, got " + raw, ex);
            }
        }
        if (n instanceof java.math.BigDecimal bd) {
            try {
                return bd.longValueExact();
            } catch (ArithmeticException ex) {
                throw new IllegalArgumentException(
                        fieldName + " must be a whole number of minutes within long range, got " + raw, ex);
            }
        }
        double v = n.doubleValue();
        if (!Double.isFinite(v)) {
            throw new IllegalArgumentException(fieldName + " must be a finite number, got " + raw);
        }
        if (Math.rint(v) != v) {
            throw new IllegalArgumentException(
                    fieldName + " must be a whole number of minutes (fractional not supported), got " + raw);
        }
        // Bound before the narrowing cast so a value outside the long range cannot truncate (CodeQL).
        if (v >= (double) Long.MAX_VALUE || v <= (double) Long.MIN_VALUE) {
            throw new IllegalArgumentException(fieldName + " out of long range, got " + raw);
        }
        return (long) v;
    }

    private static Number number(Object raw, Number defaultValue) {
        if (raw instanceof Number n) {
            return n;
        }
        if (raw instanceof String s && !s.isBlank()) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("expected number, got: " + s, ex);
            }
        }
        return defaultValue;
    }
}
