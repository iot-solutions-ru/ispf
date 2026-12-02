package com.ispf.server.application.budget;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Deploys a small application whose script functions read ten rows, three rows, or run an endless query, and whose
 * reports read the ten rows with {@code maxRows} 3 ({@code <appId>-capped}) and 1000 ({@code <appId>-wide}).
 */
final class ExecutionBudgetApiSupport {

    static final String DEMO_DEVICE = "root.platform.devices.demo-sensor-01";
    /** About 10^8 joined rows: a few seconds on H2. */
    static final String SLOW_SQL =
            "SELECT COUNT(*) AS c FROM SYSTEM_RANGE(1, 10000) a, SYSTEM_RANGE(1, 10000) b";
    static final String ENDLESS_SQL =
            "SELECT COUNT(*) AS c FROM SYSTEM_RANGE(1, 100000) a, SYSTEM_RANGE(1, 100000) b";

    private ExecutionBudgetApiSupport() {
    }

    static void deploy(MockMvc mockMvc, String appId) throws Exception {
        mockMvc.perform(post("/api/v1/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"appId": "%s", "displayName": "Budget test", "tablePrefix": ""}
                                """.formatted(appId)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/applications/%s/deploy".formatted(appId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version": "1.0.0",
                                  "migrations": [
                                    {
                                      "id": "budget_items",
                                      "sql": "CREATE TABLE budget_item (id INT PRIMARY KEY); INSERT INTO budget_item (id) SELECT * FROM SYSTEM_RANGE(1, 10);"
                                    }
                                  ],
                                  "functions": [
                                    %s,
                                    %s,
                                    %s
                                  ],
                                  "reports": [
                                    %s,
                                    %s
                                  ]
                                }
                                """.formatted(
                                listFunction(appId + "_all", "SELECT id AS id FROM budget_item ORDER BY id"),
                                listFunction(appId + "_few", "SELECT id AS id FROM budget_item WHERE id <= 3 ORDER BY id"),
                                listFunction(appId + "_endless", ENDLESS_SQL.replace("COUNT(*) AS c", "COUNT(*) AS id")),
                                report(appId + "-capped", 3),
                                report(appId + "-wide", 1000)
                        )))
                .andExpect(status().isOk());
    }

    static ResultActions invoke(MockMvc mockMvc, String functionName) throws Exception {
        return mockMvc.perform(post("/api/v1/bff/invoke")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "objectPath": "%s",
                          "functionName": "%s",
                          "input": { "schema": { "name": "in", "fields": [] }, "rows": [{}] }
                        }
                        """.formatted(DEMO_DEVICE, functionName)));
    }

    static ResultActions runReport(MockMvc mockMvc, String appId, String reportId) throws Exception {
        return mockMvc.perform(post("/api/v1/applications/%s/reports/%s/run".formatted(appId, reportId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"parameters\": {}}"));
    }

    static ResultActions migrate(MockMvc mockMvc, String appId, String scriptId, String sql) throws Exception {
        return mockMvc.perform(post("/api/v1/applications/%s/data/migrate".formatted(appId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"version": "1.0.1", "scripts": [{"id": "%s", "sql": "%s"}]}
                        """.formatted(scriptId, sql)));
    }

    private static String report(String reportId, int maxRows) {
        return """
                {
                  "reportId": "%s",
                  "title": "Budget items",
                  "query": "SELECT id FROM budget_item ORDER BY id",
                  "parameters": [],
                  "columns": [{ "field": "id", "label": "Id" }],
                  "maxRows": %d
                }
                """.formatted(reportId, maxRows);
    }

    private static String listFunction(String name, String sql) {
        return """
                {
                  "objectPath": "%s",
                  "functionName": "%s",
                  "version": "1",
                  "descriptor": {
                    "inputSchema": { "name": "in", "fields": [] },
                    "outputSchema": {
                      "name": "out",
                      "fields": [
                        {"name": "error_code", "type": "STRING"},
                        {
                          "name": "rows",
                          "type": "RECORD_LIST",
                          "nestedSchema": { "name": "item_row", "fields": [{"name": "id", "type": "LONG"}] }
                        }
                      ]
                    }
                  },
                  "source": {
                    "type": "script",
                    "body": "{\\"steps\\":[{\\"type\\":\\"selectMany\\",\\"var\\":\\"items\\",\\"sql\\":\\"%s\\"},{\\"type\\":\\"return\\",\\"fields\\":{\\"error_code\\":\\"OK\\",\\"rows\\":\\"${items}\\"}}]}"
                  }
                }
                """.formatted(DEMO_DEVICE, name, sql);
    }
}
