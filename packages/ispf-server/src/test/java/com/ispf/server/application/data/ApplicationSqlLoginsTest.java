package com.ispf.server.application.data;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ApplicationSqlLoginsTest {

    @Test
    void loginNamesFitPostgresIdentifiersAndStayDistinct() {
        assertThat(ApplicationSqlLogins.loginName("App_Demo")).isEqualTo("ispf_app_app_demo");
        String longA = "app_" + "a".repeat(70);
        String longB = "app_" + "a".repeat(69) + "b";
        assertThat(ApplicationSqlLogins.loginName(longA)).hasSizeLessThanOrEqualTo(63);
        assertThat(ApplicationSqlLogins.loginName(longA)).isNotEqualTo(ApplicationSqlLogins.loginName(longB));
    }

    @Test
    void platformAndLoginSchemasAreReserved() {
        assertThat(ApplicationSqlLogins.isReservedSchema("public", "public")).isTrue();
        assertThat(ApplicationSqlLogins.isReservedSchema("ispf", "ispf")).isTrue();
        assertThat(ApplicationSqlLogins.isReservedSchema("pg_catalog", "public")).isTrue();
        assertThat(ApplicationSqlLogins.isReservedSchema("information_schema", "public")).isTrue();
        assertThat(ApplicationSqlLogins.isReservedSchema("ispf_app_other", "public")).isTrue();
        assertThat(ApplicationSqlLogins.isReservedSchema("app_demo", "public")).isFalse();
    }

    @Test
    void confinedUrlDropsCredentialsAndAdminOnlyH2Settings() {
        assertThat(ApplicationSqlLogins.confinedJdbcUrl(
                "jdbc:h2:mem:ispf;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"))
                .isEqualTo("jdbc:h2:mem:ispf;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;IFEXISTS=TRUE");
        assertThat(ApplicationSqlLogins.confinedJdbcUrl(
                "jdbc:postgresql://db:5432/ispf?user=ispf&password=secret&reWriteBatchedInserts=true"))
                .isEqualTo("jdbc:postgresql://db:5432/ispf?reWriteBatchedInserts=true");
    }

    @Test
    void derivedPasswordsDependOnSecretAndLogin() {
        String a = ApplicationSqlLogins.derivePassword("k1", "ispf_app_a");
        assertThat(a).isEqualTo(ApplicationSqlLogins.derivePassword("k1", "ispf_app_a"));
        assertThat(a).isNotEqualTo(ApplicationSqlLogins.derivePassword("k2", "ispf_app_a"));
        assertThat(a).isNotEqualTo(ApplicationSqlLogins.derivePassword("k1", "ispf_app_b"));
    }

    @Test
    void h2LoginOwnsItsSchemaAndCannotReachPlatformTables() throws Exception {
        String url = "jdbc:h2:mem:logins-" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE";
        try (Connection platform = DriverManager.getConnection(url + ";DB_CLOSE_DELAY=-1", "sa", "")) {
            exec(platform, "CREATE TABLE public.platform_users (username VARCHAR(64), password_hash VARCHAR(255))");
            exec(platform, "INSERT INTO public.platform_users VALUES ('admin', 'h')");
            exec(platform, "CREATE TABLE public.application_outbox (id VARCHAR(64), app_id VARCHAR(128),"
                    + " connector_id VARCHAR(128), message_id VARCHAR(256), body VARCHAR(1000), status VARCHAR(32),"
                    + " attempts INT, created_at TIMESTAMP)");
            exec(platform, "INSERT INTO public.application_outbox VALUES"
                    + " ('1', 'demo', 'erp', 'm1', 'b', 'SENT', 1, CURRENT_TIMESTAMP),"
                    + " ('2', 'other', 'erp', 'm2', 'b', 'SENT', 1, CURRENT_TIMESTAMP)");

            String login = ApplicationSqlLogins.loginName("app_demo");
            String password = ApplicationSqlLogins.derivePassword("k", login);
            assertThat(ApplicationSqlLogins.provisionH2(platform, "app_demo", login, password)).isTrue();
            assertThat(ApplicationSqlLogins.ensureOutboxView(
                    platform, false, "app_demo", login, "public", List.of("demo"))).isTrue();

            try (Connection app = DriverManager.getConnection(ApplicationSqlLogins.confinedJdbcUrl(url), login, password)) {
                exec(app, "SET SCHEMA app_demo");
                exec(app, "CREATE TABLE demo_item (id INT PRIMARY KEY)");
                exec(app, "INSERT INTO demo_item VALUES (1)");
                assertThat(count(app, "SELECT COUNT(*) FROM application_outbox")).isEqualTo(1);
                assertThatThrownBy(() -> exec(app, "UPDATE application_outbox SET status = 'X'"))
                        .isInstanceOf(SQLException.class);
                assertThatThrownBy(() -> exec(app, "DELETE FROM application_outbox"))
                        .isInstanceOf(SQLException.class);
                assertThatThrownBy(() -> exec(app, "CREATE TRIGGER t BEFORE INSERT ON demo_item FOR EACH ROW"
                        + " CALL 'org.h2.tools.TriggerAdapter'"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("Admin rights");
                assertThatThrownBy(() -> exec(app, "SELECT * FROM public.platform_users"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("Not enough rights");
                assertThatThrownBy(() -> exec(app, "UPDATE public.platform_users SET password_hash = 'x'"))
                        .isInstanceOf(SQLException.class);
                assertThatThrownBy(() -> exec(app, "SELECT * FROM public.application_outbox"))
                        .isInstanceOf(SQLException.class);
                assertThatThrownBy(() -> exec(app, "CREATE SCHEMA app_other"))
                        .isInstanceOf(SQLException.class);
                assertThatThrownBy(() -> exec(app, "CREATE TABLE public.leak (id INT)"))
                        .isInstanceOf(SQLException.class);
            }
        }
    }

    @Test
    void outboxViewLeavesOutIdsThatAreNotValidApplicationIds() throws Exception {
        String url = "jdbc:h2:mem:logins-" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE";
        try (Connection platform = DriverManager.getConnection(url + ";DB_CLOSE_DELAY=-1", "sa", "")) {
            exec(platform, "CREATE TABLE public.application_outbox (id VARCHAR(64), app_id VARCHAR(128),"
                    + " connector_id VARCHAR(128), message_id VARCHAR(256), body VARCHAR(1000), status VARCHAR(32),"
                    + " attempts INT, created_at TIMESTAMP)");
            exec(platform, "INSERT INTO public.application_outbox VALUES"
                    + " ('1', 'demo-app:1.0', 'erp', 'm1', 'b', 'SENT', 1, CURRENT_TIMESTAMP),"
                    + " ('2', 'x''y', 'erp', 'm2', 'b', 'SENT', 1, CURRENT_TIMESTAMP),"
                    + " ('3', 'a\\b', 'erp', 'm3', 'b', 'SENT', 1, CURRENT_TIMESTAMP),"
                    + " ('4', 'x'' OR ''1''=''1', 'erp', 'm4', 'b', 'SENT', 1, CURRENT_TIMESTAMP),"
                    + " ('5', 'other', 'erp', 'm5', 'b', 'SENT', 1, CURRENT_TIMESTAMP)");
            String login = ApplicationSqlLogins.loginName("app_demo");
            String password = ApplicationSqlLogins.derivePassword("k", login);
            assertThat(ApplicationSqlLogins.provisionH2(platform, "app_demo", login, password)).isTrue();

            assertThat(ApplicationSqlLogins.ensureOutboxView(platform, false, "app_demo", login, "public",
                    List.of("demo-app:1.0", "x'y", "a\\b", "x' OR '1'='1"))).isTrue();

            assertThat(count(platform, "SELECT COUNT(*) FROM app_demo.application_outbox")).isEqualTo(1);
            assertThat(count(platform, "SELECT COUNT(*) FROM app_demo.application_outbox"
                    + " WHERE app_id = 'demo-app:1.0'")).isEqualTo(1);
        }
    }

    @Test
    void h2ProvisionsAnExistingSchemaNameLongerThanSixtyThreeCharacters() throws Exception {
        String schema = "app_" + "a".repeat(66);
        String url = "jdbc:h2:mem:logins-" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE";
        try (Connection platform = DriverManager.getConnection(url + ";DB_CLOSE_DELAY=-1", "sa", "")) {
            String login = ApplicationSqlLogins.loginName(schema);
            String password = ApplicationSqlLogins.derivePassword("k", login);
            assertThat(ApplicationSqlLogins.provisionH2(platform, schema, login, password)).isTrue();
            try (Connection app = DriverManager.getConnection(ApplicationSqlLogins.confinedJdbcUrl(url), login, password)) {
                exec(app, "SET SCHEMA " + schema);
                exec(app, "CREATE TABLE demo_item (id INT PRIMARY KEY)");
            }
        }
    }

    @Test
    void postgresOutboxViewFoldsAMixedCasePlatformSchemaLikeUnquotedNames() throws Exception {
        FakePostgres server = new FakePostgres();

        ApplicationSqlLogins.ensureOutboxView(server.connection, true, "app_demo", "ispf_app_app_demo",
                "Ispf_Platform", List.of("demo"));

        assertThat(server.executed.get(0)).contains("<I:ispf_platform>.application_outbox")
                .doesNotContain("Ispf_Platform");
    }

    @Test
    void postgresSchemaKeyFoldsAndCutsLikeTheServer() {
        assertThat(ApplicationSqlLogins.postgresSchemaKey("MyApp_Demo")).isEqualTo("myapp_demo");
        String stored = "app_" + "a".repeat(59) + "B";
        assertThat(stored).hasSize(64);
        assertThat(ApplicationSqlLogins.postgresSchemaKey(stored)).isEqualTo("app_" + "a".repeat(59));
    }

    @Test
    void postgresProvisioningUsesTheServerCutNameOfAStoredSixtyFourCharacterSchema() throws Exception {
        FakePostgres server = new FakePostgres();
        String stored = "app_" + "a".repeat(60);
        String login = ApplicationSqlLogins.loginName(stored);

        ApplicationSqlLogins.provisionPostgres(server.connection, stored, login,
                ApplicationSqlLogins.derivePassword("k", login), "public");

        assertThat(server.executed).contains(
                "CREATE SCHEMA <I:app_" + "a".repeat(59) + "> AUTHORIZATION <I:" + login + ">");
        assertThat(server.bound).contains("app_" + "a".repeat(59)).doesNotContain(stored);
    }

    @Test
    void h2QuoterReturnsTheNameAsIsAndQuotesLiteralsInTheDatabase() throws Exception {
        String url = "jdbc:h2:mem:logins-" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE";
        try (Connection platform = DriverManager.getConnection(url + ";DB_CLOSE_DELAY=-1", "sa", "")) {
            ApplicationSqlLogins.SqlQuoter quoter = ApplicationSqlLogins.SqlQuoter.h2(platform);
            assertThat(quoter.identifier("App_Demo1")).isEqualTo("App_Demo1");
            assertThat(quoter.identifier("a".repeat(70))).isEqualTo("a".repeat(70));
            for (String bad : new String[] {"a-b", "a b", "a'b", "a\"b", "1a", "", "a;b"}) {
                assertThatThrownBy(() -> quoter.identifier(bad)).isInstanceOf(IllegalArgumentException.class);
            }
            assertThat(quoter.literal("abc")).isEqualTo("'abc'");
            assertThat(quoter.literal("it's")).isEqualTo("'it''s'");
            assertThat(quoter.literal("a\\b")).isEqualTo("'a\\b'");
            for (String value : new String[] {"plain", "it's", "a\\b", "x' OR '1'='1", "\\'; DROP TABLE t; --"}) {
                try (Statement statement = platform.createStatement();
                     var rs = statement.executeQuery("SELECT " + quoter.literal(value))) {
                    rs.next();
                    assertThat(rs.getString(1)).isEqualTo(value);
                }
            }
        }
    }

    @Test
    void outboxViewIsNotCreatedWhenNoIdIsValid() throws Exception {
        Connection platform = mock(Connection.class);
        PreparedStatement none = mock(PreparedStatement.class);
        ResultSet empty = mock(ResultSet.class);
        when(platform.prepareStatement(anyString())).thenReturn(none);
        when(none.executeQuery()).thenReturn(empty);
        when(empty.next()).thenReturn(false);

        assertThat(ApplicationSqlLogins.ensureOutboxView(platform, false, "app_demo", "ispf_app_app_demo", "public",
                List.of("x'y", "a\\b"))).isTrue();

        org.mockito.Mockito.verify(platform, org.mockito.Mockito.never()).createStatement();
    }

    @Test
    void postgresOutboxViewTakesQuotedNamesAndLiteralsFromTheServer() throws Exception {
        FakePostgres server = new FakePostgres();

        assertThat(ApplicationSqlLogins.ensureOutboxView(server.connection, true, "App_Demo", "ispf_app_app_demo",
                "public", List.of("demo-app:1.0", "x'y", "a\\b", "x' OR '1'='1", "other.v2_b"))).isTrue();

        assertThat(server.executed).containsExactly(
                "CREATE OR REPLACE VIEW <I:app_demo>.application_outbox WITH (security_barrier = true)"
                        + " AS SELECT o.app_id, o.connector_id, o.message_id, o.status, o.attempts, o.created_at FROM"
                        + " (SELECT app_id, connector_id, message_id, status, attempts, created_at FROM"
                        + " <I:public>.application_outbox WHERE app_id IN (<L:demo-app:1.0>, <L:other.v2_b>)) o",
                "REVOKE ALL ON <I:app_demo>.application_outbox FROM <I:ispf_app_app_demo>",
                "REVOKE ALL ON <I:app_demo>.application_outbox FROM PUBLIC",
                "GRANT SELECT ON <I:app_demo>.application_outbox TO <I:ispf_app_app_demo>");
        assertThat(String.join("\n", server.executed)).doesNotContain("'").doesNotContain("\\");
    }

    @Test
    void postgresProvisioningTakesQuotedNamesAndTheVerifierLiteralFromTheServer() throws Exception {
        FakePostgres server = new FakePostgres();
        String login = ApplicationSqlLogins.loginName("app_demo");

        ApplicationSqlLogins.provisionPostgres(server.connection, "App_Demo", login,
                ApplicationSqlLogins.derivePassword("k", login), "public");

        assertThat(server.executed).contains(
                "CREATE ROLE <I:ispf_app_app_demo> LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION"
                        + " NOBYPASSRLS NOINHERIT",
                "GRANT <I:ispf_app_app_demo> TO CURRENT_USER",
                "CREATE SCHEMA <I:app_demo> AUTHORIZATION <I:ispf_app_app_demo>",
                "REVOKE ALL ON SCHEMA <I:app_demo> FROM PUBLIC",
                "ALTER DEFAULT PRIVILEGES IN SCHEMA <I:app_demo> REVOKE ALL ON TABLES FROM <I:ispf_app_app_demo>");
        assertThat(server.executed).anySatisfy(sql -> assertThat(sql)
                .startsWith("ALTER ROLE <I:ispf_app_app_demo> LOGIN PASSWORD <L:SCRAM-SHA-256$4096:")
                .endsWith(">"));
        assertThat(server.executed).noneSatisfy(sql -> assertThat(sql).contains("'"));
    }

    @Test
    void postgresProvisioningRefusesNamesThatAreNotSimpleIdentifiersBeforeAnyStatement() throws Exception {
        for (String schema : List.of("app\"x", "app'x", "app x", "1app", "")) {
            FakePostgres server = new FakePostgres();
            assertThatThrownBy(() -> ApplicationSqlLogins.provisionPostgres(
                    server.connection, schema, "ispf_app_x", "ab", "public"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(server.executed).isEmpty();
        }
    }

    @Test
    void scramVerifierAndH2PasswordFormatsAreAssertedBeforeUse() {
        String verifier = ApplicationSqlLogins.scramSha256Verifier(ApplicationSqlLogins.derivePassword("k", "l"));
        assertThat(ApplicationSqlLogins.requireScramVerifier(verifier)).isEqualTo(verifier);
        for (String bad : new String[] {null, "", "SCRAM-SHA-256$4096:aa$bb:cc'", "SCRAM-SHA-256$4096:aa$bb",
                "SCRAM-SHA-256$x:aa$bb:cc", "SCRAM-SHA-256$4096:aa$bb:cc\\", "xSCRAM-SHA-256$4096:aa$bb:cc",
                "SCRAM-SHA-256$4096:aa$bb:cc\n; DROP ROLE x"}) {
            assertThatThrownBy(() -> ApplicationSqlLogins.requireScramVerifier(bad))
                    .isInstanceOf(IllegalStateException.class);
        }

        String password = ApplicationSqlLogins.derivePassword("k", "l");
        assertThat(ApplicationSqlLogins.requireH2Password(password)).isEqualTo(password);
        for (String bad : new String[] {null, "", "ABCDEF", "abc'", "abc def", "abcg", "ab\\", "ab\n"}) {
            assertThatThrownBy(() -> ApplicationSqlLogins.requireH2Password(bad))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void h2ProvisioningRefusesAPasswordThatIsNotHexBeforeAnyStatement() throws Exception {
        Connection platform = mock(Connection.class);
        assertThatThrownBy(() -> ApplicationSqlLogins.provisionH2(platform, "app_demo", "ispf_app_app_demo", "x' --"))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(platform);
    }

    /**
     * Stands in for a PostgreSQL connection: {@code quote_ident} and {@code quote_literal} answer with
     * markers, every other query finds nothing, and DDL is recorded.
     */
    private static final class FakePostgres {

        final List<String> executed = new ArrayList<>();
        final List<String> bound = new ArrayList<>();
        final Connection connection = mock(Connection.class);

        FakePostgres() throws SQLException {
            Statement statement = mock(Statement.class);
            when(connection.createStatement()).thenReturn(statement);
            doAnswer(call -> executed.add(call.getArgument(0))).when(statement).execute(anyString());
            when(connection.prepareStatement(anyString())).thenAnswer(call -> prepared(call.getArgument(0)));
        }

        private PreparedStatement prepared(String sql) throws SQLException {
            PreparedStatement prepared = mock(PreparedStatement.class);
            List<String> parameters = new ArrayList<>();
            doAnswer(call -> {
                parameters.add(call.getArgument(1));
                bound.add(call.getArgument(1));
                return null;
            }).when(prepared).setString(anyInt(), anyString());
            when(prepared.executeQuery()).thenAnswer(call -> {
                ResultSet rs = mock(ResultSet.class);
                String quoted = sql.contains("quote_ident(") ? "<I:" + parameters.get(0) + ">"
                        : sql.contains("quote_literal(") ? "<L:" + parameters.get(0) + ">" : null;
                when(rs.next()).thenReturn(quoted != null, false);
                when(rs.getString(1)).thenReturn(quoted);
                return rs;
            });
            return prepared;
        }
    }

    /**
     * Needs a PostgreSQL user with {@code CREATEROLE}, for example
     * {@code ISPF_TEST_PG_URL=jdbc:postgresql://localhost:5432/ispf ISPF_TEST_PG_USER=ispf ISPF_TEST_PG_PASSWORD=ispf}.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "ISPF_TEST_PG_URL", matches = ".+")
    void postgresLoginOwnsItsSchemaAndCannotReachPlatformTables() throws Exception {
        String url = System.getenv("ISPF_TEST_PG_URL");
        String user = System.getenv().getOrDefault("ISPF_TEST_PG_USER", "ispf");
        String secret = System.getenv().getOrDefault("ISPF_TEST_PG_PASSWORD", "ispf");
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String schema = "app_it_" + suffix;
        String platformTable = "it_users_" + suffix;
        String outbox = "application_outbox";
        String login = ApplicationSqlLogins.loginName(schema);
        String password = ApplicationSqlLogins.derivePassword("k", login);
        try (Connection platform = DriverManager.getConnection(url, user, secret)) {
            platform.setAutoCommit(true);
            exec(platform, "CREATE TABLE public." + platformTable + " (username TEXT, password_hash TEXT)");
            exec(platform, "INSERT INTO public." + platformTable + " VALUES ('admin', 'h')");
            exec(platform, "CREATE TABLE IF NOT EXISTS public." + outbox + " (id VARCHAR(64) PRIMARY KEY,"
                    + " app_id VARCHAR(128) NOT NULL, connector_id VARCHAR(128) NOT NULL,"
                    + " message_id VARCHAR(256) NOT NULL, body TEXT NOT NULL, status VARCHAR(32) NOT NULL,"
                    + " attempts INT NOT NULL, created_at TIMESTAMP NOT NULL)");
            exec(platform, "INSERT INTO public." + outbox + " VALUES ('it-" + suffix + "-1', 'it" + suffix
                    + "', 'erp', 'm1', '{}', 'SENT', 1, now()), ('it-" + suffix + "-2', 'other', 'erp', 'm2', '{}',"
                    + " 'SENT', 1, now())");
            try {
                ApplicationSqlLogins.provisionPostgres(platform, schema, login, password, "public");
                exec(platform, "ALTER DEFAULT PRIVILEGES IN SCHEMA " + schema + " GRANT ALL ON TABLES TO " + login);
                exec(platform, "CREATE VIEW " + schema + ".application_outbox AS SELECT app_id, connector_id,"
                        + " message_id, status, attempts, created_at FROM public." + outbox);
                ApplicationSqlLogins.provisionPostgres(platform, schema, login, password, "public");
                assertThat(ApplicationSqlLogins.ensureOutboxView(
                        platform, true, schema, login, "public", List.of("it" + suffix))).isTrue();
                ApplicationSqlLogins.provisionPostgres(platform, schema, login, password, "public");
                assertThat(count(platform, "SELECT COUNT(*) FROM information_schema.table_privileges"
                        + " WHERE table_schema = '" + schema + "' AND table_name = 'application_outbox'"
                        + " AND grantee = '" + login + "' AND privilege_type <> 'SELECT'")).isZero();
                assertThat(count(platform, "SELECT COUNT(*) FROM information_schema.views WHERE table_schema = '"
                        + schema + "' AND table_name = 'application_outbox' AND is_updatable = 'NO'"
                        + " AND is_insertable_into = 'NO'")).isEqualTo(1);

                try (Connection app = DriverManager.getConnection(
                        ApplicationSqlLogins.confinedJdbcUrl(url), login, password)) {
                    exec(app, "SET search_path TO " + schema + ", public");
                    exec(app, "CREATE TABLE demo_item (id INT PRIMARY KEY)");
                    exec(app, "INSERT INTO demo_item VALUES (1)");
                    assertThat(count(app, "SELECT COUNT(*) FROM application_outbox")).isEqualTo(1);
                    assertThatThrownBy(() -> exec(app, "UPDATE application_outbox SET status = 'X'"))
                            .isInstanceOf(SQLException.class);
                    assertThatThrownBy(() -> exec(app, "DELETE FROM application_outbox"))
                            .isInstanceOf(SQLException.class);
                    assertThatThrownBy(() -> exec(app, "INSERT INTO application_outbox (app_id) VALUES ('x')"))
                            .isInstanceOf(SQLException.class);
                    assertThatThrownBy(() -> exec(app, "CREATE RULE r AS ON UPDATE TO application_outbox"
                            + " DO INSTEAD NOTHING")).isInstanceOf(SQLException.class);
                    assertThatThrownBy(() -> exec(app, "SELECT * FROM public." + platformTable))
                            .isInstanceOf(SQLException.class)
                            .hasMessageContaining("permission denied");
                    assertThatThrownBy(() -> exec(app, "UPDATE public." + platformTable + " SET password_hash = 'x'"))
                            .isInstanceOf(SQLException.class);
                    assertThatThrownBy(() -> exec(app, "SELECT * FROM public." + outbox))
                            .isInstanceOf(SQLException.class);
                    assertThatThrownBy(() -> exec(app, "CREATE TABLE public.leak_" + suffix + " (id INT)"))
                            .isInstanceOf(SQLException.class);
                    assertThatThrownBy(() -> exec(app, "CREATE OR REPLACE VIEW application_outbox AS"
                            + " SELECT app_id, connector_id, message_id, status, attempts, created_at FROM public."
                            + outbox)).isInstanceOf(SQLException.class);
                    assertThatThrownBy(() -> exec(app, "RESET ROLE; SELECT * FROM public." + platformTable))
                            .isInstanceOf(SQLException.class);
                    assertThatThrownBy(() -> exec(app, "SET ROLE " + user))
                            .isInstanceOf(SQLException.class);
                }
            } finally {
                exec(platform, "DROP SCHEMA IF EXISTS " + schema + " CASCADE");
                exec(platform, "DROP ROLE IF EXISTS " + login);
                exec(platform, "DROP TABLE IF EXISTS public." + platformTable);
                exec(platform, "DELETE FROM public." + outbox + " WHERE id LIKE 'it-" + suffix + "-%'");
            }
        }
    }

    /** PostgreSQL 14 and earlier grant {@code CREATE ON SCHEMA public} to {@code PUBLIC}. */
    @Test
    @EnabledIfEnvironmentVariable(named = "ISPF_TEST_PG_URL", matches = ".+")
    void postgresRemovesOrExplainsCreateOnPublicForEveryone() throws Exception {
        String schema = "app_pub_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String login = ApplicationSqlLogins.loginName(schema);
        String password = ApplicationSqlLogins.derivePassword("k", login);
        try (Connection platform = pgPlatform()) {
            boolean ownsPublic = count(platform, "SELECT COUNT(*) FROM pg_namespace WHERE nspname = 'public'"
                    + " AND pg_has_role(current_user, nspowner, 'MEMBER')") == 1;
            if (ownsPublic) {
                exec(platform, "GRANT CREATE ON SCHEMA public TO PUBLIC");
            }
            boolean publicCreate = count(platform, "SELECT COUNT(*) FROM pg_namespace n,"
                    + " aclexplode(COALESCE(n.nspacl, acldefault('n', n.nspowner))) a"
                    + " WHERE n.nspname = 'public' AND a.grantee = 0 AND a.privilege_type = 'CREATE'") == 1;
            try {
                if (ownsPublic) {
                    assertThat(ApplicationSqlLogins.provisionPostgres(platform, schema, login, password, "public"))
                            .containsExactly("public");
                    try (Connection app = DriverManager.getConnection(
                            ApplicationSqlLogins.confinedJdbcUrl(System.getenv("ISPF_TEST_PG_URL")), login, password)) {
                        assertThatThrownBy(() -> exec(app, "CREATE TABLE public.leak_" + schema + " (id INT)"))
                                .isInstanceOf(SQLException.class);
                    }
                } else if (publicCreate) {
                    assertThatThrownBy(() -> ApplicationSqlLogins.provisionPostgres(
                            platform, schema, login, password, "public"))
                            .isInstanceOf(SQLException.class)
                            .hasMessageContaining("REVOKE CREATE ON SCHEMA public FROM PUBLIC");
                } else {
                    assertThat(ApplicationSqlLogins.provisionPostgres(platform, schema, login, password, "public"))
                            .isEmpty();
                }
            } finally {
                dropLogin(platform, schema, login);
            }
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ISPF_TEST_PG_URL", matches = ".+")
    void postgresRefusesLoginsThatCanCallSecurityDefinerFunctions() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String schema = "app_sd_" + suffix;
        String function = "public.it_secdef_" + suffix;
        String login = ApplicationSqlLogins.loginName(schema);
        String password = ApplicationSqlLogins.derivePassword("k", login);
        try (Connection platform = pgPlatform()) {
            exec(platform, "CREATE FUNCTION " + function + "() RETURNS int LANGUAGE sql SECURITY DEFINER AS 'SELECT 1'");
            try {
                assertThatThrownBy(() -> ApplicationSqlLogins.provisionPostgres(
                        platform, schema, login, password, "public"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("SECURITY DEFINER function " + function.substring("public.".length()));
            } finally {
                exec(platform, "DROP FUNCTION IF EXISTS " + function + "()");
                dropLogin(platform, schema, login);
            }
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ISPF_TEST_PG_URL", matches = ".+")
    void postgresRefusesASchemaOnThePlatformSearchPath() throws Exception {
        try (Connection platform = pgPlatform()) {
            String schema = currentUser(platform);
            String login = ApplicationSqlLogins.loginName(schema);
            String password = ApplicationSqlLogins.derivePassword("k", login);
            try {
                assertThatThrownBy(() -> ApplicationSqlLogins.provisionPostgres(
                        platform, schema, login, password, "public"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("is on the platform search_path");
            } finally {
                dropLogin(platform, schema, login);
            }
        }
    }

    private static Connection pgPlatform() throws SQLException {
        Connection connection = DriverManager.getConnection(
                System.getenv("ISPF_TEST_PG_URL"),
                System.getenv().getOrDefault("ISPF_TEST_PG_USER", "ispf"),
                System.getenv().getOrDefault("ISPF_TEST_PG_PASSWORD", "ispf"));
        connection.setAutoCommit(true);
        return connection;
    }

    private static String currentUser(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             var rs = statement.executeQuery("SELECT current_user")) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static void dropLogin(Connection platform, String schema, String login) throws SQLException {
        exec(platform, "DROP SCHEMA IF EXISTS \"" + schema + "\" CASCADE");
        exec(platform, "DROP ROLE IF EXISTS \"" + login + "\"");
    }

    private static void exec(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static int count(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             var rs = statement.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
