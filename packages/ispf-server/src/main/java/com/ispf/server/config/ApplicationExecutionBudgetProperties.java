package com.ispf.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Time, row and concurrency budgets for application code ({@code ispf.applications.execution-budgets}).
 * <p>Covers run-time SQL in an application schema (script steps, SQL bindings, reports, data source queries)
 * and script functions. Migrations, seeds and test fixtures are never budgeted. In {@link Mode#WARN} an exceeded
 * budget is logged and counted but the work continues; only {@link Mode#ENFORCE} cancels or refuses it.
 */
@ConfigurationProperties(prefix = "ispf.applications.execution-budgets")
public class ApplicationExecutionBudgetProperties {

    public enum Mode {
        /** No measurement and no limits. */
        OFF,
        /** Measure and report exceeded budgets; never interrupt the work. */
        WARN,
        /** Cancel statements, stop functions and refuse calls that exceed a budget. */
        ENFORCE
    }

    private Mode mode = Mode.WARN;

    /** Longest single application SQL statement at run time. Zero disables the budget. */
    private Duration sqlStatementTimeout = Duration.ofSeconds(60);

    /** Most rows one application query may return. Zero disables the budget. */
    private int sqlMaxRows = 100_000;

    /** Longest run of one top-level script function, nested calls included. Zero disables the budget. */
    private Duration functionTimeout = Duration.ofSeconds(120);

    /** Most top-level script functions of one application running at once on a node. Zero disables the budget. */
    private int maxConcurrentPerApp = 32;

    /** Shortest gap between two log lines for the same application and budget; every exceedance is still counted. */
    private Duration logInterval = Duration.ofSeconds(60);

    public Mode getMode() {
        return mode;
    }

    public void setMode(Mode mode) {
        this.mode = mode == null ? Mode.WARN : mode;
    }

    public Duration getSqlStatementTimeout() {
        return sqlStatementTimeout;
    }

    public void setSqlStatementTimeout(Duration sqlStatementTimeout) {
        this.sqlStatementTimeout = nonNegative(sqlStatementTimeout);
    }

    public int getSqlMaxRows() {
        return sqlMaxRows;
    }

    public void setSqlMaxRows(int sqlMaxRows) {
        this.sqlMaxRows = Math.max(0, sqlMaxRows);
    }

    public Duration getFunctionTimeout() {
        return functionTimeout;
    }

    public void setFunctionTimeout(Duration functionTimeout) {
        this.functionTimeout = nonNegative(functionTimeout);
    }

    public int getMaxConcurrentPerApp() {
        return maxConcurrentPerApp;
    }

    public void setMaxConcurrentPerApp(int maxConcurrentPerApp) {
        this.maxConcurrentPerApp = Math.max(0, maxConcurrentPerApp);
    }

    public Duration getLogInterval() {
        return logInterval;
    }

    public void setLogInterval(Duration logInterval) {
        this.logInterval = nonNegative(logInterval);
    }

    private static Duration nonNegative(Duration value) {
        return value == null || value.isNegative() ? Duration.ZERO : value;
    }
}
