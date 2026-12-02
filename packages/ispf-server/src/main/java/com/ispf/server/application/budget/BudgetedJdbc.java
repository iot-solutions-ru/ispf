package com.ispf.server.application.budget;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.util.concurrent.TimeUnit;

/**
 * JDBC proxies that apply {@link ApplicationExecutionBudgets} to one connection.
 * <p>Every statement is timed and every result set counts its rows. In enforce mode each execution also gets a
 * JDBC query timeout (the statement budget, or the rest of the running function's budget when that is shorter)
 * and a row cap one above the row budget, so the driver stops early and the extra row raises a budget error.
 * Limits the caller sets itself still apply when they are tighter, and a statement whose own row cap stays within
 * the row budget plus one look-ahead row is never refused for its rows.
 * <p>{@code unwrap} to a JDBC interface returns the proxy itself. Unwrapping to a vendor class (for example
 * {@code org.postgresql.PGConnection}) returns the driver object, which is not budgeted.
 */
final class BudgetedJdbc {

    /** PostgreSQL {@code query_canceled}; H2 uses the same state for a cancelled or timed-out statement. */
    private static final String QUERY_CANCELED = "57014";

    private BudgetedJdbc() {
    }

    static Connection connection(
            Connection target,
            ApplicationExecutionBudgets budgets,
            String schemaName,
            ApplicationExecutionBudgets.Closer closer
    ) {
        return (Connection) Proxy.newProxyInstance(
                BudgetedJdbc.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                new ConnectionHandler(target, budgets, schemaName, closer)
        );
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException ex) {
            throw ex.getCause();
        }
    }

    /** {@code unwrap} to an interface the proxy implements keeps the budget; vendor classes reach the driver. */
    private static Object unwrap(Object proxy, Object target, Method method, Object[] args) throws Throwable {
        if (args != null && args.length == 1 && args[0] instanceof Class<?> iface && iface.isInstance(proxy)) {
            return proxy;
        }
        return invoke(target, method, args);
    }

    /** A proxy equals only itself, as the pooled connection it wraps does. */
    @SuppressWarnings("ReferenceEquality")
    private static Object objectMethod(Object proxy, Object target, Method method, Object[] args) throws Throwable {
        return switch (method.getName()) {
            case "equals" -> proxy == args[0];
            case "hashCode" -> System.identityHashCode(proxy);
            default -> invoke(target, method, args);
        };
    }

    private static final class ConnectionHandler implements InvocationHandler {
        private final Connection target;
        private final ApplicationExecutionBudgets budgets;
        private final String schemaName;
        private final ApplicationExecutionBudgets.Closer closer;

        private ConnectionHandler(
                Connection target,
                ApplicationExecutionBudgets budgets,
                String schemaName,
                ApplicationExecutionBudgets.Closer closer
        ) {
            this.target = target;
            this.budgets = budgets;
            this.schemaName = schemaName;
            this.closer = closer;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) {
                return objectMethod(proxy, target, method, args);
            }
            String name = method.getName();
            if ("close".equals(name) && method.getParameterCount() == 0) {
                closer.close();
                return null;
            }
            if ("unwrap".equals(name)) {
                return unwrap(proxy, target, method, args);
            }
            Object result = BudgetedJdbc.invoke(target, method, args);
            if (result instanceof Statement statement
                    && ("createStatement".equals(name) || "prepareStatement".equals(name)
                    || "prepareCall".equals(name))) {
                Class<?> type = method.getReturnType();
                Class<?> iface = CallableStatement.class.isAssignableFrom(type) ? CallableStatement.class
                        : PreparedStatement.class.isAssignableFrom(type) ? PreparedStatement.class
                        : Statement.class;
                return Proxy.newProxyInstance(
                        BudgetedJdbc.class.getClassLoader(),
                        new Class<?>[]{iface},
                        new StatementHandler(statement, (Connection) proxy, budgets, schemaName)
                );
            }
            return result;
        }
    }

    private static final class StatementHandler implements InvocationHandler {
        private final Statement target;
        private final Connection connection;
        private final ApplicationExecutionBudgets budgets;
        private final String schemaName;
        /** Limits the caller set itself; zero means none. */
        private long callerMaxRows;
        private int callerTimeoutSeconds;
        private boolean timeoutSet;

        private StatementHandler(
                Statement target,
                Connection connection,
                ApplicationExecutionBudgets budgets,
                String schemaName
        ) {
            this.target = target;
            this.connection = connection;
            this.budgets = budgets;
            this.schemaName = schemaName;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) {
                return objectMethod(proxy, target, method, args);
            }
            String name = method.getName();
            switch (name) {
                case "setMaxRows" -> {
                    callerMaxRows = ((Number) args[0]).longValue();
                    return BudgetedJdbc.invoke(target, method, args);
                }
                case "setLargeMaxRows" -> {
                    callerMaxRows = (Long) args[0];
                    return BudgetedJdbc.invoke(target, method, args);
                }
                case "setQueryTimeout" -> {
                    callerTimeoutSeconds = (Integer) args[0];
                    return BudgetedJdbc.invoke(target, method, args);
                }
                case "getConnection" -> {
                    return connection;
                }
                case "getResultSet", "getGeneratedKeys" -> {
                    return wrap((ResultSet) BudgetedJdbc.invoke(target, method, args), (Statement) proxy);
                }
                case "unwrap" -> {
                    return unwrap(proxy, target, method, args);
                }
                default -> {
                    if (name.startsWith("execute")) {
                        return execute((Statement) proxy, method, args);
                    }
                    return BudgetedJdbc.invoke(target, method, args);
                }
            }
        }

        private Object execute(Statement statementProxy, Method method, Object[] args) throws Throwable {
            String scope = ApplicationExecutionBudgets.sqlScope(schemaName);
            long statementLimit = budgets.sqlStatementTimeoutNanos();
            boolean budgetTimeout = false;
            boolean functionLimited = false;
            if (budgets.enforcing()) {
                long remaining = ApplicationExecutionBudgets.remainingFunctionNanos();
                if (remaining <= 0) {
                    throw new ExecutionBudgetSqlException(budgets.currentFunctionOverrun(null));
                }
                long timeoutNanos = statementLimit > 0 ? statementLimit : Long.MAX_VALUE;
                if (remaining < timeoutNanos) {
                    timeoutNanos = remaining;
                    functionLimited = true;
                }
                budgetTimeout = applyLimits(timeoutNanos);
            }
            long start = System.nanoTime();
            ApplicationExecutionBudgets.InFlight running = budgets.trackStatement(scope, start, statementLimit);
            Object result;
            try {
                result = BudgetedJdbc.invoke(target, method, args);
            } catch (SQLException ex) {
                if (budgetTimeout && isCancellation(ex)) {
                    if (running != null) {
                        running.reported.set(true);
                    }
                    if (functionLimited) {
                        throw new ExecutionBudgetSqlException(budgets.currentFunctionOverrun(ex));
                    }
                    long elapsed = ApplicationExecutionBudgets.millis(System.nanoTime() - start);
                    long limit = ApplicationExecutionBudgets.millis(statementLimit);
                    budgets.recordSql(ExecutionBudget.SQL_STATEMENT_TIME, scope,
                            ExecutionBudgetRecorder.Action.ENFORCED, limit, elapsed, null);
                    throw new ExecutionBudgetSqlException(new ExecutionBudgetExceededException(
                            ExecutionBudget.SQL_STATEMENT_TIME, scope, limit, elapsed, ex));
                }
                throw ex;
            } finally {
                budgets.untrack(running);
                restoreTimeout();
            }
            long elapsedNanos = System.nanoTime() - start;
            if (statementLimit > 0 && elapsedNanos > statementLimit
                    && (running == null || running.reported.compareAndSet(false, true))) {
                budgets.recordSql(ExecutionBudget.SQL_STATEMENT_TIME, scope, ExecutionBudgetRecorder.Action.WARNED,
                        ApplicationExecutionBudgets.millis(statementLimit),
                        ApplicationExecutionBudgets.millis(elapsedNanos), null);
            }
            return result instanceof ResultSet resultSet ? wrap(resultSet, statementProxy) : result;
        }

        /** Returns true when the query timeout in effect is the budget's rather than the caller's own. */
        private boolean applyLimits(long timeoutNanos) throws SQLException {
            boolean budgetTimeout = false;
            if (timeoutNanos != Long.MAX_VALUE) {
                int seconds = (int) Math.max(1L, Math.min(Integer.MAX_VALUE,
                        TimeUnit.NANOSECONDS.toSeconds(timeoutNanos + TimeUnit.SECONDS.toNanos(1) - 1)));
                budgetTimeout = callerTimeoutSeconds <= 0 || seconds <= callerTimeoutSeconds;
                target.setQueryTimeout(budgetTimeout ? seconds : callerTimeoutSeconds);
                timeoutSet = true;
            }
            int maxRows = budgets.sqlMaxRows();
            if (maxRows > 0) {
                long cap = maxRows + 1L;
                if (callerMaxRows > 0) {
                    cap = Math.min(cap, callerMaxRows);
                }
                target.setMaxRows((int) Math.min(Integer.MAX_VALUE, cap));
            }
            return budgetTimeout;
        }

        /**
         * H2 keeps a statement's query timeout on the session, so it would outlive this statement on a pooled
         * connection and cut short later SQL, including exempt migrations.
         */
        private void restoreTimeout() {
            if (!timeoutSet) {
                return;
            }
            timeoutSet = false;
            try {
                target.setQueryTimeout(Math.max(0, callerTimeoutSeconds));
            } catch (SQLException ignored) {
                // A closed or broken statement has no timeout left to leak.
            }
        }

        private Object wrap(ResultSet resultSet, Statement statementProxy) {
            if (resultSet == null) {
                return null;
            }
            int maxRows = budgets.sqlMaxRows();
            // A caller cap of at most the budget plus one look-ahead row already bounds the result: the caller
            // truncates it itself, as reports do.
            if (callerMaxRows > 0 && callerMaxRows <= maxRows + 1L) {
                maxRows = 0;
            }
            return Proxy.newProxyInstance(
                    BudgetedJdbc.class.getClassLoader(),
                    new Class<?>[]{ResultSet.class},
                    new ResultSetHandler(resultSet, statementProxy, budgets, ApplicationExecutionBudgets.sqlScope(schemaName),
                            maxRows)
            );
        }
    }

    private static final class ResultSetHandler implements InvocationHandler {
        private final ResultSet target;
        private final Statement statement;
        private final ApplicationExecutionBudgets budgets;
        private final String scope;
        /** Row budget for this result set; zero counts nothing. */
        private final int maxRows;
        private long rows;
        private boolean reported;

        private ResultSetHandler(
                ResultSet target,
                Statement statement,
                ApplicationExecutionBudgets budgets,
                String scope,
                int maxRows
        ) {
            this.target = target;
            this.statement = statement;
            this.budgets = budgets;
            this.scope = scope;
            this.maxRows = maxRows;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) {
                return objectMethod(proxy, target, method, args);
            }
            switch (method.getName()) {
                case "getStatement" -> {
                    return statement;
                }
                case "unwrap" -> {
                    return unwrap(proxy, target, method, args);
                }
                default -> {
                }
            }
            Object result = BudgetedJdbc.invoke(target, method, args);
            if (maxRows > 0 && "next".equals(method.getName()) && Boolean.TRUE.equals(result) && ++rows > maxRows
                    && !reported) {
                reported = true;
                if (budgets.enforcing()) {
                    budgets.recordSql(ExecutionBudget.SQL_ROWS, scope, ExecutionBudgetRecorder.Action.ENFORCED,
                            maxRows, rows, null);
                    throw new ExecutionBudgetSqlException(new ExecutionBudgetExceededException(
                            ExecutionBudget.SQL_ROWS, scope, maxRows, rows, null));
                }
                budgets.recordSql(ExecutionBudget.SQL_ROWS, scope, ExecutionBudgetRecorder.Action.WARNED,
                        maxRows, rows, "the result set keeps all of its rows");
            }
            return result;
        }
    }

    private static boolean isCancellation(SQLException ex) {
        return ex instanceof SQLTimeoutException || QUERY_CANCELED.equals(ex.getSQLState());
    }
}
