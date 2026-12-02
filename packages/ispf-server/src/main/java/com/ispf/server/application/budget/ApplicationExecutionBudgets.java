package com.ispf.server.application.budget;

import com.ispf.server.config.ApplicationExecutionBudgetProperties;
import com.ispf.server.config.ApplicationExecutionBudgetProperties.Mode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Execution budgets for application code ({@code ispf.applications.execution-budgets}).
 * <ul>
 *   <li>Run-time SQL in an application schema runs on connections from {@link #budgetConnection} that time each
 *   statement and count the rows it returns. In enforce mode they also set a JDBC query timeout and a row cap.</li>
 *   <li>Script functions run through {@link #callFunction}, which times the whole call (nested calls included)
 *   and caps how many calls of one application run at once. {@link #checkpoint()} stops an overdue function
 *   between script steps in enforce mode.</li>
 * </ul>
 * Migrations, seeds and test fixtures run inside {@link #exempt} and are never budgeted.
 */
@Component
public class ApplicationExecutionBudgets {

    private static final ThreadLocal<FunctionRun> ACTIVE_FUNCTION = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> EXEMPT = new ThreadLocal<>();

    private final ApplicationExecutionBudgetProperties properties;
    private final ExecutionBudgetRecorder recorder;
    /** Calls running per scope; a scope leaves the map when its last call ends, so object paths do not pile up. */
    private final ConcurrentHashMap<String, Integer> runningByScope = new ConcurrentHashMap<>();
    private final Set<InFlight> inFlight = ConcurrentHashMap.newKeySet();

    public ApplicationExecutionBudgets(ApplicationExecutionBudgetProperties properties, ExecutionBudgetRecorder recorder) {
        this.properties = properties;
        this.recorder = recorder;
        recorder.setLogInterval(properties.getLogInterval());
    }

    public Mode mode() {
        return properties.getMode();
    }

    /** Runs deploy-time SQL (migrations, seeds, test fixtures) without budgets. */
    public static <T> T exempt(Supplier<T> work) {
        Boolean previous = EXEMPT.get();
        EXEMPT.set(Boolean.TRUE);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                EXEMPT.remove();
            } else {
                EXEMPT.set(previous);
            }
        }
    }

    public static void exempt(Runnable work) {
        exempt(() -> {
            work.run();
            return null;
        });
    }

    /**
     * Stops the current script function in enforce mode once its time budget is spent. Called between script
     * steps; a no-op outside {@link #callFunction}.
     */
    public static void checkpoint() {
        FunctionRun run = ACTIVE_FUNCTION.get();
        if (run != null) {
            run.owner.checkDeadline(run);
        }
    }

    /**
     * Runs a top-level script function under the function time budget and the per-application concurrency cap.
     * Nested calls join the budget of the outermost call on this thread.
     */
    public <T> T callFunction(String scope, Supplier<T> work) {
        if (mode() == Mode.OFF || ACTIVE_FUNCTION.get() != null) {
            return work.get();
        }
        String resolvedScope = scope == null || scope.isBlank() ? "unknown" : scope;
        boolean slotHeld = acquireSlot(resolvedScope);
        long timeoutNanos = properties.getFunctionTimeout().toNanos();
        FunctionRun run = new FunctionRun(this, resolvedScope, System.nanoTime(), timeoutNanos);
        if (timeoutNanos > 0) {
            inFlight.add(run);
        }
        ACTIVE_FUNCTION.set(run);
        T result;
        try {
            result = work.get();
        } catch (RuntimeException ex) {
            throw translate(ex);
        } finally {
            ACTIVE_FUNCTION.remove();
            inFlight.remove(run);
            if (slotHeld) {
                releaseSlot(resolvedScope);
            }
        }
        finishFunction(run);
        return result;
    }

    /**
     * Wraps a connection to an application schema for run-time SQL. Returns {@code connection} itself when
     * budgets are off or the caller is {@link #exempt}.
     */
    public Connection budgetConnection(Connection connection, String schemaName) {
        if (!applies()) {
            return connection;
        }
        return BudgetedJdbc.connection(connection, this, schemaName, connection::close);
    }

    /**
     * A template for run-time SQL on the platform connection of the current transaction, like
     * {@code platformJdbcTemplate} but on budgeted connections. Returns {@code platformJdbcTemplate} itself when
     * budgets do not apply.
     */
    public JdbcTemplate budgetPlatformTemplate(JdbcTemplate platformJdbcTemplate, String schemaName) {
        DataSource platform = platformJdbcTemplate.getDataSource();
        if (!applies() || platform == null) {
            return platformJdbcTemplate;
        }
        JdbcTemplate template = new JdbcTemplate(new DelegatingDataSource(platform) {
            @Override
            public Connection getConnection() {
                Connection connection = DataSourceUtils.getConnection(platform);
                return BudgetedJdbc.connection(connection, ApplicationExecutionBudgets.this, schemaName,
                        () -> DataSourceUtils.releaseConnection(connection, platform));
            }
        }) {
            /**
             * The transaction is bound to {@code platform}, not to the wrapper, so its {@code @Transactional(timeout)}
             * is applied here. The statement proxy then keeps the smaller of that timeout and the statement budget.
             */
            @Override
            protected void applyStatementSettings(Statement statement) throws SQLException {
                super.applyStatementSettings(statement);
                DataSourceUtils.applyTimeout(statement, platform, getQueryTimeout());
            }
        };
        template.setExceptionTranslator(platformJdbcTemplate.getExceptionTranslator());
        template.setFetchSize(platformJdbcTemplate.getFetchSize());
        template.setMaxRows(platformJdbcTemplate.getMaxRows());
        template.setQueryTimeout(platformJdbcTemplate.getQueryTimeout());
        return template;
    }

    /** A template on one budgeted connection; closing is left to the owner of {@code connection}. */
    public JdbcTemplate budgetTemplate(Connection connection, String schemaName) {
        return new JdbcTemplate(new SingleConnectionDataSource(budgetConnection(connection, schemaName), true));
    }

    /**
     * Row cap for a caller that truncates its own result, such as a report with {@code maxRows}: {@code requested},
     * lowered to the row budget in enforce mode. Setting {@code cap + 1} as the statement's max rows (one row to
     * detect truncation) keeps the query within budget, so it is cut short rather than refused.
     */
    public int truncatingRowCap(int requested) {
        int budget = sqlMaxRows();
        return enforcing() && budget > 0 ? Math.min(requested, budget) : requested;
    }

    /** The budget error inside {@code ex} when there is one, otherwise {@code ex}. */
    public static RuntimeException translate(RuntimeException ex) {
        Throwable current = ex;
        for (int depth = 0; current != null && depth < 16; depth++) {
            if (current instanceof ExecutionBudgetExceededException budgetError) {
                return budgetError;
            }
            if (current instanceof ExecutionBudgetSqlException sql) {
                return sql.budgetError();
            }
            Throwable cause = current.getCause();
            @SuppressWarnings("ReferenceEquality")
            boolean selfCause = cause == current;
            current = selfCause ? null : cause;
        }
        return ex;
    }

    /** Reports functions and statements that are still running past their budget (a hung call never returns). */
    @Scheduled(fixedDelayString = "${ispf.applications.execution-budgets.sweep-interval-ms:5000}")
    public void reportOverdue() {
        long now = System.nanoTime();
        for (InFlight running : inFlight) {
            if (running.overdue(now) && running.reported.compareAndSet(false, true)) {
                recorder.exceeded(running.budget(), running.scope(), running.source(),
                        ExecutionBudgetRecorder.Action.WARNED, millis(running.limitNanos()),
                        millis(now - running.startNanos()), "still running");
            }
        }
    }

    boolean applies() {
        return mode() != Mode.OFF && EXEMPT.get() == null;
    }

    boolean enforcing() {
        return mode() == Mode.ENFORCE;
    }

    int sqlMaxRows() {
        return properties.getSqlMaxRows();
    }

    long sqlStatementTimeoutNanos() {
        return properties.getSqlStatementTimeout().toNanos();
    }

    /** Remaining time of the current function, or {@link Long#MAX_VALUE} outside a timed function. */
    static long remainingFunctionNanos() {
        FunctionRun run = ACTIVE_FUNCTION.get();
        if (run == null || run.limitNanos <= 0) {
            return Long.MAX_VALUE;
        }
        return run.startNanos + run.limitNanos - System.nanoTime();
    }

    /** Scope of SQL issued now: the running function's application, else the schema. */
    static String sqlScope(String schemaName) {
        FunctionRun run = ACTIVE_FUNCTION.get();
        return run != null ? run.scope : schemaName;
    }

    static String sqlSource() {
        return ACTIVE_FUNCTION.get() != null ? "function" : "sql";
    }

    /** Enforce-mode error for the function running on this thread, which has spent its time budget. */
    ExecutionBudgetExceededException currentFunctionOverrun(Throwable cause) {
        FunctionRun run = ACTIVE_FUNCTION.get();
        if (run == null) {
            throw new IllegalStateException("No application function is running on this thread", cause);
        }
        return functionOverrun(run, cause);
    }

    private ExecutionBudgetExceededException functionOverrun(FunctionRun run, Throwable cause) {
        long elapsed = System.nanoTime() - run.startNanos;
        run.reported.set(true);
        recorder.exceeded(ExecutionBudget.FUNCTION_TIME, run.scope, "function",
                ExecutionBudgetRecorder.Action.ENFORCED, millis(run.limitNanos), millis(elapsed), null);
        return new ExecutionBudgetExceededException(ExecutionBudget.FUNCTION_TIME, run.scope, millis(run.limitNanos),
                millis(elapsed), cause);
    }

    void recordSql(
            ExecutionBudget budget,
            String scope,
            ExecutionBudgetRecorder.Action action,
            long limit,
            long observed,
            String detail
    ) {
        recorder.exceeded(budget, scope, sqlSource(), action, limit, observed, detail);
    }

    InFlight trackStatement(String scope, long startNanos, long limitNanos) {
        if (limitNanos <= 0) {
            return null;
        }
        InFlight statement = new StatementRun(scope, sqlSource(), startNanos, limitNanos);
        inFlight.add(statement);
        return statement;
    }

    void untrack(InFlight running) {
        if (running != null) {
            inFlight.remove(running);
        }
    }

    /** Returns true when a slot was taken and must be released with {@link #releaseSlot}. */
    private boolean acquireSlot(String scope) {
        int cap = properties.getMaxConcurrentPerApp();
        if (cap <= 0) {
            return false;
        }
        int now = runningByScope.merge(scope, 1, Integer::sum);
        if (now > cap) {
            if (enforcing()) {
                releaseSlot(scope);
                recorder.exceeded(ExecutionBudget.CONCURRENCY, scope, "function",
                        ExecutionBudgetRecorder.Action.ENFORCED, cap, now, null);
                throw new ExecutionBudgetExceededException(ExecutionBudget.CONCURRENCY, scope, cap, now, null);
            }
            recorder.exceeded(ExecutionBudget.CONCURRENCY, scope, "function",
                    ExecutionBudgetRecorder.Action.WARNED, cap, now, null);
        }
        return true;
    }

    private void releaseSlot(String scope) {
        runningByScope.computeIfPresent(scope, (ignored, running) -> running <= 1 ? null : running - 1);
    }

    /** Scopes with at least one call running on this node. */
    int scopesRunning() {
        return runningByScope.size();
    }

    private void checkDeadline(FunctionRun run) {
        if (run.limitNanos <= 0 || !enforcing()) {
            return;
        }
        if (System.nanoTime() - run.startNanos > run.limitNanos) {
            throw functionOverrun(run, null);
        }
    }

    private void finishFunction(FunctionRun run) {
        if (run.limitNanos <= 0) {
            return;
        }
        long elapsed = System.nanoTime() - run.startNanos;
        if (elapsed <= run.limitNanos) {
            return;
        }
        // Enforce mode stops a function only before a step or through a query timeout; a call that already
        // completed keeps its result and committed work, and the overrun is only reported.
        if (run.reported.compareAndSet(false, true)) {
            recorder.exceeded(ExecutionBudget.FUNCTION_TIME, run.scope, "function",
                    ExecutionBudgetRecorder.Action.WARNED, millis(run.limitNanos), millis(elapsed),
                    enforcing() ? "completed before the next step; result kept" : null);
        }
    }

    static long millis(long nanos) {
        return TimeUnit.NANOSECONDS.toMillis(nanos);
    }

    /** A function call or SQL statement that the overdue sweep watches. */
    abstract static class InFlight {
        final AtomicBoolean reported = new AtomicBoolean();

        abstract ExecutionBudget budget();

        abstract String scope();

        abstract String source();

        abstract long startNanos();

        abstract long limitNanos();

        boolean overdue(long now) {
            return limitNanos() > 0 && now - startNanos() > limitNanos();
        }
    }

    private static final class FunctionRun extends InFlight {
        private final ApplicationExecutionBudgets owner;
        private final String scope;
        private final long startNanos;
        private final long limitNanos;

        private FunctionRun(ApplicationExecutionBudgets owner, String scope, long startNanos, long limitNanos) {
            this.owner = owner;
            this.scope = scope;
            this.startNanos = startNanos;
            this.limitNanos = limitNanos;
        }

        @Override
        ExecutionBudget budget() {
            return ExecutionBudget.FUNCTION_TIME;
        }

        @Override
        String scope() {
            return scope;
        }

        @Override
        String source() {
            return "function";
        }

        @Override
        long startNanos() {
            return startNanos;
        }

        @Override
        long limitNanos() {
            return limitNanos;
        }
    }

    private static final class StatementRun extends InFlight {
        private final String scope;
        private final String source;
        private final long startNanos;
        private final long limitNanos;

        private StatementRun(String scope, String source, long startNanos, long limitNanos) {
            this.scope = scope;
            this.source = source;
            this.startNanos = startNanos;
            this.limitNanos = limitNanos;
        }

        @Override
        ExecutionBudget budget() {
            return ExecutionBudget.SQL_STATEMENT_TIME;
        }

        @Override
        String scope() {
            return scope;
        }

        @Override
        String source() {
            return source;
        }

        @Override
        long startNanos() {
            return startNanos;
        }

        @Override
        long limitNanos() {
            return limitNanos;
        }
    }

    @FunctionalInterface
    interface Closer {
        void close() throws SQLException;
    }
}
