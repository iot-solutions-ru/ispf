package com.ispf.server.application.budget;

/** One limit of {@code ispf.applications.execution-budgets}; {@link #tag()} names it in logs and metrics. */
public enum ExecutionBudget {
    SQL_STATEMENT_TIME("sql-statement-time", "ms"),
    SQL_ROWS("sql-rows", " rows"),
    FUNCTION_TIME("function-time", "ms"),
    CONCURRENCY("concurrency", " running");

    private final String tag;
    private final String unit;

    ExecutionBudget(String tag, String unit) {
        this.tag = tag;
        this.unit = unit;
    }

    public String tag() {
        return tag;
    }

    String unit() {
        return unit;
    }
}
