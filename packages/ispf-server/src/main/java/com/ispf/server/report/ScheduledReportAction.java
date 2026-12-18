package com.ispf.server.report;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Supported in both tree and legacy schedules. Destinations belong to server configuration. */
public record ScheduledReportAction(String path, ReportExportFormat format, boolean notifyOwner,
                                    Map<String, Object> parameters, int periodMinutes, int offsetMinutes) {
    private static final Set<String> KEYS = Set.of("objectPath", "format", "notify", "parameters", "periodMinutes", "offsetMinutes");

    public static ScheduledReportAction parse(Map<?, ?> action) {
        if (action == null || !KEYS.containsAll(action.keySet()) || !(action.get("objectPath") instanceof String path)
                || path.isBlank() || (action.containsKey("notify") && !(action.get("notify") instanceof Boolean))) {
            throw new IllegalArgumentException("Expected archive_report objectPath, format, notify and parameters");
        }
        if (action.containsKey("format") && (!(action.get("format") instanceof String text) || text.isBlank())) {
            throw new IllegalArgumentException("Expected report format");
        }
        var format = action.containsKey("format") ? ReportExportFormat.parse(String.valueOf(action.get("format")))
                : ReportExportFormat.XLSX;
        if (format == ReportExportFormat.DOCX) throw new IllegalArgumentException("Unsupported scheduled format");
        int period = 0;
        if (action.containsKey("periodMinutes")) {
            if (!(action.get("periodMinutes") instanceof Integer minutes) || minutes < 1 || minutes > 525600) {
                throw new IllegalArgumentException("Expected periodMinutes between 1 and 525600");
            }
            period = minutes;
        }
        int offset = 0;
        if (action.containsKey("offsetMinutes")) {
            if (!(action.get("offsetMinutes") instanceof Integer minutes) || minutes < 0 || minutes >= period) {
                throw new IllegalArgumentException("Expected 0 <= offsetMinutes < periodMinutes");
            }
            offset = minutes;
        }
        var parameters = new LinkedHashMap<String, Object>();
        if (action.containsKey("parameters")) {
            if (!(action.get("parameters") instanceof Map<?, ?> map)) throw new IllegalArgumentException("Expected parameters object");
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key) || key.isBlank()) throw new IllegalArgumentException("Invalid parameter name");
                Object value = entry.getValue();
                if (period == 0 && ("$periodStart".equals(value) || "$periodEnd".equals(value))) {
                    throw new IllegalArgumentException("Period parameters require periodMinutes");
                }
                parameters.put(key, value);
            }
            ReportSqlQuery.requireScalarDefaults(parameters);
        }
        return new ScheduledReportAction(path.trim(), format, Boolean.TRUE.equals(action.get("notify")), parameters, period, offset);
    }

    long end(Instant now) {
        long width = periodMinutes * 60_000L;
        return width == 0 ? now.toEpochMilli() : Math.floorDiv(now.toEpochMilli() - offsetMinutes * 60_000L, width) * width + offsetMinutes * 60_000L;
    }

    Map<String, Object> resolved(Instant now) {
        var result = new LinkedHashMap<>(parameters);
        long end = end(now);
        result.replaceAll((key, value) -> "$periodStart".equals(value) ? Instant.ofEpochMilli(end - periodMinutes * 60_000L).toString()
                : "$periodEnd".equals(value) ? Instant.ofEpochMilli(end).toString() : value);
        return result;
    }
}
