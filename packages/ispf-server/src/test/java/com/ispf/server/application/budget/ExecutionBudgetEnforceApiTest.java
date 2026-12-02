package com.ispf.server.application.budget;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static com.ispf.server.application.budget.ExecutionBudgetApiSupport.SLOW_SQL;
import static com.ispf.server.application.budget.ExecutionBudgetApiSupport.deploy;
import static com.ispf.server.application.budget.ExecutionBudgetApiSupport.invoke;
import static com.ispf.server.application.budget.ExecutionBudgetApiSupport.migrate;
import static com.ispf.server.application.budget.ExecutionBudgetApiSupport.runReport;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Enforce mode over HTTP: application SQL above a budget is stopped, reports truncate, migrations are untouched. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "ispf.applications.execution-budgets.mode=enforce",
        "ispf.applications.execution-budgets.sql-max-rows=5",
        "ispf.applications.execution-budgets.sql-statement-timeout=1s",
        "ispf.applications.execution-budgets.function-timeout=60s"
})
class ExecutionBudgetEnforceApiTest {

    private static final String APP_ID = "budgetenforce";
    private static boolean deployed;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ExecutionBudgetRecorder recorder;

    @BeforeEach
    void deployOnce() throws Exception {
        if (!deployed) {
            deploy(mockMvc, APP_ID);
            deployed = true;
        }
    }

    @Test
    void queryAboveRowBudgetIsRefusedWith422() throws Exception {
        invoke(mockMvc, APP_ID + "_all")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.title").value("Execution budget exceeded"))
                .andExpect(jsonPath("$.budget").value("sql-rows"))
                .andExpect(jsonPath("$.limit").value(5));

        invoke(mockMvc, APP_ID + "_few")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error_code").value("OK"))
                .andExpect(jsonPath("$.result.rows", hasSize(3)));
    }

    @Test
    void reportsTruncateInsteadOfFailing() throws Exception {
        long before = recorder.totalExceeded();

        runReport(mockMvc, APP_ID, APP_ID + "-capped")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rowCount").value(3))
                .andExpect(jsonPath("$.truncated").value(true));
        runReport(mockMvc, APP_ID, APP_ID + "-wide")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rowCount").value(5))
                .andExpect(jsonPath("$.truncated").value(true));

        assertThat(recorder.totalExceeded()).isEqualTo(before);
    }

    @Test
    void statementAboveTimeIsCancelledWith503() throws Exception {
        long before = recorder.totalExceeded();

        invoke(mockMvc, APP_ID + "_endless")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.budget").value("sql-statement-time"))
                .andExpect(jsonPath("$.limit").value(1000));

        assertThat(recorder.totalExceeded()).isGreaterThan(before);
    }

    @Test
    void migrationIsNotBoundByStatementTimeout() throws Exception {
        long before = recorder.totalExceeded();

        migrate(mockMvc, APP_ID, "budget_slow_ctas", "CREATE TABLE budget_slow AS " + SLOW_SQL)
                .andExpect(status().isOk());

        assertThat(recorder.totalExceeded()).isEqualTo(before);
    }
}
