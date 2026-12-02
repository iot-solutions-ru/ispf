package com.ispf.server.application.budget;

import java.sql.SQLException;

/**
 * Carries an {@link ExecutionBudgetExceededException} through JDBC and Spring's exception translation, which only
 * pass {@link SQLException}s. {@link ApplicationExecutionBudgets#translate} turns it back into the budget error.
 */
final class ExecutionBudgetSqlException extends SQLException {

    /** PostgreSQL {@code program_limit_exceeded}. */
    private static final String SQL_STATE = "54000";

    private final ExecutionBudgetExceededException budgetError;

    ExecutionBudgetSqlException(ExecutionBudgetExceededException budgetError) {
        super(budgetError.getMessage(), SQL_STATE, budgetError);
        this.budgetError = budgetError;
    }

    ExecutionBudgetExceededException budgetError() {
        return budgetError;
    }
}
