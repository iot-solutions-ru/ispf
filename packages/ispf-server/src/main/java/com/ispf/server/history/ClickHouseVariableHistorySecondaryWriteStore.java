package com.ispf.server.history;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ispf.server.config.VariableHistoryProperties;
import com.ispf.server.storage.ClickHouseSchemaBootstrap;
import com.ispf.server.storage.StorageStartupRetry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/** Read-back and write ClickHouse backend for BL-116 dual-write (secondary). */
@Service
@ConditionalOnProperty(name = "ispf.variable-history.dual-write-enabled", havingValue = "true")
@ConditionalOnProperty(name = "ispf.variable-history.store", havingValue = "jdbc", matchIfMissing = true)
public class ClickHouseVariableHistorySecondaryWriteStore implements VariableHistoryWriteStore {

    private static final Logger log = LoggerFactory.getLogger(ClickHouseVariableHistorySecondaryWriteStore.class);

    private static final DateTimeFormatter CH_DATETIME = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
            .withZone(ZoneOffset.UTC);

    private final VariableHistoryProperties properties;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient;

    public ClickHouseVariableHistorySecondaryWriteStore(VariableHistoryProperties properties) {
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    @PostConstruct
    public void ensureSchema() {
        VariableHistoryProperties.ClickHouse config = properties.getClickhouse();
        String database = ClickHouseSchemaBootstrap.requireValidIdentifier(config.getDatabase(), "database");
        String table = ClickHouseSchemaBootstrap.requireValidIdentifier(config.getTable(), "table");
        String qualifiedTable = database + "." + table;
        StorageStartupRetry.run("ClickHouse variable history dual-write", () -> {
            executeStatement("CREATE DATABASE IF NOT EXISTS " + database);
            int retentionDays = properties.getRetentionDays();
            String ttlClause = retentionDays > 0
                    ? " TTL toDateTime(sampled_at) + INTERVAL " + retentionDays + " DAY"
                    : "";
            executeStatement(String.format("""
                    CREATE TABLE IF NOT EXISTS %s (
                        object_path String,
                        variable_name String,
                        field_name String,
                        sampled_at DateTime64(3, 'UTC'),
                        observed_at DateTime64(3, 'UTC'),
                        value_double Nullable(Float64),
                        value_text Nullable(String),
                        quality Nullable(String)
                    ) ENGINE = MergeTree()
                    PARTITION BY toYYYYMM(sampled_at)
                    ORDER BY (object_path, variable_name, field_name, sampled_at)%s
                    SETTINGS index_granularity = 8192
                    """, qualifiedTable, ttlClause));
            executeStatement(String.format(
                    "ALTER TABLE %s ADD COLUMN IF NOT EXISTS quality Nullable(String)",
                    qualifiedTable
            ));
        });
        log.info("ClickHouse dual-write secondary ready (database={}, table={})", database, table);
    }

    @Override
    public void appendBatch(List<VariableHistoryWriteRecord> records) {
        if (records.isEmpty()) {
            return;
        }
        StringJoiner body = new StringJoiner("\n");
        for (VariableHistoryWriteRecord record : records) {
            body.add(toJsonLine(record));
        }
        post("INSERT INTO " + qualifiedTable() + " FORMAT JSONEachRow", body.toString());
    }

    @Override
    public void appendOne(VariableHistoryWriteRecord record) {
        appendBatch(List.of(record));
    }

    /** Read this secondary, even when the warm tier points at a different database. */
    java.util.Set<VariableHistoryWriteRecord> readWindow(
            String path, String variable, String field, Instant start, Instant end) {
        int limit = HistorianRangeCatchUpService.REPLAY_CHUNK * 2;
        String sql = """
                SELECT DISTINCT toUnixTimestamp64Milli(sampled_at) AS sampled_ms,
                    toUnixTimestamp64Milli(observed_at) AS observed_ms, value_double, value_text, quality
                FROM %s WHERE object_path = %s AND variable_name = %s AND field_name = %s
                    AND sampled_at >= fromUnixTimestamp64Milli(toInt64(%d), 'UTC')
                    AND sampled_at <= fromUnixTimestamp64Milli(toInt64(%d), 'UTC')
                LIMIT %d FORMAT JSONEachRow
                """.formatted(qualifiedTable(), literal(path), literal(variable), literal(field),
                start.toEpochMilli(), end.toEpochMilli(), limit + 1);
        String response = post(sql, "", properties.getClickhouse().getDatabase());
        var result = new java.util.HashSet<VariableHistoryWriteRecord>();
        try {
            var lines = response.lines().filter(line -> !line.isBlank()).toList();
            if (lines.size() > limit) throw new IllegalStateException("Secondary window exceeds read limit");
            for (String line : lines) {
                var row = objectMapper.readTree(line);
                var number = row.required("value_double");
                result.add(new VariableHistoryWriteRecord(path, variable, field,
                        Instant.ofEpochMilli(Long.parseLong(row.required("sampled_ms").asText())),
                        Instant.ofEpochMilli(Long.parseLong(row.required("observed_ms").asText())),
                        number.isNull() ? null : Double.valueOf(number.asText()),
                        row.required("value_text").asText(null), row.required("quality").asText(null)));
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Invalid ClickHouse reconciliation response", ex);
        }
        return result;
    }

    private static String literal(String text) {
        return "unhex('" + java.util.HexFormat.of().formatHex(text.getBytes(StandardCharsets.UTF_8)) + "')";
    }

    private String toJsonLine(VariableHistoryWriteRecord record) {
        try {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("object_path", record.objectPath());
            row.put("variable_name", record.variableName());
            row.put("field_name", record.fieldName());
            row.put("sampled_at", CH_DATETIME.format(record.sampledAt()));
            row.put("observed_at", CH_DATETIME.format(record.observedAt()));
            row.put("value_double", record.valueDouble());
            row.put("value_text", record.valueText());
            row.put("quality", record.quality());
            return objectMapper.writeValueAsString(row);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to serialize variable history record", ex);
        }
    }

    private void executeStatement(String sql) {
        // CREATE DATABASE must run against default; target DB may not exist yet.
        post(sql, "", "default");
    }

    private void post(String query, String body) {
        post(query, body, properties.getClickhouse().getDatabase());
    }

    private String post(String query, String body, String database) {
        HttpResponse<String> response = send(buildRequest(query, body, database));
        if (response.statusCode() != 200) {
            throw new IllegalStateException(
                    "ClickHouse request failed (" + response.statusCode() + "): " + response.body()
            );
        }
        return response.body();
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("ClickHouse request interrupted", ex);
        } catch (IOException ex) {
            throw new IllegalStateException("ClickHouse request failed", ex);
        }
    }

    private HttpRequest buildRequest(String query, String body, String database) {
        VariableHistoryProperties.ClickHouse config = properties.getClickhouse();
        StringBuilder url = new StringBuilder(config.getUrl());
        if (!config.getUrl().contains("?")) {
            url.append('?');
        } else if (!config.getUrl().endsWith("&") && !config.getUrl().endsWith("?")) {
            url.append('&');
        }
        url.append("database=").append(encode(database));
        url.append("&query=").append(encode(query));
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url.toString()))
                .timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (config.getPassword() != null && !config.getPassword().isBlank()) {
            String username = config.getUsername() != null && !config.getUsername().isBlank()
                    ? config.getUsername()
                    : "default";
            String credentials = username + ":" + config.getPassword();
            builder.header("Authorization", "Basic " + java.util.Base64.getEncoder()
                    .encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
        }
        return builder.build();
    }

    private String qualifiedTable() {
        VariableHistoryProperties.ClickHouse config = properties.getClickhouse();
        return config.getDatabase() + "." + config.getTable();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
