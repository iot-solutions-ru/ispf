package com.ispf.server.application.data;

import com.ispf.server.application.budget.ApplicationExecutionBudgets;
import com.ispf.server.application.budget.ExecutionBudgetRecorder;
import com.ispf.server.config.ApplicationExecutionBudgetProperties;
import com.ispf.server.config.ApplicationSqlIsolationProperties;
import com.ispf.server.config.TenantIsolationProperties;
import com.ispf.server.relational.PostgreSqlDialect;
import com.ispf.server.security.SecretKeySource;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantStore;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The PostgreSQL path of {@link ApplicationSqlLogins} against a real server: identifiers and literals come from
 * {@code quote_ident} / {@code quote_literal}, so keywords and an off {@code standard_conforming_strings} do not
 * change the result. Uses {@code ISPF_TEST_PG_URL} (user {@code ISPF_TEST_PG_USER}, password
 * {@code ISPF_TEST_PG_PASSWORD}) when set, otherwise a Testcontainers server; skips without Docker.
 */
@EnabledIf("com.ispf.server.application.data.ApplicationSqlLoginsPostgresContainerTest#serverAvailable")
class ApplicationSqlLoginsPostgresContainerTest {

    @SuppressWarnings("resource")
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        if (externalUrl() == null && dockerAvailable()) {
            POSTGRES.start();
        }
    }

    static boolean serverAvailable() {
        return externalUrl() != null || dockerAvailable();
    }

    private static String externalUrl() {
        String url = System.getenv("ISPF_TEST_PG_URL");
        return url == null || url.isBlank() ? null : url;
    }

    private static String jdbcUrl() {
        return externalUrl() != null ? externalUrl() : POSTGRES.getJdbcUrl();
    }

    private static boolean dockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable ex) {
            return false;
        }
    }

    @AfterAll
    static void stopContainer() {
        if (POSTGRES.isRunning()) {
            POSTGRES.stop();
        }
    }

    /**
     * Mixed-case names fold to lower case where PostgreSQL creates them, so every statement must use the
     * lower-case name. The outbox table lives in a temporary platform schema, never in {@code public}.
     */
    @Test
    void provisionsAMixedCaseSchemaAndConfinesItsLogin() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String schema = "MyApp_" + suffix;
        String schemaKey = schema.toLowerCase(Locale.ROOT);
        String platformSchema = "Ispf_It_P_" + suffix;
        String platformKey = platformSchema.toLowerCase(Locale.ROOT);
        String login = ApplicationSqlLogins.loginName(schema);
        String password = ApplicationSqlLogins.derivePassword("k", login);
        try (Connection platform = platform()) {
            exec(platform, "SET standard_conforming_strings = off");
            exec(platform, "CREATE SCHEMA " + platformKey);
            exec(platform, "CREATE TABLE " + platformKey + ".application_outbox (id VARCHAR(64) PRIMARY KEY,"
                    + " app_id VARCHAR(128) NOT NULL, connector_id VARCHAR(128) NOT NULL,"
                    + " message_id VARCHAR(256) NOT NULL, body TEXT NOT NULL, status VARCHAR(32) NOT NULL,"
                    + " attempts INT NOT NULL, created_at TIMESTAMP NOT NULL)");
            exec(platform, "INSERT INTO " + platformKey + ".application_outbox VALUES"
                    + " ('q-1', 'demo-app:1.0', 'erp', 'm1', '{}', 'SENT', 1, now()),"
                    + " ('q-2', 'x''y', 'erp', 'm2', '{}', 'SENT', 1, now()),"
                    + " ('q-3', 'other.v2_b', 'erp', 'm3', '{}', 'SENT', 1, now())");
            try {
                ApplicationSqlLogins.provisionPostgres(platform, schema, login, password, platformSchema);
                ApplicationSqlLogins.provisionPostgres(platform, schema, login, password, platformSchema);
                assertThat(ApplicationSqlLogins.ensureOutboxView(platform, true, schema, login, platformSchema,
                        List.of("demo-app:1.0", "x'y", "a\\b"))).isTrue();

                assertThat(strings(platform, "SELECT app_id FROM " + schemaKey + ".application_outbox"))
                        .containsExactly("demo-app:1.0");
                assertThat(strings(platform, "SELECT pg_get_userbyid(nspowner) FROM pg_namespace"
                        + " WHERE nspname = '" + schemaKey + "'")).containsExactly(login);

                try (Connection app = DriverManager.getConnection(
                        ApplicationSqlLogins.confinedJdbcUrl(jdbcUrl()), login, password)) {
                    exec(app, "SET search_path TO " + schemaKey);
                    exec(app, "CREATE TABLE demo_item (id INT PRIMARY KEY)");
                    assertThat(strings(app, "SELECT app_id FROM application_outbox"))
                            .containsExactly("demo-app:1.0");
                    assertThatThrownBy(() -> exec(app, "DELETE FROM application_outbox"))
                            .isInstanceOf(SQLException.class);
                    assertThatThrownBy(() -> exec(app, "SELECT * FROM " + platformKey + ".application_outbox"))
                            .isInstanceOf(SQLException.class);
                }
            } finally {
                exec(platform, "RESET standard_conforming_strings");
                exec(platform, "DROP SCHEMA IF EXISTS " + schemaKey + " CASCADE");
                exec(platform, "DROP SCHEMA IF EXISTS " + platformKey + " CASCADE");
                exec(platform, "DROP ROLE IF EXISTS \"" + login + "\"");
            }
        }
    }

    /** The sandbox switches the application connection to the schema the login owns, whatever its case. */
    @Test
    void sandboxActivatesTheLowerCaseSchemaOfAMixedCaseName() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String schema = "MyApp_" + suffix;
        String schemaKey = schema.toLowerCase(Locale.ROOT);
        String login = ApplicationSqlLogins.loginName(schema);
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl());
        config.setUsername(user());
        config.setPassword(password());
        config.setMaximumPoolSize(4);
        ApplicationDataStore dataStore = mock(ApplicationDataStore.class);
        when(dataStore.isApplicationSchema(anyString())).thenReturn(true);
        when(dataStore.appIdsForSchema(anyString())).thenReturn(List.of());
        @SuppressWarnings("unchecked")
        ObjectProvider<SecretKeySource> keys = mock(ObjectProvider.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<TenantScopeService> scope = mock(ObjectProvider.class);
        try (HikariDataSource dataSource = new HikariDataSource(config)) {
            PostgreSqlDialect dialect = new PostgreSqlDialect();
            ApplicationSqlSandbox sandbox = new ApplicationSqlSandbox(dataSource, new JdbcTemplate(dataSource),
                    dialect, new ApplicationSchemaSession(dataSource, dialect), dataStore, mock(TenantStore.class),
                    new ApplicationSqlIsolationProperties(), new TenantIsolationProperties(), keys, scope, budgetsOff());
            try {
                sandbox.prepareSchema(schema);
                assertThat(sandbox.isConfined(schema)).isTrue();
                for (int i = 0; i < 3; i++) {
                    String current = sandbox.<String>call(schema, jdbc -> {
                        jdbc.execute("CREATE TABLE IF NOT EXISTS demo_item (id INT PRIMARY KEY)");
                        return jdbc.queryForObject("SELECT current_schema()", String.class);
                    });
                    assertThat(current).isEqualTo(schemaKey);
                }
                Integer rows = sandbox.call(schema,
                        jdbc -> jdbc.queryForObject("SELECT COUNT(*) FROM demo_item", Integer.class));
                assertThat(rows).isZero();
            } finally {
                sandbox.closePools();
                try (Connection platform = platform()) {
                    exec(platform, "DROP SCHEMA IF EXISTS " + schemaKey + " CASCADE");
                    exec(platform, "DROP ROLE IF EXISTS \"" + login + "\"");
                }
            }
        }
    }

    @Test
    void quotesAsTheServerDoes() throws Exception {
        try (Connection platform = platform()) {
            ApplicationSqlLogins.SqlQuoter quoter = ApplicationSqlLogins.SqlQuoter.postgres(platform);
            assertThat(quoter.identifier("plain_name")).isEqualTo("plain_name");
            assertThat(quoter.identifier("select")).isEqualTo("\"select\"");
            assertThat(quoter.identifier("Mixed\"Case")).isEqualTo("\"Mixed\"\"Case\"");
            assertThat(quoter.literal("it's")).isEqualTo("'it''s'");
            for (String value : List.of("plain", "it's", "a\\b", "x' OR '1'='1", "\\'; DROP TABLE t; --")) {
                exec(platform, "SET standard_conforming_strings = off");
                assertThat(strings(platform, "SELECT " + quoter.literal(value))).containsExactly(value);
                exec(platform, "SET standard_conforming_strings = on");
                assertThat(strings(platform, "SELECT " + quoter.literal(value))).containsExactly(value);
            }
        }
    }

    private static String user() {
        return externalUrl() != null ? System.getenv().getOrDefault("ISPF_TEST_PG_USER", "ispf")
                : POSTGRES.getUsername();
    }

    private static String password() {
        return externalUrl() != null ? System.getenv().getOrDefault("ISPF_TEST_PG_PASSWORD", "ispf")
                : POSTGRES.getPassword();
    }

    private static Connection platform() throws SQLException {
        Connection connection = DriverManager.getConnection(jdbcUrl(), user(), password());
        connection.setAutoCommit(true);
        return connection;
    }

    private static void exec(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static List<String> strings(Connection connection, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }

    private static ApplicationExecutionBudgets budgetsOff() {
        ApplicationExecutionBudgetProperties properties = new ApplicationExecutionBudgetProperties();
        properties.setMode(ApplicationExecutionBudgetProperties.Mode.OFF);
        return new ApplicationExecutionBudgets(properties, new ExecutionBudgetRecorder(
                new StaticListableBeanFactory().getBeanProvider(MeterRegistry.class)));
    }
}
