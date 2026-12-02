package com.ispf.server.datasource;

import com.ispf.server.application.budget.ApplicationExecutionBudgets;
import com.ispf.server.application.data.ApplicationSchemaSession;
import com.ispf.server.application.data.ApplicationSqlSandbox;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.function.Consumer;
import java.util.function.Function;

@Component
public class DataSourceSqlSession {

    private final DataSourceConnectionResolver connectionResolver;
    private final ApplicationSchemaSession schemaSession;
    private final ExternalDataSourceRegistry externalRegistry;
    private final TenantLocalDataAccessGuard tenantLocalDataAccessGuard;
    private final ApplicationSqlSandbox sqlSandbox;
    private final ApplicationExecutionBudgets executionBudgets;

    public DataSourceSqlSession(
            DataSourceConnectionResolver connectionResolver,
            ApplicationSchemaSession schemaSession,
            ExternalDataSourceRegistry externalRegistry,
            TenantLocalDataAccessGuard tenantLocalDataAccessGuard,
            ApplicationSqlSandbox sqlSandbox,
            ApplicationExecutionBudgets executionBudgets
    ) {
        this.executionBudgets = executionBudgets;
        this.connectionResolver = connectionResolver;
        this.schemaSession = schemaSession;
        this.externalRegistry = externalRegistry;
        this.tenantLocalDataAccessGuard = tenantLocalDataAccessGuard;
        this.sqlSandbox = sqlSandbox;
    }

    public void ensureWritable(String dataSourcePath) {
        tenantLocalDataAccessGuard.requireAllowedDataSourcePath(dataSourcePath);
        if (!connectionResolver.isExternal(dataSourcePath)) {
            schemaSession.ensureSchemaExists(connectionResolver.resolveSchemaName(dataSourcePath));
        }
    }

    /**
     * One database transaction for application-schema SQL. External JDBC data sources are refused:
     * their connections are pooled outside this session and would commit DDL on their own.
     */
    public void runInSchemaTransaction(String dataSourcePath, ApplicationSchemaSession.SchemaSqlWork work) {
        runInSchemaTransaction(dataSourcePath, (application, platform, schemaName) -> work.run(application, schemaName));
    }

    /** Like {@link #runInSchemaTransaction(String, ApplicationSchemaSession.SchemaSqlWork)}, with a platform connection for bookkeeping. */
    public void runInSchemaTransaction(String dataSourcePath, ApplicationSqlSandbox.LedgerSqlWork work) {
        tenantLocalDataAccessGuard.requireAllowedDataSourcePath(dataSourcePath);
        if (connectionResolver.isExternal(dataSourcePath)) {
            throw new IllegalArgumentException(
                    "Bundle SQL transaction requires an application schema data source: " + dataSourcePath
            );
        }
        sqlSandbox.runInTransaction(connectionResolver.resolveSchemaName(dataSourcePath), work);
    }

    public void runWithDataSource(String dataSourcePath, Consumer<JdbcTemplate> action) {
        callWithDataSource(dataSourcePath, template -> {
            action.accept(template);
            return null;
        });
    }

    public <T> T callWithDataSource(String dataSourcePath, Function<JdbcTemplate, T> action) {
        tenantLocalDataAccessGuard.requireAllowedDataSourcePath(dataSourcePath);
        if (connectionResolver.isExternal(dataSourcePath)) {
            ExternalJdbcConfig config = connectionResolver.resolveExternalConfig(dataSourcePath);
            tenantLocalDataAccessGuard.requireAllowedJdbcUrl(config.jdbcUrl());
            return externalRegistry.callWithTemplate(dataSourcePath, action);
        }
        String schemaName = connectionResolver.resolveSchemaName(dataSourcePath);
        if (sqlSandbox.isConfined(schemaName)) {
            return sqlSandbox.call(schemaName, action);
        }
        try {
            return schemaSession.callInSchema(schemaName, connection ->
                    action.apply(executionBudgets.budgetTemplate(connection, schemaName)));
        } catch (RuntimeException ex) {
            throw ApplicationExecutionBudgets.translate(ex);
        }
    }

    /**
     * Read-only metadata path: no {@code CREATE SCHEMA}, no object-tree mutation side effects,
     * and external connections are marked read-only for the duration of {@code action}.
     */
    public <T> T callForMetadata(String dataSourcePath, Function<JdbcTemplate, T> action) {
        tenantLocalDataAccessGuard.requireAllowedDataSourcePath(dataSourcePath);
        if (connectionResolver.isExternal(dataSourcePath)) {
            ExternalJdbcConfig config = connectionResolver.resolveExternalConfig(dataSourcePath);
            tenantLocalDataAccessGuard.requireAllowedJdbcUrl(config.jdbcUrl());
            return externalRegistry.callWithReadOnlyTemplate(dataSourcePath, action);
        }
        return schemaSession.callWithoutSchema(connection -> {
            JdbcTemplate template = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            return action.apply(template);
        });
    }

    public ConnectionTestResult testConnection(String dataSourcePath) {
        return testConnection(dataSourcePath, null);
    }

    public ConnectionTestResult testConnection(
            String dataSourcePath,
            DataSourceConnectionResolver.ExternalConfigProbe probe
    ) {
        try {
            tenantLocalDataAccessGuard.requireAllowedDataSourcePath(dataSourcePath);
            if (connectionResolver.isExternal(dataSourcePath)) {
                ExternalJdbcConfig config = connectionResolver.resolveExternalConfig(dataSourcePath, probe);
                tenantLocalDataAccessGuard.requireAllowedJdbcUrl(config.jdbcUrl());
                return externalRegistry.testConnection(config);
            }
            Integer probeResult = callWithDataSource(dataSourcePath, template ->
                    template.queryForObject("SELECT 1", Integer.class));
            if (probeResult != null && probeResult == 1) {
                return ConnectionTestResult.ok();
            }
            return ConnectionTestResult.failed("Connection probe returned unexpected result");
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            return ConnectionTestResult.failed(connectionErrorMessage(ex));
        }
    }

    private static String connectionErrorMessage(Throwable ex) {
        Throwable root = ex;
        while (true) {
            Throwable cause = root.getCause();
            @SuppressWarnings("ReferenceEquality")
            boolean selfCause = cause == null || cause == root;
            if (selfCause) {
                break;
            }
            root = cause;
        }
        String message = root.getMessage();
        if (message == null || message.isBlank()) {
            return ex.getClass().getSimpleName();
        }
        if (message.contains("password authentication failed") || message.contains("FATAL: password")) {
            return "Authentication failed — check username and password";
        }
        return message;
    }
}
