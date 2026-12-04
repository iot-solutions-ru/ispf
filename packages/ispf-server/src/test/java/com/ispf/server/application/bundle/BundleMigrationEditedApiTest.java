package com.ispf.server.application.bundle;

import com.ispf.server.application.data.ApplicationDataStore;
import com.ispf.server.migration.MigrationLedger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BundleMigrationEditedApiTest {

    private static final String ORIGINAL = "CREATE TABLE mig_edited_item (id INT PRIMARY KEY)";
    private static final String EDITED = "CREATE TABLE mig_edited_item (id INT PRIMARY KEY, note VARCHAR(8))";
    private static final String ADDED = "CREATE TABLE mig_edited_extra (id INT PRIMARY KEY)";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationDataStore applicationDataStore;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void validateDryRunAndDeployRejectAnEditedMigrationWithoutChangingTheLedger() throws Exception {
        String appId = "migedited";
        String schema = "app_migedited";

        mockMvc.perform(post("/api/v1/applications/" + appId + "/bundle/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(schema, ORIGINAL, null, null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"))
                .andExpect(jsonPath("$.errors").isEmpty());

        mockMvc.perform(post("/api/v1/applications/" + appId + "/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(schema, ORIGINAL, null, null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"));
        assertEquals(MigrationLedger.checksum(ORIGINAL), applicationDataStore.appliedMigrationChecksum(appId, "init"));
        assertEquals(1, tableCount(schema, "mig_edited_item"));

        mockMvc.perform(post("/api/v1/applications/" + appId + "/bundle/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(schema, ORIGINAL, null, null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"));

        mockMvc.perform(post("/api/v1/applications/" + appId + "/bundle/validate")
                        .param("dryRun", "true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(schema, EDITED, null, null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ERROR"))
                .andExpect(jsonPath("$.errors", hasItem(containsString("MIGRATION_EDITED"))))
                .andExpect(jsonPath("$.errors", hasItem(containsString(
                        "Applied migration init was edited; add a new script id instead of changing it"))));

        mockMvc.perform(post("/api/v1/applications/" + appId + "/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(schema, EDITED, null, null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value("ERROR"))
                .andExpect(jsonPath("$.deployed").value(false))
                .andExpect(jsonPath("$.errors", hasItem(containsString("MIGRATION_EDITED"))));

        assertEquals(MigrationLedger.checksum(ORIGINAL), applicationDataStore.appliedMigrationChecksum(appId, "init"));
        assertFalse(applicationDataStore.isMigrationApplied(appId, "1.0.0", "v2"));
        assertEquals(1, tableCount(schema, "mig_edited_item"));
        assertEquals(0, columnCount(schema, "mig_edited_item", "note"));

        mockMvc.perform(post("/api/v1/applications/" + appId + "/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(schema, ORIGINAL, "v2", ADDED)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"));
        assertEquals(MigrationLedger.checksum(ORIGINAL), applicationDataStore.appliedMigrationChecksum(appId, "init"));
        assertEquals(MigrationLedger.checksum(ADDED), applicationDataStore.appliedMigrationChecksum(appId, "v2"));
        assertEquals(1, tableCount(schema, "mig_edited_extra"));
    }

    private static String body(String schema, String initSql, String extraId, String extraSql) {
        String extra = extraId == null
                ? ""
                : ", {\"id\": \"" + extraId + "\", \"sql\": \"" + extraSql + "\"}";
        return """
                {
                  "version": "1.0.0",
                  "displayName": "Edited migration",
                  "schemaName": "%s",
                  "migrations": [
                    {"id": "init", "sql": "%s"}%s
                  ]
                }
                """.formatted(schema, initSql, extra);
    }

    private int tableCount(String schema, String table) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE LOWER(table_schema) = ? AND LOWER(table_name) = ?
                """, Integer.class, schema, table);
        return count != null ? count : 0;
    }

    private int columnCount(String schema, String table, String column) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE LOWER(table_schema) = ? AND LOWER(table_name) = ? AND LOWER(column_name) = ?
                """, Integer.class, schema, table, column);
        return count != null ? count : 0;
    }
}
