package com.ispf.plugin.sim.resource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds {@link ShiftCalendar}s from sim-model-v1 calendar objects.
 * Numeric window edges are ticks (historical compiler rule). Strings use duration suffixes
 * ({@code 30m}, {@code 2h}, {@code 1d}). Optional {@code repeat} lays {@code count} equal windows
 * across the period. {@code startParam} / {@code endParam} add a parameter (in minutes) to an offset.
 */
public final class ShiftCalendars {

    private ShiftCalendars() {
    }

    public static Map<String, ShiftCalendar> buildAll(
            Map<String, Map<String, Object>> specs,
            Map<String, Double> params,
            double ticksPerMinute
    ) {
        Map<String, ShiftCalendar> out = new LinkedHashMap<>();
        if (specs == null) {
            return out;
        }
        Map<String, Double> effective = params == null ? Map.of() : params;
        for (var entry : specs.entrySet()) {
            out.put(entry.getKey(), build(entry.getKey(), entry.getValue(), effective, ticksPerMinute));
        }
        return out;
    }

    public static ShiftCalendar build(
            String id,
            Map<String, Object> spec,
            Map<String, Double> params,
            double ticksPerMinute
    ) {
        Map<String, Object> c = spec == null ? Map.of() : spec;
        long period = c.get("periodTicks") instanceof Number n ? n.longValue() : 0L;
        if (c.get("periodMinutes") instanceof Number minutes) {
            period = Math.round(minutes.doubleValue() * ticksPerMinute);
        } else if (c.get("period") != null && !(c.get("period") instanceof Number)) {
            period = durationToTicks(c.get("period"), ticksPerMinute);
        }
        ShiftCalendar cal = new ShiftCalendar(id, period);
        Object repeat = c.get("repeat");
        if (repeat instanceof Map<?, ?> raw) {
            @SuppressWarnings("unchecked")
            Map<String, Object> rep = (Map<String, Object>) raw;
            int count = Math.max(1, (int) Math.round(numberRef(rep.get("count"), params, 1)));
            long length = Math.max(1L, Math.round(lengthMinutes(rep.get("length"), params) * ticksPerMinute));
            if (period <= 0) {
                period = (long) count * length;
                cal = new ShiftCalendar(id, period);
            }
            long spacing = Math.max(1L, period / count);
            if (length > spacing) {
                length = spacing;
            }
            for (int i = 0; i < count; i++) {
                long start = (long) i * spacing;
                cal.addWindow(start, start + length, null);
            }
            return cal;
        }
        Object windows = c.get("windows");
        if (windows instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> rawWindow)) {
                    continue;
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> window = (Map<String, Object>) rawWindow;
                long start = edge(window, "start", "startParam", "startOffset", params, ticksPerMinute);
                long end = edge(window, "end", "endParam", "endOffset", params, ticksPerMinute);
                String shift = window.get("shift") instanceof String s && !s.isBlank() ? s : null;
                cal.addWindow(start, end, shift);
            }
        }
        return cal;
    }

    private static long edge(
            Map<String, Object> window,
            String absoluteKey,
            String paramKey,
            String offsetKey,
            Map<String, Double> params,
            double ticksPerMinute
    ) {
        if (window.get(paramKey) instanceof String param && !param.isBlank()) {
            double minutes = params.getOrDefault(param.startsWith("param.") ? param.substring(6) : param, 0.0);
            long offset = 0;
            if (window.get(offsetKey) != null) {
                offset = durationToTicks(window.get(offsetKey), ticksPerMinute);
            }
            return offset + Math.round(minutes * ticksPerMinute);
        }
        return windowTicks(window.get(absoluteKey), ticksPerMinute);
    }

    private static double lengthMinutes(Object raw, Map<String, Double> params) {
        if (raw instanceof Map<?, ?> map) {
            Object param = map.get("param");
            double scale = map.get("scale") instanceof Number n ? n.doubleValue() : 1.0;
            if (param != null) {
                String name = String.valueOf(param);
                if (name.startsWith("param.")) {
                    name = name.substring("param.".length());
                }
                return params.getOrDefault(name, 0.0) * scale;
            }
        }
        if (raw instanceof Number n) {
            return n.doubleValue();
        }
        if (raw == null) {
            return 1;
        }
        return durationToTicks(raw, 1.0);
    }

    private static double numberRef(Object raw, Map<String, Double> params, double fallback) {
        if (raw instanceof Number n) {
            return n.doubleValue();
        }
        if (raw instanceof String s && !s.isBlank()) {
            String name = s.startsWith("param.") ? s.substring("param.".length()) : s;
            return params.getOrDefault(name, fallback);
        }
        return fallback;
    }

    /** Numeric window edges are ticks. Strings are durations. */
    static long windowTicks(Object raw, double ticksPerMinute) {
        if (raw instanceof Number n) {
            return n.longValue();
        }
        if (raw == null) {
            return 0L;
        }
        return durationToTicks(raw, ticksPerMinute);
    }

    static long durationToTicks(Object raw, double ticksPerMinute) {
        if (raw instanceof Number n) {
            return Math.round(n.doubleValue() * ticksPerMinute);
        }
        String s = String.valueOf(raw).trim();
        if (s.endsWith("d")) {
            return Math.round(Double.parseDouble(s.substring(0, s.length() - 1)) * 24 * 60 * ticksPerMinute);
        }
        if (s.endsWith("h")) {
            return Math.round(Double.parseDouble(s.substring(0, s.length() - 1)) * 60 * ticksPerMinute);
        }
        if (s.endsWith("min") || s.endsWith("m")) {
            String num = s.endsWith("min") ? s.substring(0, s.length() - 3) : s.substring(0, s.length() - 1);
            return Math.round(Double.parseDouble(num) * ticksPerMinute);
        }
        return Math.round(Double.parseDouble(s) * ticksPerMinute);
    }
}
