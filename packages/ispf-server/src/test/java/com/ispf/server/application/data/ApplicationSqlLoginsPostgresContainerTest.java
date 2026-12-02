package com.ispf.server.application.data;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @Test
    void provisionsASchemaWhoseNameIsAKeywordAndConfinesItsLogin() throws Exception {
        String schema = "order";
        String login = ApplicationSqlLogins.loginName(schema);
        String password = ApplicationSqlLogins.derivePassword("k", login);
        try (Connection platform = platform()) {
            exec(platform, "SET standard_conforming_strings = off");
            exec(platform, "CREATE TABLE IF NOT EXISTS public.application_outbox (id VARCHAR(64) PRIMARY KEY,"
                    + " app_id VARCHAR(128) NOT NULL, connector_id VARCHAR(128) NOT NULL,"
                    + " message_id VARCHAR(256) NOT NULL, body TEXT NOT NULL, status VARCHAR(32) NOT NULL,"
                    + " attempts INT NOT NULL, created_at TIMESTAMP NOT NULL)");
            exec(platform, "INSERT INTO public.application_outbox VALUES"
                    + " ('q-1', 'demo-app:1.0', 'erp', 'm1', '{}', 'SENT', 1, now()),"
                    + " ('q-2', 'x''y', 'erp', 'm2', '{}', 'SENT', 1, now()),"
                    + " ('q-3', 'other.v2_b', 'erp', 'm3', '{}', 'SENT', 1, now())");
            try {
                ApplicationSqlLogins.provisionPostgres(platform, schema, login, password, "public");
                ApplicationSqlLogins.provisionPostgres(platform, schema, login, password, "public");
                assertThat(ApplicationSqlLogins.ensureOutboxView(platform, true, schema, login, "public",
                        List.of("demo-app:1.0", "x'y", "a\\b"))).isTrue();

                assertThat(strings(platform, "SELECT app_id FROM \"order\".application_outbox"))
                        .containsExactly("demo-app:1.0");
                assertThat(strings(platform, "SELECT pg_get_userbyid(nspowner) FROM pg_namespace"
                        + " WHERE nspname = 'order'")).containsExactly(login);

                try (Connection app = DriverManager.getConnection(
                        ApplicationSqlLogins.confinedJdbcUrl(jdbcUrl()), login, password)) {
                    exec(app, "SET search_path TO \"order\"");
                    exec(app, "CREATE TABLE demo_item (id INT PRIMARY KEY)");
                    assertThat(strings(app, "SELECT app_id FROM application_outbox"))
                            .containsExactly("demo-app:1.0");
                    assertThatThrownBy(() -> exec(app, "DELETE FROM application_outbox"))
                            .isInstanceOf(SQLException.class);
                    assertThatThrownBy(() -> exec(app, "SELECT * FROM public.application_outbox"))
                            .isInstanceOf(SQLException.class);
                }
            } finally {
                exec(platform, "RESET standard_conforming_strings");
                exec(platform, "DROP SCHEMA IF EXISTS \"order\" CASCADE");
                exec(platform, "DROP ROLE IF EXISTS \"" + login + "\"");
                exec(platform, "DELETE FROM public.application_outbox WHERE id LIKE 'q-%'");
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

    private static Connection platform() throws SQLException {
        Connection connection = externalUrl() != null
                ? DriverManager.getConnection(externalUrl(),
                System.getenv().getOrDefault("ISPF_TEST_PG_USER", "ispf"),
                System.getenv().getOrDefault("ISPF_TEST_PG_PASSWORD", "ispf"))
                : DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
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
}
