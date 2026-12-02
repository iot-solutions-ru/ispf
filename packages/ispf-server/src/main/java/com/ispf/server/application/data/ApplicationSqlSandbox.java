package com.ispf.server.application.data;

import com.ispf.server.application.budget.ApplicationExecutionBudgets;
import com.ispf.server.config.ApplicationSqlIsolationProperties;
import com.ispf.server.config.TenantIsolationProperties;
import com.ispf.server.relational.RelationalDbKind;
import com.ispf.server.relational.RelationalDialect;
import com.ispf.server.security.SecretKeySource;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantStore;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Runs application-authored SQL in the application's own schema.
 * <p>On PostgreSQL and H2 the SQL runs on a dedicated login that owns only that schema, so it cannot read or
 * change platform tables or other applications' schemas whatever the statement says. Inside a Spring transaction
 * the confined connection joins it: it commits just before the platform transaction and rolls back with it.
 * Schemas that are not registered application schemas keep the platform connection.
 */
@Component
public class ApplicationSqlSandbox {

    private static final Logger log = LoggerFactory.getLogger(ApplicationSqlSandbox.class);
    private static final long RETRY_UNAVAILABLE_MS = 300_000L;

    private final DataSource dataSource;
    private final JdbcTemplate platformJdbcTemplate;
    private final RelationalDialect dialect;
    private final ApplicationSchemaSession schemaSession;
    private final ApplicationDataStore dataStore;
    private final TenantStore tenantStore;
    private final ApplicationSqlIsolationProperties properties;
    private final TenantIsolationProperties tenantIsolationProperties;
    private final ObjectProvider<SecretKeySource> secretKeySource;
    private final ObjectProvider<TenantScopeService> tenantScopeService;
    private final ApplicationExecutionBudgets executionBudgets;
    private final ConcurrentHashMap<String, ConfinedLogin> logins = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> unavailableUntil = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<String>> outboxViewApps = new ConcurrentHashMap<>();
    private volatile String confinedJdbcUrl;

    public ApplicationSqlSandbox(
            DataSource dataSource,
            JdbcTemplate platformJdbcTemplate,
            RelationalDialect dialect,
            ApplicationSchemaSession schemaSession,
            ApplicationDataStore dataStore,
            TenantStore tenantStore,
            ApplicationSqlIsolationProperties properties,
            TenantIsolationProperties tenantIsolationProperties,
            ObjectProvider<SecretKeySource> secretKeySource,
            ObjectProvider<TenantScopeService> tenantScopeService,
            ApplicationExecutionBudgets executionBudgets
    ) {
        this.tenantScopeService = tenantScopeService;
        this.executionBudgets = executionBudgets;
        this.dataSource = dataSource;
        this.platformJdbcTemplate = platformJdbcTemplate;
        this.dialect = dialect;
        this.schemaSession = schemaSession;
        this.dataStore = dataStore;
        this.tenantStore = tenantStore;
        this.properties = properties;
        this.tenantIsolationProperties = tenantIsolationProperties;
        this.secretKeySource = secretKeySource;
    }

    /** Creates the schema for a registered application, owned by its login when confinement applies. */
    public void prepareSchema(String schemaName) {
        // ADR-0078: no per-app schema on dialects without a session schema switch (MSSQL).
        if (!dialect.supportsSessionSchemaSwitch()) {
            return;
        }
        ConfinedLogin login = confinedLogin(schemaName);
        if (login == null) {
            schemaSession.ensureSchemaExists(schemaName);
            return;
        }
        List<String> appIds = dataStore.appIdsForSchema(login.schemaName());
        if (!appIds.equals(outboxViewApps.get(key(login.schemaName())))) {
            try (Connection platform = dataSource.getConnection()) {
                platform.setAutoCommit(true);
                prepareOutboxView(platform, dialect.kind() == RelationalDbKind.POSTGRESQL, login.schemaName(),
                        login.login());
            } catch (SQLException ex) {
                log.warn("Outbox status view for schema {} is not refreshed: {}", schemaName, ex.getMessage());
            }
        }
    }

    /** Closes the connection pool of a schema that no registered application uses any more. */
    public void releaseUnusedSchema(String schemaName) {
        if (schemaName == null || schemaName.isBlank() || dataStore.isApplicationSchema(schemaName)) {
            return;
        }
        String key = key(schemaName);
        outboxViewApps.remove(key);
        unavailableUntil.remove(key);
        ConfinedLogin login = logins.remove(key);
        if (login != null) {
            login.pool().close();
        }
    }

    public void run(String schemaName, Consumer<JdbcTemplate> work) {
        call(schemaName, jdbc -> {
            work.accept(jdbc);
            return null;
        });
    }

    /**
     * Run-time application SQL under {@link ApplicationExecutionBudgets}. Deploy-time SQL (migrations, seeds,
     * fixtures) wraps this call in {@link ApplicationExecutionBudgets#exempt}.
     */
    public <T> T call(String schemaName, Function<JdbcTemplate, T> work) {
        try {
            ConfinedLogin login = confinedLogin(schemaName);
            if (login == null) {
                requirePlatformCaller(schemaName);
                return schemaSession.callInSchema(schemaName, connection ->
                        work.apply(executionBudgets.budgetPlatformTemplate(platformJdbcTemplate, schemaName)));
            }
            return callConfined(login, work);
        } catch (RuntimeException ex) {
            throw ApplicationExecutionBudgets.translate(ex);
        }
    }

    /** One transaction of its own, like {@link ApplicationSchemaSession#runInSchemaTransaction}. */
    public void runInTransaction(String schemaName, ApplicationSchemaSession.SchemaSqlWork work) {
        runInTransaction(schemaName, (application, platform, schema) -> work.run(application, schema));
    }

    /**
     * Application SQL plus platform bookkeeping (such as the migration ledger) in one transaction of its own.
     * With a confined login the two run on separate connections that commit together; otherwise both are
     * the same platform connection.
     */
    public void runInTransaction(String schemaName, LedgerSqlWork work) {
        ConfinedLogin login = confinedLogin(schemaName);
        if (login == null) {
            requirePlatformCaller(schemaName);
            schemaSession.runInSchemaTransaction(schemaName, (connection, schema) -> work.run(connection, connection, schema));
            return;
        }
        try (Connection application = openConnection(login); Connection platform = dataSource.getConnection()) {
            try {
                platform.setAutoCommit(false);
                work.run(application, platform, login.schemaName());
                application.commit();
                platform.commit();
            } catch (Exception ex) {
                rollbackQuietly(application);
                rollbackQuietly(platform);
                if (ex instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw new IllegalStateException(
                        ex.getMessage() != null ? ex.getMessage() : "Migration SQL failed",
                        ex
                );
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to open application SQL transaction for " + schemaName, ex);
        }
    }

    /** Rejects schema names that belong to the platform, a tenant, or another login. */
    public void requireUsableSchemaName(String schemaName) {
        ApplicationSchemaSupport.requireExistingSimpleIdentifier(schemaName);
        String prefix = tenantIsolationProperties.getSchemaPrefix();
        if (ApplicationSqlLogins.isReservedSchema(schemaName, dialect.defaultPlatformSchema())
                || (prefix != null && !prefix.isBlank()
                && schemaName.toLowerCase(Locale.ROOT).startsWith(prefix.toLowerCase(Locale.ROOT)))) {
            throw new IllegalArgumentException("Schema name is reserved for the platform: " + schemaName);
        }
    }

    /** Schemas outside any application are reached on the platform connection, never for a tenant account. */
    private void requirePlatformCaller(String schemaName) {
        TenantScopeService scope = tenantScopeService.getIfAvailable();
        if (scope != null && !dataStore.isApplicationSchema(schemaName)
                && scope.resolveTenantId(SecurityContextHolder.getContext().getAuthentication()).isPresent()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Tenant accounts cannot run SQL on schema " + schemaName + " without an application login");
        }
    }

    /** True when SQL for this schema runs on a confined login. */
    public boolean isConfined(String schemaName) {
        return confinedLogin(schemaName) != null;
    }

    private <T> T callConfined(ConfinedLogin login, Function<JdbcTemplate, T> work) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            ConfinedConnectionHolder holder =
                    (ConfinedConnectionHolder) TransactionSynchronizationManager.getResource(login);
            if (holder == null) {
                holder = new ConfinedConnectionHolder(openConnection(login));
                TransactionSynchronizationManager.bindResource(login, holder);
                TransactionSynchronizationManager.registerSynchronization(
                        new ConfinedConnectionSynchronization(login, holder)
                );
            }
            return work.apply(executionBudgets.budgetTemplate(holder.connection, login.schemaName()));
        }
        try (Connection connection = openConnection(login)) {
            T result;
            try {
                result = work.apply(executionBudgets.budgetTemplate(connection, login.schemaName()));
                connection.commit();
            } catch (RuntimeException | Error ex) {
                rollbackQuietly(connection);
                throw ex;
            }
            return result;
        } catch (SQLException ex) {
            throw new IllegalStateException("Application SQL commit failed for " + login.schemaName(), ex);
        }
    }

    private Connection openConnection(ConfinedLogin login) {
        Connection connection;
        try {
            connection = login.pool().getConnection();
        } catch (SQLException ex) {
            if (!ApplicationSqlLogins.isAuthenticationFailure(ex)) {
                throw new ApplicationSqlIsolationUnavailableException(
                        "Cannot connect as the application login for " + login.schemaName(), ex);
            }
            // The platform secret changed since the login was prepared (for example on another node).
            ConfinedLogin current = reprovision(login);
            try {
                connection = current.pool().getConnection();
            } catch (SQLException retry) {
                throw new ApplicationSqlIsolationUnavailableException(
                        "Cannot connect as the application login for " + login.schemaName(), retry);
            }
        }
        try {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute(login.activateSchemaSql());
            }
            return connection;
        } catch (SQLException ex) {
            closeQuietly(connection);
            throw new IllegalStateException("Failed to activate application schema " + login.schemaName(), ex);
        }
    }

    private ConfinedLogin confinedLogin(String schemaName) {
        if (properties.getMode() == ApplicationSqlIsolationProperties.Mode.OFF
                || schemaName == null || schemaName.isBlank()) {
            return null;
        }
        String key = schemaName.trim().toLowerCase(Locale.ROOT);
        ConfinedLogin cached = logins.get(key);
        if (cached != null) {
            return cached;
        }
        if (!dataStore.isApplicationSchema(schemaName)) {
            return null;
        }
        Long retryAt = unavailableUntil.get(key);
        if (retryAt != null && retryAt > System.currentTimeMillis()) {
            return unavailable(schemaName, null);
        }
        try {
            ConfinedLogin login = logins.computeIfAbsent(key, ignored -> provision(schemaName.trim()));
            unavailableUntil.remove(key);
            return login;
        } catch (RuntimeException ex) {
            unavailableUntil.put(key, System.currentTimeMillis() + RETRY_UNAVAILABLE_MS);
            return unavailable(schemaName, ex);
        }
    }

    private ConfinedLogin unavailable(String schemaName, RuntimeException cause) {
        String reason = cause != null && cause.getMessage() != null ? cause.getMessage() : "not supported";
        if (properties.getMode() == ApplicationSqlIsolationProperties.Mode.REQUIRED || tenantsExist()) {
            throw new ApplicationSqlIsolationUnavailableException(
                    "Application SQL for schema " + schemaName + " needs a confined database login: " + reason,
                    cause
            );
        }
        if (cause != null) {
            log.warn("Application SQL for schema {} runs on the platform connection: {}"
                    + " (refused once a tenant exists)", schemaName, reason);
        }
        return null;
    }

    private boolean tenantsExist() {
        try {
            return !tenantStore.listAll().isEmpty();
        } catch (RuntimeException ex) {
            return true;
        }
    }

    private ConfinedLogin reprovision(ConfinedLogin stale) {
        String key = stale.schemaName().toLowerCase(Locale.ROOT);
        synchronized (logins) {
            ConfinedLogin current = logins.get(key);
            if (current != null && current != stale) {
                return current;
            }
            logins.remove(key);
            stale.pool().close();
            ConfinedLogin fresh = provision(stale.schemaName());
            logins.put(key, fresh);
            return fresh;
        }
    }

    private ConfinedLogin provision(String schemaName) {
        try {
            requireUsableSchemaName(schemaName);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        }
        RelationalDbKind kind = dialect.kind();
        if (kind != RelationalDbKind.POSTGRESQL && kind != RelationalDbKind.H2) {
            throw new IllegalStateException("confined application logins are not implemented for " + kind);
        }
        String login = ApplicationSqlLogins.loginName(schemaName);
        String password = ApplicationSqlLogins.derivePassword(secretMaterial(), login);
        String url;
        String activateSchemaSql;
        try (Connection platform = dataSource.getConnection()) {
            platform.setAutoCommit(true);
            url = confinedJdbcUrl(platform);
            if (kind == RelationalDbKind.POSTGRESQL) {
                provisionWithRetry(() -> {
                    List<String> revoked = ApplicationSqlLogins.provisionPostgres(
                            platform, schemaName, login, password, dialect.defaultPlatformSchema());
                    if (!revoked.isEmpty()) {
                        log.warn("Revoked CREATE from PUBLIC on schema(s) {} so application logins cannot create"
                                + " objects outside their own schema", revoked);
                    }
                });
            } else if (!ApplicationSqlLogins.provisionH2(platform, schemaName, login, password)) {
                log.warn("H2 schema {} predates application logins and keeps its owner; its application SQL"
                        + " can read and write rows but not change tables. Re-create the schema to restore DDL.",
                        schemaName);
            }
            prepareOutboxView(platform, kind == RelationalDbKind.POSTGRESQL, schemaName, login);
            activateSchemaSql = activateSchemaSql(platform, kind, schemaName);
        } catch (SQLException ex) {
            throw new IllegalStateException("cannot prepare application login " + login + ": " + ex.getMessage(), ex);
        }
        HikariConfig config = new HikariConfig();
        config.setPoolName("ispf-app-sql-" + schemaName.toLowerCase(Locale.ROOT));
        config.setJdbcUrl(url);
        config.setUsername(login);
        config.setPassword(password);
        config.setMaximumPoolSize(properties.getMaxPoolSize());
        config.setMinimumIdle(0);
        config.setIdleTimeout(60_000L);
        config.setMaxLifetime(1_800_000L);
        config.setConnectionTimeout(10_000L);
        config.setInitializationFailTimeout(-1L);
        config.setAutoCommit(false);
        log.info("Application SQL for schema {} runs as confined login {}", schemaName, login);
        return new ConfinedLogin(schemaName, login, new HikariDataSource(config), activateSchemaSql);
    }

    /**
     * Built once per login, not per pooled connection, from a name the database returned. PostgreSQL folds the
     * schema to lower case where the login is provisioned (and cuts it to 63 characters), so that name is quoted by
     * the server. H2 keeps the allowlisted name unquoted, as before, and the database confirms it.
     */
    private String activateSchemaSql(Connection platform, RelationalDbKind kind, String schemaName)
            throws SQLException {
        ApplicationSchemaSupport.requireExistingSimpleIdentifier(schemaName);
        String schema = kind == RelationalDbKind.POSTGRESQL
                ? ApplicationSqlLogins.SqlQuoter.postgres(platform).identifier(
                        ApplicationSchemaSupport.requireSimpleIdentifier(
                                ApplicationSqlLogins.postgresSchemaKey(schemaName)))
                : ApplicationSqlLogins.SqlQuoter.h2(platform).identifier(schemaName);
        return dialect.activateSchemaSql(schema);
    }

    private void prepareOutboxView(Connection platform, boolean postgres, String schemaName, String login) {
        try {
            List<String> appIds = dataStore.appIdsForSchema(schemaName);
            if (!ApplicationSqlLogins.ensureOutboxView(platform, postgres, schemaName, login,
                    dialect.defaultPlatformSchema(), appIds)) {
                log.warn("Schema {} has its own object named {}; the outbox status view is not created",
                        schemaName, ApplicationSqlLogins.OUTBOX_VIEW);
            }
            outboxViewApps.put(key(schemaName), List.copyOf(appIds));
        } catch (SQLException | RuntimeException ex) {
            log.warn("Outbox status view for schema {} is not available: {}", schemaName, ex.getMessage());
        }
    }

    private static void provisionWithRetry(SqlWork work) throws SQLException {
        try {
            work.run();
        } catch (SQLException ex) {
            // Another node created the role or schema between the check and the statement.
            if (!"42710".equals(ex.getSQLState()) && !"42P06".equals(ex.getSQLState())
                    && !"23505".equals(ex.getSQLState())) {
                throw ex;
            }
            work.run();
        }
    }

    private String confinedJdbcUrl(Connection platform) throws SQLException {
        String url = confinedJdbcUrl;
        if (url != null) {
            return url;
        }
        String platformUrl = null;
        try {
            if (dataSource.isWrapperFor(HikariDataSource.class)) {
                platformUrl = dataSource.unwrap(HikariDataSource.class).getJdbcUrl();
            }
        } catch (SQLException ignored) {
            // Fall back to the driver's view of the URL.
        }
        if (platformUrl == null || platformUrl.isBlank()) {
            platformUrl = platform.getMetaData().getURL();
        }
        url = ApplicationSqlLogins.confinedJdbcUrl(platformUrl);
        confinedJdbcUrl = url;
        return url;
    }

    private String secretMaterial() {
        StringBuilder material = new StringBuilder();
        SecretKeySource keys = secretKeySource.getIfAvailable();
        if (keys != null) {
            keys.resolveActiveKey().ifPresent(material::append);
        }
        material.append('\n');
        try {
            if (dataSource.isWrapperFor(HikariDataSource.class)) {
                HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
                if (hikari.getPassword() != null) {
                    material.append(hikari.getPassword());
                }
                material.append('\n').append(hikari.getJdbcUrl());
            }
        } catch (SQLException ignored) {
            // The secrets key alone still separates installations.
        }
        return material.toString();
    }

    private static String key(String schemaName) {
        return schemaName.trim().toLowerCase(Locale.ROOT);
    }

    private static void rollbackQuietly(Connection connection) {
        try {
            connection.rollback();
        } catch (SQLException ignored) {
            // The original failure is what the caller sees.
        }
    }

    private static void closeQuietly(Connection connection) {
        try {
            connection.close();
        } catch (SQLException ignored) {
            // Returned to the pool or already broken.
        }
    }

    @PreDestroy
    void closePools() {
        logins.values().forEach(login -> login.pool().close());
        logins.clear();
    }

    @FunctionalInterface
    public interface LedgerSqlWork {
        void run(Connection application, Connection platform, String schemaName) throws SQLException;
    }

    @FunctionalInterface
    private interface SqlWork {
        void run() throws SQLException;
    }

    private record ConfinedLogin(String schemaName, String login, HikariDataSource pool, String activateSchemaSql) {
    }

    private static final class ConfinedConnectionHolder {
        private final Connection connection;
        private boolean completed;

        private ConfinedConnectionHolder(Connection connection) {
            this.connection = connection;
        }
    }

    private static final class ConfinedConnectionSynchronization implements TransactionSynchronization {
        private final ConfinedLogin key;
        private final ConfinedConnectionHolder holder;

        private ConfinedConnectionSynchronization(ConfinedLogin key, ConfinedConnectionHolder holder) {
            this.key = key;
            this.holder = holder;
        }

        @Override
        public void suspend() {
            TransactionSynchronizationManager.unbindResourceIfPossible(key);
        }

        @Override
        public void resume() {
            TransactionSynchronizationManager.bindResource(key, holder);
        }

        @Override
        public void beforeCommit(boolean readOnly) {
            commit();
        }

        @Override
        public void afterCompletion(int status) {
            TransactionSynchronizationManager.unbindResourceIfPossible(key);
            try {
                if (status == STATUS_COMMITTED) {
                    // Registered after beforeCommit ran (an after-commit callback joined the finished transaction).
                    commit();
                } else if (!holder.completed) {
                    rollbackQuietly(holder.connection);
                }
            } catch (RuntimeException ex) {
                log.warn("Application SQL commit after completion failed for {}", key.schemaName(), ex);
            } finally {
                holder.completed = true;
                closeQuietly(holder.connection);
            }
        }

        private void commit() {
            if (holder.completed) {
                return;
            }
            try {
                holder.connection.commit();
                holder.completed = true;
            } catch (SQLException ex) {
                throw new IllegalStateException("Application SQL commit failed for " + key.schemaName(), ex);
            }
        }
    }
}
