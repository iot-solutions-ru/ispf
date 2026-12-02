package com.ispf.server.application.budget;

/**
 * Application code was stopped or refused because it exceeded an execution budget in enforce mode.
 * HTTP 429 for the concurrency cap, 422 for the row budget and 503 for time budgets.
 */
public class ExecutionBudgetExceededException extends RuntimeException {

    private final ExecutionBudget budget;
    private final String scope;
    private final long limit;
    private final long observed;

    public ExecutionBudgetExceededException(
            ExecutionBudget budget,
            String scope,
            long limit,
            long observed,
            Throwable cause
    ) {
        super("Application execution budget " + budget.tag() + " exceeded by " + scope
                + ": limit " + limit + budget.unit() + ", observed " + observed + budget.unit(), cause);
        this.budget = budget;
        this.scope = scope;
        this.limit = limit;
        this.observed = observed;
    }

    public ExecutionBudget budget() {
        return budget;
    }

    public String scope() {
        return scope;
    }

    public long limit() {
        return limit;
    }

    public long observed() {
        return observed;
    }
}
