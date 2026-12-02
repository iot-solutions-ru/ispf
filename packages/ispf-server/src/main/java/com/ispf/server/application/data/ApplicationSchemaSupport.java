package com.ispf.server.application.data;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ApplicationSchemaSupport {

    private static final Pattern CREATE_TABLE = Pattern.compile(
            "(?i)CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?"
                    + "(?:[\"`]?[a-zA-Z_][a-zA-Z0-9_]*[\"`]?\\s*\\.\\s*)?"
                    + "[\"`]?([a-zA-Z_][a-zA-Z0-9_]*)"
    );

    private static final Set<String> RESERVED_TABLES = Set.of(
            "applications",
            "application_data_migrations",
            "application_data_seeds",
            "application_functions",
            "platform_schedules",
            "blueprint_definitions",
            "function_invoke_audit",
            "binding_invoke_audit",
            "workflow_cancel_journal",
            "flyway_schema_history",
            "objects",
            "object_variables",
            "object_events",
            "workflow_instances",
            "workflow_tasks",
            "dashboards",
            "alert_rules",
            "event_correlators"
    );

    private static final Pattern FORBIDDEN_SELECT_SQL = Pattern.compile(
            "\\b(INSERT|UPDATE|DELETE|DROP|ALTER|CREATE|TRUNCATE|MERGE|CALL|EXEC|GRANT|REVOKE)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private ApplicationSchemaSupport() {
    }

    /** Longest identifier PostgreSQL stores without silently truncating it. */
    public static final int MAX_IDENTIFIER_LENGTH = 63;
    public static final int MAX_APP_ID_LENGTH = 64;

    /** Upper bound for names that already exist (H2 allowed names longer than PostgreSQL does). */
    private static final int MAX_EXISTING_IDENTIFIER_LENGTH = 255;

    private static final Pattern SIMPLE_IDENTIFIER = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");
    private static final Pattern APP_ID = Pattern.compile("[A-Za-z0-9._:-]{1," + MAX_APP_ID_LENGTH + "}");

    public static String defaultSchemaName(String appId) {
        String sanitized = appId.replaceAll("[^a-zA-Z0-9_]", "_").toLowerCase(Locale.ROOT);
        if (sanitized.isBlank()) {
            throw new IllegalArgumentException("appId must contain alphanumeric characters");
        }
        String schema = "app_" + sanitized;
        if (schema.length() <= MAX_IDENTIFIER_LENGTH) {
            return schema;
        }
        String hash = sha256Hex(appId).substring(0, 8);
        return schema.substring(0, MAX_IDENTIFIER_LENGTH - hash.length() - 1) + "_" + hash;
    }

    public static boolean isValidAppId(String appId) {
        return appId != null && APP_ID.matcher(appId).matches();
    }

    /**
     * Application ids are embedded in SQL (the {@code application_outbox} view), table prefixes and URLs, so
     * only {@code [A-Za-z0-9._:-]{1,64}} is accepted. Quotes, backslashes, whitespace and control characters
     * are refused.
     *
     * @return {@code appId} unchanged
     * @throws IllegalArgumentException when {@code appId} does not match
     */
    public static String requireValidAppId(String appId) {
        if (!isValidAppId(appId)) {
            throw new IllegalArgumentException(
                    "Invalid appId: must match [A-Za-z0-9._:-]{1," + MAX_APP_ID_LENGTH + "}"
            );
        }
        return appId;
    }

    /**
     * Validation only: accepts {@code [a-zA-Z_][a-zA-Z0-9_]{0,62}} and returns the identifier unchanged. It does
     * not quote or escape anything and does not change letter case. The name is safe to append to SQL text
     * unquoted because the allowlist excludes every character that is special in SQL; it can still be a
     * keyword, so statements built on PostgreSQL take quoted identifiers from the server instead.
     *
     * @throws IllegalArgumentException when {@code identifier} is null, longer than 63 characters or not simple
     */
    public static String requireSimpleIdentifier(String identifier) {
        if (identifier == null || identifier.length() > MAX_IDENTIFIER_LENGTH
                || !SIMPLE_IDENTIFIER.matcher(identifier).matches()) {
            throw new IllegalArgumentException("Invalid SQL identifier: " + identifier);
        }
        return identifier;
    }

    /**
     * Same allowlist as {@link #requireSimpleIdentifier} without the 63-character cap, for a schema or table
     * that already exists and must stay reachable (switching to it, dropping it, rolling back a migration): H2
     * accepted longer names than PostgreSQL does. Never use it for a name that is about to be created.
     *
     * @throws IllegalArgumentException when {@code identifier} is null, over 255 characters or not simple
     */
    public static String requireExistingSimpleIdentifier(String identifier) {
        if (identifier == null || identifier.length() > MAX_EXISTING_IDENTIFIER_LENGTH
                || !SIMPLE_IDENTIFIER.matcher(identifier).matches()) {
            throw new IllegalArgumentException("Invalid SQL identifier: " + identifier);
        }
        return identifier;
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    /** Table names from {@code CREATE TABLE} statements. Schema-qualified names are not matched. */
    public static List<String> createTableNames(String sql) {
        if (sql == null || sql.isBlank()) {
            return List.of();
        }
        Matcher matcher = CREATE_TABLE.matcher(sql);
        List<String> names = new java.util.ArrayList<>();
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return List.copyOf(names);
    }

    public static void validateMigrationSql(String sql, String tablePrefix) {
        Matcher matcher = CREATE_TABLE.matcher(sql);
        while (matcher.find()) {
            String tableName = matcher.group(1).toLowerCase(Locale.ROOT);
            if (RESERVED_TABLES.contains(tableName)) {
                throw new IllegalArgumentException(
                        "Migration creates reserved platform table: " + tableName
                );
            }
            if (tablePrefix != null && !tablePrefix.isBlank()
                    && !tableName.startsWith(tablePrefix.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException(
                        "Table " + tableName + " must start with tablePrefix: " + tablePrefix
                );
            }
        }
    }

    public static void validateSelectQuery(String sql, String label) {
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(label + " is required");
        }
        String trimmed = sql.trim();
        if (!trimmed.regionMatches(true, 0, "SELECT", 0, 6)
                && !trimmed.regionMatches(true, 0, "WITH", 0, 4)) {
            throw new IllegalArgumentException(label + " must start with SELECT or WITH");
        }
        if (trimmed.indexOf(';') >= 0) {
            throw new IllegalArgumentException(label + " must not contain statement separators");
        }
        if (FORBIDDEN_SELECT_SQL.matcher(trimmed).find()) {
            throw new IllegalArgumentException(label + " contains forbidden SQL keyword");
        }
    }
}
