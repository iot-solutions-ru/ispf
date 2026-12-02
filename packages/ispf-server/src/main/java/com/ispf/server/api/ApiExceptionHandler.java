package com.ispf.server.api;

import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.UnknownObjectReferenceException;
import com.ispf.core.ref.PlatformRefParseException;
import com.ispf.expression.ExpressionException;
import com.ispf.plugin.workflow.WorkflowException;
import com.ispf.server.application.budget.ExecutionBudgetExceededException;
import com.ispf.server.application.data.ApplicationSqlIsolationUnavailableException;
import com.ispf.server.tenant.TenantDirectoryUnavailableException;
import com.ispf.server.workflow.WorkflowInstanceNotFoundException;
import com.ispf.server.workflow.WorkflowWebhookIndexUnavailableException;
import org.springframework.core.NestedRuntimeException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PermissionDeniedDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.util.stream.Collectors;

@RestControllerAdvice
public class ApiExceptionHandler {

    /** PostgreSQL {@code RAISE EXCEPTION} / plpgsql raise_exception. */
    private static final String PG_RAISE_EXCEPTION = "P0001";
    /** PostgreSQL {@code insufficient_privilege}. */
    private static final String PG_INSUFFICIENT_PRIVILEGE = "42501";
    /** H2 {@code NOT_ENOUGH_RIGHTS_FOR_1}. */
    private static final int H2_NOT_ENOUGH_RIGHTS = 90096;
    /** H2 {@code ADMIN_RIGHTS_REQUIRED}. */
    private static final int H2_ADMIN_RIGHTS_REQUIRED = 90040;

    @ExceptionHandler(ObjectNotFoundException.class)
    public ProblemDetail handleObjectNotFound(ObjectNotFoundException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
        detail.setTitle("Object not found");
        return detail;
    }

    @ExceptionHandler(UnknownObjectReferenceException.class)
    public ProblemDetail handleUnknownObjectReference(UnknownObjectReferenceException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
        detail.setTitle("Object not found");
        return detail;
    }

    @ExceptionHandler(WorkflowInstanceNotFoundException.class)
    public ProblemDetail handleWorkflowInstanceNotFound(WorkflowInstanceNotFoundException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
        detail.setTitle("Workflow instance not found");
        return detail;
    }

    @ExceptionHandler(WorkflowWebhookIndexUnavailableException.class)
    public ProblemDetail handleWorkflowWebhookIndexUnavailable(WorkflowWebhookIndexUnavailableException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
        detail.setTitle("Workflow webhook index unavailable");
        return detail;
    }

    @ExceptionHandler(TenantDirectoryUnavailableException.class)
    public ProblemDetail handleTenantDirectoryUnavailable(TenantDirectoryUnavailableException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
        detail.setTitle("Tenant directory unavailable");
        return detail;
    }

    @ExceptionHandler(WorkflowException.class)
    public ProblemDetail handleWorkflow(WorkflowException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        detail.setTitle("Workflow error");
        return detail;
    }

    @ExceptionHandler(ExpressionException.class)
    public ProblemDetail handleExpression(ExpressionException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        detail.setTitle("Expression error");
        return detail;
    }

    @ExceptionHandler(PlatformRefParseException.class)
    public ProblemDetail handlePlatformRefParse(PlatformRefParseException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        detail.setTitle("Invalid PlatformRef");
        return detail;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleUnreadableMessage(HttpMessageNotReadableException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                "Invalid JSON request body"
        );
        detail.setTitle("Invalid request");
        return detail;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleIllegalArgument(IllegalArgumentException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        detail.setTitle("Invalid request");
        return detail;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleMethodArgumentNotValid(MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining("; "));
        if (message.isBlank()) {
            message = "Request validation failed";
        }
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, message);
        detail.setTitle("Invalid request");
        return detail;
    }

    @ExceptionHandler(IllegalStateException.class)
    public ProblemDetail handleIllegalState(IllegalStateException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
        detail.setTitle("Invalid state");
        return detail;
    }

    /**
     * Script / JDBC unique and other integrity failures must not surface as a bare 500.
     * Application script {@code exec}/{@code select*} steps propagate
     * {@link DataIntegrityViolationException} (often {@code DuplicateKeyException}) to the HTTP layer.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handleDataIntegrity(DataIntegrityViolationException exception) {
        String message = integrityDetail(exception);
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, message);
        detail.setTitle("Data integrity violation");
        return detail;
    }

    /**
     * Script SQL {@code RAISE EXCEPTION} must not surface as a bare Spring 500.
     * Other uncategorized SQL errors keep propagating as 500.
     */
    @ExceptionHandler(UncategorizedSQLException.class)
    public ProblemDetail handleUncategorizedSql(UncategorizedSQLException exception) {
        if (isInsufficientPrivilege(exception)) {
            return sqlPermissionDenied(exception);
        }
        if (!isPostgresRaise(exception)) {
            throw exception;
        }
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, sqlRaiseDetail(exception));
        detail.setTitle("Database raise");
        return detail;
    }

    @ExceptionHandler(BadSqlGrammarException.class)
    public ProblemDetail handleBadSqlGrammar(BadSqlGrammarException exception) {
        if (isInsufficientPrivilege(exception)) {
            return sqlPermissionDenied(exception);
        }
        if (isPostgresRaise(exception)) {
            ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, sqlRaiseDetail(exception));
            detail.setTitle("Database raise");
            return detail;
        }
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, sqlCauseDetail(exception));
        detail.setTitle("Invalid request");
        return detail;
    }

    /** Application SQL runs on a login limited to its own schema; anything else is refused by the database. */
    @ExceptionHandler(PermissionDeniedDataAccessException.class)
    public ProblemDetail handlePermissionDenied(PermissionDeniedDataAccessException exception) {
        return sqlPermissionDenied(exception);
    }

    @ExceptionHandler(ApplicationSqlIsolationUnavailableException.class)
    public ProblemDetail handleSqlIsolationUnavailable(ApplicationSqlIsolationUnavailableException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
        detail.setTitle("Application SQL unavailable");
        return detail;
    }

    @ExceptionHandler(ExecutionBudgetExceededException.class)
    public ProblemDetail handleExecutionBudgetExceeded(ExecutionBudgetExceededException exception) {
        HttpStatus status = switch (exception.budget()) {
            case CONCURRENCY -> HttpStatus.TOO_MANY_REQUESTS;
            case SQL_ROWS -> HttpStatus.UNPROCESSABLE_CONTENT;
            case SQL_STATEMENT_TIME, FUNCTION_TIME -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(status, exception.getMessage());
        detail.setTitle("Execution budget exceeded");
        detail.setProperty("budget", exception.budget().tag());
        detail.setProperty("limit", exception.limit());
        detail.setProperty("observed", exception.observed());
        return detail;
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail handleResponseStatus(ResponseStatusException exception) {
        HttpStatus status = HttpStatus.resolve(exception.getStatusCode().value());
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        String message = exception.getReason() != null ? exception.getReason() : exception.getMessage();
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(status, message);
        detail.setTitle(status.getReasonPhrase());
        return detail;
    }

    private static ProblemDetail sqlPermissionDenied(NestedRuntimeException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(
                HttpStatus.FORBIDDEN,
                "Application SQL can only use objects in the application's own schema: " + sqlCauseDetail(exception)
        );
        detail.setTitle("Database permission denied");
        return detail;
    }

    static boolean isInsufficientPrivilege(Throwable exception) {
        Throwable current = exception;
        for (int depth = 0; current != null && depth < 16; depth++) {
            if (current instanceof SQLException sql
                    && (PG_INSUFFICIENT_PRIVILEGE.equals(sql.getSQLState())
                    || sql.getErrorCode() == H2_NOT_ENOUGH_RIGHTS
                    || sql.getErrorCode() == H2_ADMIN_RIGHTS_REQUIRED)) {
                return true;
            }
            Throwable cause = current.getCause();
            @SuppressWarnings("ReferenceEquality")
            boolean selfCause = cause == current;
            current = selfCause ? null : cause;
        }
        return false;
    }

    static String integrityDetail(DataIntegrityViolationException exception) {
        Throwable root = exception.getMostSpecificCause();
        String rootMessage = root != null && root.getMessage() != null && !root.getMessage().isBlank()
                ? root.getMessage().trim()
                : null;
        if (rootMessage != null) {
            return rootMessage;
        }
        String top = exception.getMessage();
        if (top != null && !top.isBlank()) {
            return top.trim();
        }
        return "Data integrity constraint violated";
    }

    static boolean isPostgresRaise(Throwable exception) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof SQLException sql
                    && PG_RAISE_EXCEPTION.equals(sql.getSQLState())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    static String sqlRaiseDetail(Throwable exception) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof SQLException sql
                    && PG_RAISE_EXCEPTION.equals(sql.getSQLState())
                    && sql.getMessage() != null
                    && !sql.getMessage().isBlank()) {
                return sql.getMessage().trim();
            }
            current = current.getCause();
        }
        String top = exception.getMessage();
        if (top != null && !top.isBlank()) {
            return top.trim();
        }
        return "Database raised an exception";
    }

    static String sqlCauseDetail(Throwable exception) {
        Throwable root = exception instanceof NestedRuntimeException nested
                ? nested.getMostSpecificCause()
                : exception;
        String message = root != null ? root.getMessage() : null;
        if (message != null && !message.isBlank()) {
            return message.trim();
        }
        String top = exception.getMessage();
        if (top != null && !top.isBlank()) {
            return top.trim();
        }
        return "Invalid SQL";
    }
}
