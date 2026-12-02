package com.ispf.server.application.budget;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static com.ispf.server.application.budget.ExecutionBudgetApiSupport.deploy;
import static com.ispf.server.application.budget.ExecutionBudgetApiSupport.invoke;
import static com.ispf.server.application.budget.ExecutionBudgetApiSupport.migrate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Warn mode (the default) over HTTP with tiny limits: every budget is exceeded, every call still succeeds, and
 * the exceedances show up in the metric.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "ispf.applications.execution-budgets.sql-max-rows=5",
        "ispf.applications.execution-budgets.sql-statement-timeout=1ns",
        "ispf.applications.execution-budgets.function-timeout=1ns"
})
class ExecutionBudgetWarnApiTest {

    private static final String APP_ID = "budgetwarn";
    private static boolean deployed;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ExecutionBudgetRecorder recorder;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private ApplicationExecutionBudgets budgets;

    @BeforeEach
    void deployOnce() throws Exception {
        if (!deployed) {
            deploy(mockMvc, APP_ID);
            deployed = true;
        }
    }

    @Test
    void warnIsTheDefaultMode() {
        assertThat(budgets.mode()).isEqualTo(com.ispf.server.config.ApplicationExecutionBudgetProperties.Mode.WARN);
    }

    @Test
    void functionAboveEveryBudgetStillReturnsAllRows() throws Exception {
        double rowsBefore = count("sql-rows");
        double statementBefore = count("sql-statement-time");
        double functionBefore = count("function-time");

        invoke(mockMvc, APP_ID + "_all")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error_code").value("OK"))
                .andExpect(jsonPath("$.result.rows", hasSize(10)));

        assertThat(count("sql-rows")).isGreaterThan(rowsBefore);
        assertThat(count("sql-statement-time")).isGreaterThan(statementBefore);
        assertThat(count("function-time")).isGreaterThan(functionBefore);
    }

    @Test
    void migrationsAreNotMeasured() throws Exception {
        long before = recorder.totalExceeded();

        migrate(mockMvc, APP_ID, "budget_more_items",
                "CREATE TABLE budget_more (id INT); INSERT INTO budget_more (id) SELECT * FROM SYSTEM_RANGE(1, 50000);")
                .andExpect(status().isOk());

        assertThat(recorder.totalExceeded()).isEqualTo(before);
    }

    private double count(String budget) {
        return meterRegistry.find(ExecutionBudgetRecorder.METRIC)
                .tag("budget", budget)
                .tag("action", "warned")
                .tag("source", "function")
                .counters()
                .stream()
                .mapToDouble(Counter::count)
                .sum();
    }
}
