package com.ispf.server.application.data;

import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Database logins that own exactly one application schema. Identifiers reaching SQL text are allowlisted
 * ({@link ApplicationSchemaSupport#quoteIdentifier}); passwords are hex.
 */
final class ApplicationSqlLogins {

    static final String LOGIN_PREFIX = "ispf_app_";
    private static final int MAX_IDENTIFIER_LENGTH = 63;
    private static final int SCRAM_ITERATIONS = 4096;
    private static final Set<String> H2_URL_SETTINGS = Set.of(
            "MODE",
            "DATABASE_TO_LOWER",
            "DATABASE_TO_UPPER",
            "CASE_INSENSITIVE_IDENTIFIERS",
            "AUTO_SERVER",
            "AUTO_SERVER_PORT",
            "NON_KEYWORDS"
    );
    static final String OUTBOX_VIEW = "application_outbox";

    private static final Set<String> JDBC_CREDENTIAL_PARAMETERS = Set.of("user", "password");

    private ApplicationSqlLogins() {
    }

    static String loginName(String schemaName) {
        String schema = schemaName.toLowerCase(Locale.ROOT);
        String login = LOGIN_PREFIX + schema;
        if (login.length() <= MAX_IDENTIFIER_LENGTH) {
            return login;
        }
        String hash = HexFormat.of().formatHex(sha256(schema)).substring(0, 8);
        return login.substring(0, MAX_IDENTIFIER_LENGTH - hash.length() - 1) + "_" + hash;
    }

    /** Same value on every node that shares the platform secret material, so no password is stored. */
    static String derivePassword(String secretMaterial, String login) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(
                    ("ispf-app-sql-login\n" + secretMaterial).getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"
            ));
            return HexFormat.of().formatHex(mac.doFinal(login.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 is unavailable", ex);
        }
    }

    static boolean isReservedSchema(String schemaName, String platformSchema) {
        String schema = schemaName == null ? "" : schemaName.trim().toLowerCase(Locale.ROOT);
        return schema.isEmpty()
                || schema.equalsIgnoreCase(platformSchema)
                || "public".equals(schema)
                || "information_schema".equals(schema)
                || schema.startsWith("pg_")
                || schema.startsWith(LOGIN_PREFIX);
    }

    /**
     * @return schemas whose {@code CREATE} grant to {@code PUBLIC} was revoked (PostgreSQL 14 and earlier grant
     *     it on {@code public} by default)
     */
    static List<String> provisionPostgres(
            Connection platform,
            String schemaName,
            String login,
            String password,
            String platformSchema
    ) throws SQLException {
        String schema = ApplicationSchemaSupport.quoteIdentifier(schemaName.toLowerCase(Locale.ROOT));
        String role = ApplicationSchemaSupport.quoteIdentifier(login);
        String verifier = scramSha256Verifier(password);
        try (Statement statement = platform.createStatement()) {
            if (!exists(platform, "SELECT 1 FROM pg_roles WHERE rolname = ?", login)) {
                statement.execute("CREATE ROLE " + role + " LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE"
                        + " NOREPLICATION NOBYPASSRLS NOINHERIT");
            }
            statement.execute("ALTER ROLE " + role + " LOGIN PASSWORD '" + verifier + "'");
            if (!exists(platform, "SELECT 1 WHERE pg_has_role(current_user, ?, 'USAGE')", login)) {
                statement.execute("GRANT " + role + " TO CURRENT_USER");
            }
            String owner = schemaOwnerPostgres(platform, schemaName.toLowerCase(Locale.ROOT));
            if (owner == null) {
                statement.execute("CREATE SCHEMA " + schema + " AUTHORIZATION " + role);
            } else if (!owner.equals(login)) {
                if (!exists(platform, "SELECT 1 WHERE ? = current_user", owner)) {
                    throw new SQLException("Schema " + schemaName + " is owned by " + owner
                            + ", not by the platform database user");
                }
                statement.execute("ALTER SCHEMA " + schema + " OWNER TO " + role);
            }
            for (String alter : ownershipTransfers(platform, schemaName.toLowerCase(Locale.ROOT), login)) {
                statement.execute(alter);
            }
            statement.execute("REVOKE ALL ON SCHEMA " + schema + " FROM PUBLIC");
            // The login owns what it creates; defaults would also grant it the objects the platform creates here.
            statement.execute("ALTER DEFAULT PRIVILEGES IN SCHEMA " + schema + " REVOKE ALL ON TABLES FROM " + role);
            statement.execute("ALTER DEFAULT PRIVILEGES IN SCHEMA " + schema + " REVOKE ALL ON SEQUENCES FROM " + role);
            statement.execute("ALTER DEFAULT PRIVILEGES IN SCHEMA " + schema + " REVOKE ALL ON FUNCTIONS FROM " + role);
        }
        List<String> revoked = revokePublicCreate(platform, schemaName.toLowerCase(Locale.ROOT));
        verifyPostgresConfinement(platform, schemaName.toLowerCase(Locale.ROOT), login, platformSchema);
        return revoked;
    }

    /** Revokes {@code CREATE} from {@code PUBLIC} on the schemas the platform user owns. */
    private static List<String> revokePublicCreate(Connection platform, String schemaName) throws SQLException {
        List<String> schemas = new ArrayList<>();
        try (PreparedStatement statement = platform.prepareStatement("""
                SELECT n.nspname FROM pg_namespace n
                WHERE n.nspname <> ? AND n.nspname NOT LIKE 'pg\\_%' AND n.nspname <> 'information_schema'
                  AND pg_has_role(current_user, n.nspowner, 'MEMBER')
                  AND EXISTS (SELECT 1 FROM aclexplode(COALESCE(n.nspacl, acldefault('n', n.nspowner))) a
                              WHERE a.grantee = 0 AND a.privilege_type = 'CREATE')
                """)) {
            statement.setString(1, schemaName);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    schemas.add(rs.getString(1));
                }
            }
        }
        try (Statement statement = platform.createStatement()) {
            for (String schema : schemas) {
                statement.execute("REVOKE CREATE ON SCHEMA " + ApplicationSchemaSupport.quoteIdentifier(schema)
                        + " FROM PUBLIC");
            }
        }
        return schemas;
    }

    /**
     * Refuses a login that holds a role attribute, could create objects outside its schema (PostgreSQL before 15
     * grants {@code CREATE ON SCHEMA public} to everyone), reaches a platform table or can call a
     * {@code SECURITY DEFINER} function outside its schema, and a schema the platform connection would search.
     */
    private static void verifyPostgresConfinement(
            Connection platform,
            String schemaName,
            String login,
            String platformSchema
    ) throws SQLException {
        List<String> problems = new ArrayList<>();
        if (exists(platform, """
                SELECT 1 FROM pg_roles WHERE rolname = ?
                  AND (rolsuper OR rolcreaterole OR rolcreatedb OR rolreplication OR rolbypassrls)
                """, login)) {
            problems.add("role attributes beyond LOGIN");
        }
        try (PreparedStatement statement = platform.prepareStatement("""
                SELECT n.nspname FROM pg_namespace n
                WHERE n.nspname <> ? AND n.nspname NOT LIKE 'pg\\_%' AND n.nspname <> 'information_schema'
                  AND has_schema_privilege(?, n.oid, 'CREATE')
                """)) {
            statement.setString(1, schemaName);
            statement.setString(2, login);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    String schema = ApplicationSchemaSupport.quoteIdentifier(rs.getString(1));
                    problems.add("CREATE on schema " + rs.getString(1) + " (as its owner run: GRANT CREATE ON SCHEMA "
                            + schema + " TO " + ApplicationSchemaSupport.quoteIdentifier(currentUser(platform))
                            + "; REVOKE CREATE ON SCHEMA " + schema + " FROM PUBLIC)");
                }
            }
        }
        if (exists(platform, "SELECT 1 WHERE CAST(? AS name) = ANY (current_schemas(false))", schemaName)) {
            problems.add("schema " + schemaName + " is on the platform search_path");
        }
        try (PreparedStatement statement = platform.prepareStatement("""
                SELECT p.oid::regprocedure::text FROM pg_proc p
                JOIN pg_namespace n ON n.oid = p.pronamespace
                WHERE p.prosecdef AND n.nspname <> ? AND n.nspname NOT LIKE 'pg\\_%'
                  AND n.nspname <> 'information_schema'
                  AND has_schema_privilege(?, n.oid, 'USAGE')
                  AND has_function_privilege(?, p.oid, 'EXECUTE')
                  AND NOT EXISTS (SELECT 1 FROM pg_depend d
                                  WHERE d.classid = 'pg_proc'::regclass AND d.objid = p.oid AND d.deptype = 'e')
                LIMIT 5
                """)) {
            statement.setString(1, schemaName);
            statement.setString(2, login);
            statement.setString(3, login);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    problems.add("EXECUTE on SECURITY DEFINER function " + rs.getString(1));
                }
            }
        }
        try (PreparedStatement statement = platform.prepareStatement("""
                SELECT n.nspname || '.' || c.relname FROM pg_class c
                JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE LOWER(n.nspname) = LOWER(?) AND c.relkind IN ('r', 'v', 'm', 'p', 'f')
                  AND has_table_privilege(?, c.oid, 'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
                LIMIT 5
                """)) {
            statement.setString(1, platformSchema);
            statement.setString(2, login);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    problems.add("access to platform table " + rs.getString(1));
                }
            }
        }
        if (!problems.isEmpty()) {
            throw new SQLException("Application login " + login + " is not confined: " + String.join(", ", problems));
        }
    }

    private static String currentUser(Connection platform) throws SQLException {
        try (Statement statement = platform.createStatement();
             ResultSet rs = statement.executeQuery("SELECT current_user")) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static List<String> ownershipTransfers(Connection platform, String schemaName, String login)
            throws SQLException {
        List<String> statements = new ArrayList<>();
        try (PreparedStatement statement = platform.prepareStatement("""
                SELECT c.relname, c.relkind FROM pg_class c
                JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = ? AND c.relkind IN ('r', 'p', 'v', 'm', 'S', 'f')
                  AND pg_get_userbyid(c.relowner) <> ?
                  AND NOT (c.relkind = 'v' AND c.relname = 'application_outbox'
                           AND pg_get_userbyid(c.relowner) = current_user)
                  AND NOT EXISTS (SELECT 1 FROM pg_depend d
                                  WHERE d.objid = c.oid AND d.deptype IN ('a', 'i') AND c.relkind = 'S')
                """)) {
            statement.setString(1, schemaName);
            statement.setString(2, login);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    String kind = switch (rs.getString(2)) {
                        case "v" -> "VIEW";
                        case "m" -> "MATERIALIZED VIEW";
                        case "S" -> "SEQUENCE";
                        case "f" -> "FOREIGN TABLE";
                        default -> "TABLE";
                    };
                    statements.add("ALTER " + kind + " " + qualified(schemaName, rs.getString(1)) + " OWNER TO "
                            + ApplicationSchemaSupport.quoteIdentifier(login));
                }
            }
        }
        try (PreparedStatement statement = platform.prepareStatement("""
                SELECT p.oid::regprocedure::text, p.prokind FROM pg_proc p
                JOIN pg_namespace n ON n.oid = p.pronamespace
                WHERE n.nspname = ? AND pg_get_userbyid(p.proowner) <> ?
                """)) {
            statement.setString(1, schemaName);
            statement.setString(2, login);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    String kind = "p".equals(rs.getString(2)) ? "PROCEDURE" : "a".equals(rs.getString(2))
                            ? "AGGREGATE" : "FUNCTION";
                    // regprocedure text is the server's own rendering of an existing signature.
                    statements.add("ALTER " + kind + " " + rs.getString(1) + " OWNER TO "
                            + ApplicationSchemaSupport.quoteIdentifier(login));
                }
            }
        }
        return statements;
    }

    /**
     * Read-only view {@value #OUTBOX_VIEW} in the application schema with the platform outbox rows of the
     * applications that use the schema, so application SQL can reconcile deliveries without reading the
     * platform table. The view belongs to the platform user; the login may read it but not redefine it.
     *
     * @return false when the schema already holds an application object with that name
     */
    static boolean ensureOutboxView(
            Connection platform,
            boolean postgres,
            String schemaName,
            String login,
            String platformSchema,
            List<String> appIds
    ) throws SQLException {
        if (appIds.isEmpty()) {
            return true;
        }
        String schemaKey = postgres ? schemaName.toLowerCase(Locale.ROOT) : schemaName;
        boolean replaceable = postgres
                ? !exists(platform, """
                        SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                        WHERE n.nspname = ? AND c.relname = ?
                          AND NOT (c.relkind = 'v' AND pg_get_userbyid(c.relowner) = current_user)
                        """, schemaKey, OUTBOX_VIEW)
                : !exists(platform, """
                        SELECT 1 FROM information_schema.tables
                        WHERE LOWER(table_schema) = LOWER(?) AND LOWER(table_name) = ? AND table_type <> 'VIEW'
                        """, schemaKey, OUTBOX_VIEW);
        if (!replaceable) {
            return false;
        }
        StringBuilder ids = new StringBuilder();
        for (String appId : appIds) {
            if (!ids.isEmpty()) {
                ids.append(", ");
            }
            ids.append('\'').append(appId.replace("'", "''")).append('\'');
        }
        String view = ApplicationSchemaSupport.quoteIdentifier(schemaKey) + "." + OUTBOX_VIEW;
        String role = ApplicationSchemaSupport.quoteIdentifier(login);
        try (Statement statement = platform.createStatement()) {
            // Selecting from a subquery keeps the view from being auto-updatable on PostgreSQL.
            statement.execute("CREATE OR REPLACE VIEW " + view + (postgres ? " WITH (security_barrier = true)" : "")
                    + " AS SELECT o.app_id, o.connector_id, o.message_id, o.status, o.attempts, o.created_at FROM"
                    + " (SELECT app_id, connector_id, message_id, status, attempts, created_at FROM "
                    + ApplicationSchemaSupport.quoteIdentifier(platformSchema) + ".application_outbox"
                    + " WHERE app_id IN (" + ids + ")) o");
            statement.execute("REVOKE ALL ON " + view + " FROM " + role);
            if (postgres) {
                statement.execute("REVOKE ALL ON " + view + " FROM PUBLIC");
            }
            statement.execute("GRANT SELECT ON " + view + " TO " + role);
        }
        return true;
    }

    private static String qualified(String schemaName, String relation) {
        return "\"" + schemaName.replace("\"", "\"\"") + "\".\"" + relation.replace("\"", "\"\"") + "\"";
    }

    private static String schemaOwnerPostgres(Connection platform, String schemaName) throws SQLException {
        try (PreparedStatement statement = platform.prepareStatement(
                "SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname = ?")) {
            statement.setString(1, schemaName);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    /**
     * H2 cannot change a schema owner. An empty schema is re-created for the login; a schema that already holds
     * tables keeps its owner and the login gets row access only (DDL then needs a fresh schema).
     *
     * @return false when the schema kept another owner
     */
    static boolean provisionH2(Connection platform, String schemaName, String login, String password)
            throws SQLException {
        String schema = ApplicationSchemaSupport.quoteIdentifier(schemaName);
        String user = ApplicationSchemaSupport.quoteIdentifier(login);
        if (exists(platform, "SELECT 1 FROM information_schema.users WHERE LOWER(user_name) = LOWER(?) AND is_admin",
                login)) {
            throw new SQLException("H2 user " + login + " has admin rights");
        }
        try (Statement statement = platform.createStatement()) {
            statement.execute("CREATE USER IF NOT EXISTS " + user + " PASSWORD '" + password + "'");
            statement.execute("ALTER USER " + user + " SET PASSWORD '" + password + "'");
            String owner = schemaOwnerH2(platform, schemaName);
            if (owner == null) {
                statement.execute("CREATE SCHEMA " + schema + " AUTHORIZATION " + user);
                return true;
            }
            if (owner.equalsIgnoreCase(login)) {
                return true;
            }
            if (!hasH2Objects(platform, schemaName)) {
                statement.execute("DROP SCHEMA " + schema + " RESTRICT");
                statement.execute("CREATE SCHEMA " + schema + " AUTHORIZATION " + user);
                return true;
            }
            statement.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON SCHEMA " + schema + " TO " + user);
            return false;
        }
    }

    private static String schemaOwnerH2(Connection platform, String schemaName) throws SQLException {
        try (PreparedStatement statement = platform.prepareStatement(
                "SELECT schema_owner FROM information_schema.schemata WHERE LOWER(schema_name) = LOWER(?)")) {
            statement.setString(1, schemaName);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static boolean hasH2Objects(Connection platform, String schemaName) throws SQLException {
        return exists(platform, """
                SELECT 1 FROM information_schema.tables WHERE LOWER(table_schema) = LOWER(?)
                UNION ALL
                SELECT 1 FROM information_schema.sequences WHERE LOWER(sequence_schema) = LOWER(?)
                """, schemaName, schemaName);
    }

    private static boolean exists(Connection connection, String sql, String... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setString(i + 1, parameters[i]);
            }
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        }
    }

    /** JDBC URL for the confined login: no platform credentials and, on H2, no admin-only settings. */
    static String confinedJdbcUrl(String platformUrl) {
        if (platformUrl == null || platformUrl.isBlank()) {
            throw new IllegalStateException("Platform JDBC URL is unknown");
        }
        String url = platformUrl.trim();
        if (url.toLowerCase(Locale.ROOT).startsWith("jdbc:h2:")) {
            String[] parts = url.split(";");
            StringBuilder confined = new StringBuilder(parts[0]);
            for (int i = 1; i < parts.length; i++) {
                int eq = parts[i].indexOf('=');
                String key = eq > 0 ? parts[i].substring(0, eq).trim().toUpperCase(Locale.ROOT) : "";
                if (H2_URL_SETTINGS.contains(key)) {
                    confined.append(';').append(parts[i].trim());
                }
            }
            return confined.append(";IFEXISTS=TRUE").toString();
        }
        int query = url.indexOf('?');
        if (query < 0) {
            return url;
        }
        StringBuilder confined = new StringBuilder(url.substring(0, query));
        char separator = '?';
        for (String parameter : url.substring(query + 1).split("&")) {
            int eq = parameter.indexOf('=');
            String key = (eq > 0 ? parameter.substring(0, eq) : parameter).trim().toLowerCase(Locale.ROOT);
            if (parameter.isBlank() || JDBC_CREDENTIAL_PARAMETERS.contains(key)) {
                continue;
            }
            confined.append(separator).append(parameter);
            separator = '&';
        }
        return confined.toString();
    }

    static boolean isAuthenticationFailure(SQLException ex) {
        for (Throwable current = ex; current != null; current = current.getCause()) {
            if (current instanceof SQLException sql) {
                String state = sql.getSQLState();
                if ("28P01".equals(state) || "28000".equals(state) || sql.getErrorCode() == 28000) {
                    return true;
                }
            }
        }
        return false;
    }

    /** RFC 7677 verifier, so the plaintext password never reaches the server's statement log. */
    static String scramSha256Verifier(String password) {
        try {
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] salted = factory.generateSecret(
                    new PBEKeySpec(password.toCharArray(), salt, SCRAM_ITERATIONS, 256)
            ).getEncoded();
            byte[] clientKey = hmac(salted, "Client Key");
            byte[] storedKey = MessageDigest.getInstance("SHA-256").digest(clientKey);
            byte[] serverKey = hmac(salted, "Server Key");
            Base64.Encoder base64 = Base64.getEncoder();
            return "SCRAM-SHA-256$" + SCRAM_ITERATIONS + ":" + base64.encodeToString(salt)
                    + "$" + base64.encodeToString(storedKey) + ":" + base64.encodeToString(serverKey);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("SCRAM-SHA-256 is unavailable", ex);
        }
    }

    private static byte[] hmac(byte[] key, String message) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }
}
