package com.ispf.server.report;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class ReportApiTest {

    private static final String PACKAGE_ID = "platform-test";
    private static final String DATA_SOURCE_PATH = "root.platform.data-sources.platform-test";
    private static final String REPORT_PATH = "root.platform.reports.platform-test-report";
    private static final String MIGRATION_PATH = "root.platform.migrations.platform_item";

    @Autowired
    private MockMvc mockMvc;

    @BeforeEach
    void ensureDataSourceAndSchema() throws Exception {
        mockMvc.perform(post("/api/v1/platform/packages/import")
                        .param("packageId", PACKAGE_ID)
                        .header("X-ISPF-Role", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "version": "1.0.0",
                                  "displayName": "Platform Test",
                                  "schemaName": "app_platform_test",
                                  "migrations": [
                                    {
                                      "id": "platform_item",
                                      "sql": "CREATE TABLE IF NOT EXISTS platform_item (id UUID PRIMARY KEY, item_code VARCHAR(64) NOT NULL, status VARCHAR(32) NOT NULL);"
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/migrations/by-path/apply")
                        .header("X-ISPF-Role", "admin")
                        .param("path", MIGRATION_PATH))
                .andExpect(status().isOk());
    }

    @Test
    @org.springframework.security.test.context.support.WithMockUser(roles = "admin")
    void createSaveRunReportByPath() throws Exception {
        mockMvc.perform(post("/api/v1/objects")
                        .header("X-ISPF-Role", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.reports",
                                  "name": "platform-test-report",
                                  "type": "REPORT",
                                  "displayName": "Platform Test Report",
                                  "templateId": "report-v1"
                                }
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/v1/reports/by-path/definition")
                        .header("X-ISPF-Role", "admin")
                        .param("path", REPORT_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Platform Test Report",
                                  "dataSourcePath": "%s",
                                  "query": "SELECT item_code FROM platform_item",
                                  "parameters": [],
                                  "columns": [{ "field": "item_code", "label": "Code" }],
                                  "maxRows": 100,
                                  "refreshIntervalMs": 5000
                                }
                                """.formatted(DATA_SOURCE_PATH)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.path").value(REPORT_PATH))
                .andExpect(jsonPath("$.dataSourcePath").value(DATA_SOURCE_PATH));

        mockMvc.perform(post("/api/v1/reports/by-path/preview")
                        .header("X-ISPF-Role", "admin")
                        .param("path", REPORT_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sql":{"title":"Draft",
                                 "query":"SELECT 1 AS reading FROM SYSTEM_RANGE(1, 125)",
                                 "parameters":[],"columns":[{"field":"reading","label":"Reading"}],"maxRows":200}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Draft"))
                .andExpect(jsonPath("$.rowCount").value(100))
                .andExpect(jsonPath("$.truncated").value(true));

        mockMvc.perform(post("/api/v1/reports/by-path/preview")
                        .header("X-ISPF-Role", "admin")
                        .param("path", REPORT_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tree":{"title":"Tree draft","devicePathPattern":"root.devices.*",
                                 "variableName":"temperature","columns":[{"field":"value","label":"Value"}]}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reportType").value("tree-variables"));

        mockMvc.perform(get("/api/v1/reports/by-path")
                        .header("X-ISPF-Role", "admin")
                        .param("path", REPORT_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Platform Test Report"))
                .andExpect(jsonPath("$.query").value("SELECT item_code FROM platform_item"));

        mockMvc.perform(post("/api/v1/reports/by-path/preview")
                        .header("X-ISPF-Role", "admin")
                        .param("path", REPORT_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/reports/by-path/run")
                        .header("X-ISPF-Role", "operator")
                        .param("path", REPORT_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rowCount").exists());

        mockMvc.perform(put("/api/v1/reports/by-path/tree-variables-definition")
                        .header("X-ISPF-Role", "admin").param("path", REPORT_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Tree","devicePathPattern":"root.devices.*",
                                 "variableName":"temperature","columns":[{"field":"value","label":"Value"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reportType").value("tree-variables"));
        mockMvc.perform(put("/api/v1/reports/by-path/definition")
                        .header("X-ISPF-Role", "admin").param("path", REPORT_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"SQL","dataSourcePath":"%s","query":"SELECT 7 AS reading",
                                 "columns":[{"field":"reading","label":"Reading"}]}
                                """.formatted(DATA_SOURCE_PATH)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/reports/by-path/run")
                        .header("X-ISPF-Role", "admin").param("path", REPORT_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].reading").value(7));

        mockMvc.perform(get("/api/v1/objects")
                        .header("X-ISPF-Role", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].path", hasItem(REPORT_PATH)));
    }

    @Test
    void spreadsheetExportFallsBackWithoutTemplate() throws Exception {
        mockMvc.perform(post("/api/v1/objects")
                        .header("X-ISPF-Role", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.reports",
                                  "name": "spreadsheet-export-test",
                                  "type": "REPORT",
                                  "displayName": "Spreadsheet Export Test",
                                  "templateId": "report-v1"
                                }
                                """))
                .andExpect(status().isOk());

        String path = "root.platform.reports.spreadsheet-export-test";
        mockMvc.perform(put("/api/v1/reports/by-path/definition")
                        .header("X-ISPF-Role", "admin")
                        .param("path", path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Spreadsheet Export Test",
                                  "dataSourcePath": "%s",
                                  "query": "SELECT item_code FROM platform_item",
                                  "parameters": [],
                                  "columns": [{ "field": "item_code", "label": "Code" }],
                                  "maxRows": 100
                                }
                                """.formatted(DATA_SOURCE_PATH)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/reports/by-path/export")
                        .header("X-ISPF-Role", "operator")
                        .param("path", path)
                        .param("format", "xlsx"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("spreadsheetml")));

        mockMvc.perform(get("/api/v1/reports/by-path/export")
                        .header("X-ISPF-Role", "operator")
                        .param("path", path)
                        .param("format", "pdf"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void uploadTemplateAndExportXlsx() throws Exception {
        mockMvc.perform(post("/api/v1/objects")
                        .header("X-ISPF-Role", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.reports",
                                  "name": "spreadsheet-template-test",
                                  "type": "REPORT",
                                  "displayName": "Spreadsheet Template Test",
                                  "templateId": "report-v1"
                                }
                                """))
                .andExpect(status().isOk());

        String path = "root.platform.reports.spreadsheet-template-test";
        mockMvc.perform(put("/api/v1/reports/by-path/definition")
                        .header("X-ISPF-Role", "admin")
                        .param("path", path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Spreadsheet Template Test",
                                  "dataSourcePath": "%s",
                                  "query": "SELECT item_code FROM platform_item",
                                  "parameters": [],
                                  "columns": [{ "field": "item_code", "label": "Code" }],
                                  "maxRows": 100
                                }
                                """.formatted(DATA_SOURCE_PATH)))
                .andExpect(status().isOk());

        var strictFile = new MockMultipartFile("file", "form.xls", "application/vnd.ms-excel",
                ReportTemplateTestHelper.band("${Band1.ITEM_CODE}"));
        mockMvc.perform(multipart("/api/v1/reports/by-path/template").file(strictFile)
                        .param("path", path).param("format", "xls").param("strict", "true")
                        .header("X-ISPF-Role", "admin"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.strictTemplate").value(true));
        mockMvc.perform(put("/api/v1/reports/by-path/definition")
                        .header("X-ISPF-Role", "admin")
                        .param("path", path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Incompatible columns",
                                  "dataSourcePath": "%s",
                                  "query": "SELECT item_code AS other FROM platform_item",
                                  "columns": [{ "field": "other", "label": "Other" }]
                                }
                                """.formatted(DATA_SOURCE_PATH)))
                .andExpect(status().isBadRequest())
                .andExpect(result -> assertTrue(result.getResponse().getContentAsString().contains("ITEM_CODE")));
        var wrong = new MockMultipartFile("file", "bad.xls", "application/vnd.ms-excel",
                ReportTemplateTestHelper.band("${Band1.UNKNOWN}"));
        mockMvc.perform(multipart("/api/v1/reports/by-path/template").file(wrong)
                        .param("path", path).param("format", "xls").header("X-ISPF-Role", "admin"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/reports/by-path/template")
                        .param("path", path).header("X-ISPF-Role", "admin"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .bytes(strictFile.getBytes()));

        byte[] template = ReportTemplateTestHelper.smokeTestTemplate();
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "report.xls",
                "application/vnd.ms-excel",
                template
        );

        mockMvc.perform(multipart("/api/v1/reports/by-path/template")
                        .file(file)
                        .param("strict", "false")
                        .param("path", path)
                        .param("format", "xls")
                        .header("X-ISPF-Role", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasTemplate").value(true))
                .andExpect(jsonPath("$.templateFormat").value("xls"));

        mockMvc.perform(get("/api/v1/reports/by-path/template")
                        .header("X-ISPF-Role", "admin")
                        .param("path", path))
                .andExpect(status().isOk())
                .andExpect(header().exists("Content-Disposition"));

        mockMvc.perform(get("/api/v1/reports/by-path/export")
                        .header("X-ISPF-Role", "operator")
                        .param("path", path)
                        .param("format", "xls"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/vnd.ms-excel"))
                .andExpect(result -> assertTrue(result.getResponse().getContentAsByteArray().length > 0));

        mockMvc.perform(delete("/api/v1/reports/by-path/template")
                        .header("X-ISPF-Role", "admin")
                        .param("path", path))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasTemplate").value(false));
    }

    @Test
    void runAndExportUseDefaultParametersWhenRequestOmitsThem() throws Exception {
        String path = "root.platform.reports.platform-test-filtered";
        mockMvc.perform(post("/api/v1/objects")
                        .header("X-ISPF-Role", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentPath": "root.platform.reports",
                                  "name": "platform-test-filtered",
                                  "type": "REPORT",
                                  "displayName": "Platform Test Filtered",
                                  "templateId": "report-v1"
                                }
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/v1/reports/by-path/definition")
                        .header("X-ISPF-Role", "admin")
                        .param("path", path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Platform Test Filtered",
                                  "dataSourcePath": "%s",
                                  "query": "SELECT item_code FROM platform_item WHERE (? = '' OR item_code = ?)",
                                  "parameters": ["itemCode"],
                                  "columns": [{ "field": "item_code", "label": "Code" }],
                                  "defaultParameters": { "itemCode": "" },
                                  "maxRows": 100
                                }
                                """.formatted(DATA_SOURCE_PATH)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/reports/by-path/run")
                        .header("X-ISPF-Role", "operator")
                        .param("path", path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rowCount").exists());

        mockMvc.perform(get("/api/v1/reports/by-path/export")
                        .header("X-ISPF-Role", "operator")
                        .param("path", path)
                        .param("format", "csv"))
                .andExpect(status().isOk());
    }
}
