package com.ispf.server.application.budget;

import com.ispf.server.config.ApplicationExecutionBudgetProperties;
import com.ispf.server.config.ApplicationExecutionBudgetProperties.Mode;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApplicationExecutionBudgetsTest {

    /** About four million joined rows: well under a second, well over a millisecond. */
    private static final String MEDIUM_QUERY =
            "SELECT COUNT(*) FROM SYSTEM_RANGE(1, 2000) a, SYSTEM_RANGE(1, 2000) b";
    /** Ten billion joined rows: runs far longer than any test waits. */
    private static final String ENDLESS_QUERY =
            "SELECT COUNT(*) FROM SYSTEM_RANGE(1, 100000) a, SYSTEM_RANGE(1, 100000) b";
    private static final String TEN_ROWS = "SELECT X FROM SYSTEM_RANGE(1, 10)";

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private ExecutionBudgetRecorder recorder;
    private ApplicationExecutionBudgetProperties properties;
    private DriverManagerDataSource dataSource;
    private Connection connection;

    @BeforeEach
    void setUp() throws SQLException {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("meterRegistry", meterRegistry);
        recorder = new ExecutionBudgetRecorder(beans.getBeanProvider(MeterRegistry.class));
        properties = new ApplicationExecutionBudgetProperties();
        dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:budget-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        connection = dataSource.getConnection();
    }

    @AfterEach
    void tearDown() throws SQLException {
        connection.close();
    }

    @Test
    void defaultsAreWarnWithGenerousLimits() {
        assertThat(properties.getMode()).isEqualTo(Mode.WARN);
        assertThat(properties.getSqlStatementTimeout()).isEqualTo(Duration.ofSeconds(60));
        assertThat(properties.getSqlMaxRows()).isEqualTo(100_000);
        assertThat(properties.getFunctionTimeout()).isEqualTo(Duration.ofSeconds(120));
        assertThat(properties.getMaxConcurrentPerApp()).isEqualTo(32);
    }

    @Test
    void offModeLeavesConnectionsUntouched() {
        properties.setMode(Mode.OFF);
        ApplicationExecutionBudgets budgets = budgets();

        assertThat(budgets.budgetConnection(connection, "app_demo")).isSameAs(connection);
        assertThat(budgets.callFunction("demo", () -> "done")).isEqualTo("done");
        assertThat(recorder.totalExceeded()).isZero();
    }

    @Test
    void warnModeReportsSlowStatementButReturnsItsResult() {
        properties.setSqlStatementTimeout(Duration.ofMillis(1));
        JdbcTemplate jdbc = budgets().budgetTemplate(connection, "app_demo");

        Long count = jdbc.queryForObject(MEDIUM_QUERY, Long.class);

        assertThat(count).isEqualTo(4_000_000L);
        assertThat(recorder.totalExceeded()).isEqualTo(1);
        assertThat(counter("sql-statement-time", "warned", "sql")).isEqualTo(1.0);
    }

    @Test
    void warnModeReportsLargeResultButKeepsAllRows() {
        properties.setSqlMaxRows(3);
        JdbcTemplate jdbc = budgets().budgetTemplate(connection, "app_demo");

        List<Map<String, Object>> rows = jdbc.queryForList(TEN_ROWS);

        assertThat(rows).hasSize(10);
        assertThat(counter("sql-rows", "warned", "sql")).isEqualTo(1.0);
    }

    @Test
    void enforceModeCancelsStatementAtTimeout() {
        properties.setMode(Mode.ENFORCE);
        properties.setSqlStatementTimeout(Duration.ofSeconds(1));
        ApplicationExecutionBudgets budgets = budgets();
        JdbcTemplate jdbc = budgets.budgetTemplate(connection, "app_demo");

        long start = System.nanoTime();
        assertThatThrownBy(() -> call(() -> jdbc.queryForObject(ENDLESS_QUERY, Long.class)))
                .isInstanceOfSatisfying(ExecutionBudgetExceededException.class, ex -> {
                    assertThat(ex.budget()).isEqualTo(ExecutionBudget.SQL_STATEMENT_TIME);
                    assertThat(ex.scope()).isEqualTo("app_demo");
                    assertThat(ex.limit()).isEqualTo(1000L);
                });
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(20));
        assertThat(counter("sql-statement-time", "enforced", "sql")).isEqualTo(1.0);
    }

    @Test
    void enforcedTimeoutDoesNotStayOnThePooledSession() throws SQLException {
        properties.setMode(Mode.ENFORCE);
        properties.setSqlStatementTimeout(Duration.ofSeconds(7));
        budgets().budgetTemplate(connection, "app_demo").queryForObject("SELECT 1", Integer.class);

        try (var statement = connection.createStatement()) {
            assertThat(statement.getQueryTimeout()).isZero();
        }
        assertThat(new JdbcTemplate(new org.springframework.jdbc.datasource.SingleConnectionDataSource(connection, true))
                .queryForObject("SELECT SETTING_VALUE FROM INFORMATION_SCHEMA.SETTINGS"
                        + " WHERE SETTING_NAME = 'QUERY_TIMEOUT'", String.class))
                .isEqualTo("0");
    }

    @Test
    void enforceModeRefusesResultAboveRowBudget() {
        properties.setMode(Mode.ENFORCE);
        properties.setSqlMaxRows(3);
        JdbcTemplate jdbc = budgets().budgetTemplate(connection, "app_demo");

        assertThatThrownBy(() -> call(() -> jdbc.queryForList(TEN_ROWS)))
                .isInstanceOfSatisfying(ExecutionBudgetExceededException.class, ex -> {
                    assertThat(ex.budget()).isEqualTo(ExecutionBudget.SQL_ROWS);
                    assertThat(ex.limit()).isEqualTo(3L);
                    assertThat(ex.observed()).isEqualTo(4L);
                });
        assertThat(jdbc.queryForList("SELECT X FROM SYSTEM_RANGE(1, 3)")).hasSize(3);
    }

    @Test
    void enforceModeKeepsTighterRowCapOfTheCaller() {
        properties.setMode(Mode.ENFORCE);
        properties.setSqlMaxRows(100);
        JdbcTemplate jdbc = budgets().budgetTemplate(connection, "app_demo");
        jdbc.setMaxRows(4);

        assertThat(jdbc.queryForList(TEN_ROWS)).hasSize(4);
        assertThat(recorder.totalExceeded()).isZero();
    }

    @Test
    void exemptSqlIsNeverBudgeted() {
        properties.setMode(Mode.ENFORCE);
        properties.setSqlMaxRows(3);
        ApplicationExecutionBudgets budgets = budgets();

        List<Map<String, Object>> rows = ApplicationExecutionBudgets.exempt(() ->
                budgets.budgetTemplate(connection, "app_demo").queryForList(TEN_ROWS));

        assertThat(rows).hasSize(10);
        assertThat(budgets.budgetConnection(connection, "app_demo")).isNotSameAs(connection);
        ApplicationExecutionBudgets.exempt(() ->
                assertThat(budgets.budgetConnection(connection, "app_demo")).isSameAs(connection));
        assertThat(recorder.totalExceeded()).isZero();
    }

    @Test
    void platformTemplateUsesTheTransactionConnection() {
        properties.setMode(Mode.ENFORCE);
        properties.setSqlMaxRows(3);
        ApplicationExecutionBudgets budgets = budgets();
        JdbcTemplate platform = new JdbcTemplate(dataSource);
        platform.execute("CREATE TABLE budget_items (id INT)");
        TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));

        transaction.executeWithoutResult(status -> {
            JdbcTemplate budgeted = budgets.budgetPlatformTemplate(platform, "app_demo");
            budgeted.update("INSERT INTO budget_items (id) SELECT X FROM SYSTEM_RANGE(1, 2)");
            assertThat(platform.queryForObject("SELECT COUNT(*) FROM budget_items", Integer.class)).isEqualTo(2);
            assertThatThrownBy(() -> call(() -> budgeted.queryForList(TEN_ROWS)))
                    .isInstanceOf(ExecutionBudgetExceededException.class);
            status.setRollbackOnly();
        });

        assertThat(platform.queryForObject("SELECT COUNT(*) FROM budget_items", Integer.class)).isZero();
        properties.setMode(Mode.OFF);
        assertThat(budgets.budgetPlatformTemplate(platform, "app_demo")).isSameAs(platform);
    }

    @Test
    void warnModeReportsSlowFunctionButReturnsItsResult() {
        properties.setFunctionTimeout(Duration.ofMillis(20));
        ApplicationExecutionBudgets budgets = budgets();

        String result = budgets.callFunction("demo", () -> {
            sleep(80);
            ApplicationExecutionBudgets.checkpoint();
            return "done";
        });

        assertThat(result).isEqualTo("done");
        assertThat(counter("function-time", "warned", "function")).isEqualTo(1.0);
    }

    @Test
    void enforceModeStopsFunctionAtNextStep() {
        properties.setMode(Mode.ENFORCE);
        properties.setFunctionTimeout(Duration.ofMillis(20));
        ApplicationExecutionBudgets budgets = budgets();
        int[] stepsRun = {0};

        assertThatThrownBy(() -> budgets.callFunction("demo", () -> {
            for (int step = 0; step < 5; step++) {
                ApplicationExecutionBudgets.checkpoint();
                stepsRun[0]++;
                sleep(30);
            }
            return "done";
        })).isInstanceOfSatisfying(ExecutionBudgetExceededException.class,
                ex -> assertThat(ex.budget()).isEqualTo(ExecutionBudget.FUNCTION_TIME));

        assertThat(stepsRun[0]).isEqualTo(1);
        assertThat(counter("function-time", "enforced", "function")).isEqualTo(1.0);
    }

    @Test
    void enforceModeKeepsResultOfFunctionThatFinishedLate() {
        properties.setMode(Mode.ENFORCE);
        properties.setFunctionTimeout(Duration.ofMillis(20));
        ApplicationExecutionBudgets budgets = budgets();

        String result = budgets.callFunction("demo", () -> {
            sleep(60);
            return "done";
        });

        assertThat(result).isEqualTo("done");
        assertThat(counter("function-time", "warned", "function")).isEqualTo(1.0);
        assertThat(counter("function-time", "enforced", "function")).isZero();
    }

    @Test
    void enforceModeBoundsFunctionSqlByRemainingFunctionTime() {
        properties.setMode(Mode.ENFORCE);
        properties.setSqlStatementTimeout(Duration.ofSeconds(60));
        properties.setFunctionTimeout(Duration.ofSeconds(1));
        ApplicationExecutionBudgets budgets = budgets();
        JdbcTemplate jdbc = budgets.budgetTemplate(connection, "app_demo");

        assertThatThrownBy(() -> budgets.callFunction("demo", () -> jdbc.queryForObject(ENDLESS_QUERY, Long.class)))
                .isInstanceOfSatisfying(ExecutionBudgetExceededException.class, ex -> {
                    assertThat(ex.budget()).isEqualTo(ExecutionBudget.FUNCTION_TIME);
                    assertThat(ex.scope()).isEqualTo("demo");
                });
        assertThat(counter("function-time", "enforced", "function")).isEqualTo(1.0);
    }

    @Test
    void nestedCallsShareTheOutermostBudget() {
        properties.setMode(Mode.ENFORCE);
        properties.setFunctionTimeout(Duration.ofMillis(20));
        properties.setMaxConcurrentPerApp(1);
        ApplicationExecutionBudgets budgets = budgets();

        assertThatThrownBy(() -> budgets.callFunction("demo", () -> {
            sleep(40);
            return budgets.callFunction("demo", () -> {
                ApplicationExecutionBudgets.checkpoint();
                return "inner";
            });
        })).isInstanceOfSatisfying(ExecutionBudgetExceededException.class,
                ex -> assertThat(ex.budget()).isEqualTo(ExecutionBudget.FUNCTION_TIME));
    }

    @Test
    void concurrencyCapWarnsOrRefusesByMode() throws Exception {
        properties.setMaxConcurrentPerApp(1);
        assertThat(runWhileAnotherCallHoldsTheSlot(budgets())).isEqualTo("second");
        assertThat(counter("concurrency", "warned", "function")).isEqualTo(1.0);

        properties.setMode(Mode.ENFORCE);
        ApplicationExecutionBudgets enforcing = budgets();
        assertThatThrownBy(() -> runWhileAnotherCallHoldsTheSlot(enforcing))
                .isInstanceOfSatisfying(ExecutionBudgetExceededException.class,
                        ex -> assertThat(ex.budget()).isEqualTo(ExecutionBudget.CONCURRENCY));
        assertThat(counter("concurrency", "enforced", "function")).isEqualTo(1.0);
        assertThat(enforcing.callFunction("demo", () -> "after")).isEqualTo("after");
        assertThat(enforcing.callFunction("other", () -> "other app")).isEqualTo("other app");
    }

    @Test
    void concurrencyCountersLeaveWhenTheLastCallEnds() throws Exception {
        properties.setMaxConcurrentPerApp(1);
        ApplicationExecutionBudgets budgets = budgets();

        for (int i = 0; i < 100; i++) {
            String objectPath = "root.platform.devices.device-" + i;
            budgets.callFunction(objectPath, () -> "done");
            assertThatThrownBy(() -> budgets.callFunction(objectPath, () -> {
                throw new IllegalStateException("script failed");
            })).isInstanceOf(IllegalStateException.class);
        }
        assertThat(budgets.scopesRunning()).isZero();

        properties.setMode(Mode.ENFORCE);
        ApplicationExecutionBudgets enforcing = budgets();
        assertThatThrownBy(() -> runWhileAnotherCallHoldsTheSlot(enforcing))
                .isInstanceOf(ExecutionBudgetExceededException.class);
        assertThat(enforcing.scopesRunning()).isZero();
    }

    @Test
    void platformTemplateKeepsTheTransactionTimeout() {
        properties.setSqlStatementTimeout(Duration.ofSeconds(60));
        JdbcTemplate platform = new JdbcTemplate(dataSource);
        TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transaction.setTimeout(1);

        for (Mode mode : List.of(Mode.WARN, Mode.ENFORCE)) {
            properties.setMode(mode);
            ApplicationExecutionBudgets budgets = budgets();
            long start = System.nanoTime();

            assertThatThrownBy(() -> transaction.executeWithoutResult(status -> call(() ->
                    budgets.budgetPlatformTemplate(platform, "app_demo").queryForObject(ENDLESS_QUERY, Long.class))))
                    .isInstanceOf(DataAccessException.class);

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(20));
        }
        assertThat(recorder.totalExceeded()).isZero();
    }

    @Test
    void unwrapAndGeneratedKeysStayBudgeted() throws SQLException {
        properties.setMode(Mode.ENFORCE);
        properties.setSqlMaxRows(3);
        Connection budgeted = budgets().budgetConnection(connection, "app_demo");
        try (Statement statement = budgeted.createStatement()) {
            statement.execute("CREATE TABLE budget_keys (id INT AUTO_INCREMENT PRIMARY KEY, v INT)");
            statement.executeUpdate("INSERT INTO budget_keys (v) VALUES (1)", Statement.RETURN_GENERATED_KEYS);

            assertThat(budgeted.unwrap(Connection.class)).isSameAs(budgeted);
            assertThat(statement.unwrap(Statement.class)).isSameAs(statement);
            try (ResultSet keys = statement.getGeneratedKeys()) {
                assertThat(Proxy.isProxyClass(keys.getClass())).isTrue();
                assertThat(keys.getStatement()).isSameAs(statement);
            }
            try (ResultSet rows = statement.executeQuery(TEN_ROWS)) {
                assertThat(rows.getStatement()).isSameAs(statement);
                assertThat(rows.unwrap(ResultSet.class)).isSameAs(rows);
                assertThatThrownBy(() -> {
                    while (rows.next()) {
                        // drain
                    }
                }).isInstanceOf(ExecutionBudgetSqlException.class);
            }
        }
    }

    @Test
    void sweepReportsFunctionThatIsStillRunning() throws Exception {
        properties.setFunctionTimeout(Duration.ofMillis(10));
        ApplicationExecutionBudgets budgets = budgets();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<String> running = executor.submit(() -> budgets.callFunction("demo", () -> {
                started.countDown();
                await(release);
                return "done";
            }));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            sleep(30);

            budgets.reportOverdue();
            budgets.reportOverdue();
            assertThat(counter("function-time", "warned", "function")).isEqualTo(1.0);

            release.countDown();
            assertThat(running.get(5, TimeUnit.SECONDS)).isEqualTo("done");
            assertThat(counter("function-time", "warned", "function")).isEqualTo(1.0);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private String runWhileAnotherCallHoldsTheSlot(ApplicationExecutionBudgets budgets) throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<String> first = executor.submit(() -> budgets.callFunction("demo", () -> {
                holding.countDown();
                await(release);
                return "first";
            }));
            assertThat(holding.await(5, TimeUnit.SECONDS)).isTrue();
            try {
                return budgets.callFunction("demo", () -> "second");
            } finally {
                release.countDown();
                assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("first");
            }
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private ApplicationExecutionBudgets budgets() {
        return new ApplicationExecutionBudgets(properties, recorder);
    }

    private double counter(String budget, String action, String source) {
        var counter = meterRegistry.find(ExecutionBudgetRecorder.METRIC)
                .tag("budget", budget)
                .tag("action", action)
                .tag("source", source)
                .counter();
        return counter == null ? 0.0 : counter.count();
    }

    private static <T> T call(java.util.function.Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException ex) {
            throw ApplicationExecutionBudgets.translate(ex);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
