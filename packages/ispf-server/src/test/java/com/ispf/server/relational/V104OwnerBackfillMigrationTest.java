package com.ispf.server.relational;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Upgrading a pre-V104 database must not leave existing automation owner-less: legacy schedules get the
 * server-only system owner, deployed functions get their app's latest human deployer, and the tree
 * automation backfill is queued for the first RBAC-enabled start.
 */
class V104OwnerBackfillMigrationTest {

    @Test
    void v104BackfillsLegacyScheduleAndFunctionOwners() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:ispf-v104-backfill-" + UUID.randomUUID()
                        + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE;"
                        + "DEFAULT_NULL_ORDERING=HIGH",
                "sa",
                ""
        );
        flyway(dataSource, MigrationVersion.fromVersion("103")).migrate();

        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO applications (app_id, display_name) VALUES ('human_app', 'Human')");
        jdbc.update("INSERT INTO applications (app_id, display_name) VALUES ('system_app', 'System')");
        jdbc.update("INSERT INTO applications (app_id, display_name) VALUES ('anon_app', 'Anonymous')");

        insertDeployment(jdbc, "human_app", "1.0.0", "alice", null, "2025-01-01 00:00:00");
        insertDeployment(jdbc, "human_app", "2.0.0", "bob", "user", "2025-02-01 00:00:00");
        insertDeployment(jdbc, "human_app", "3.0.0", "marketplace", "system", "2025-03-01 00:00:00");
        insertDeployment(jdbc, "system_app", "1.0.0", "marketplace", "system", "2025-01-01 00:00:00");
        insertDeployment(jdbc, "anon_app", "1.0.0", null, null, "2025-01-01 00:00:00");

        insertFunction(jdbc, "human_app");
        insertFunction(jdbc, "system_app");
        insertFunction(jdbc, "anon_app");

        jdbc.update("""
                INSERT INTO platform_schedules (schedule_id, app_id, interval_ms, action_type, action_json)
                VALUES ('legacy_platform', 'human_app', 1000, 'write_point', '{}')
                """);
        jdbc.update("""
                INSERT INTO platform_schedules (schedule_id, app_id, interval_ms, action_type, action_json, tenant_id)
                VALUES ('legacy_tenant', 'human_app', 1000, 'write_point', '{}', 'tenant-a')
                """);

        flyway(dataSource, MigrationVersion.LATEST).migrate();

        assertThat(jdbc.queryForList("SELECT owner FROM platform_schedules ORDER BY schedule_id", String.class))
                .containsExactly("ispf:system", "ispf:system");
        assertThat(functionOwner(jdbc, "human_app")).isEqualTo("bob");
        assertThat(functionOwner(jdbc, "system_app")).isNull();
        assertThat(functionOwner(jdbc, "anon_app")).isNull();
        assertThat(jdbc.queryForList("SELECT run_as FROM application_functions", Boolean.class))
                .containsOnly(false);
        assertThat(jdbc.queryForList("SELECT task_id FROM platform_upgrade_tasks", String.class))
                .containsExactly("v104-automation-owner-backfill");
    }

    private static Flyway flyway(DriverManagerDataSource dataSource, MigrationVersion target) {
        return Flyway.configure()
                .dataSource(dataSource)
                .locations(new H2Dialect().flywayLocations())
                .placeholders(Map.of("rls_block_start", "/*", "rls_block_end", "*/"))
                .target(target)
                .load();
    }

    private static void insertDeployment(
            JdbcTemplate jdbc,
            String appId,
            String version,
            String deployedBy,
            String actorKind,
            String deployedAt
    ) {
        jdbc.update("""
                INSERT INTO application_bundle_deployments
                    (id, app_id, bundle_version, manifest_json, deployed_at, deployed_by, actor_kind)
                VALUES (?, ?, ?, '{}', CAST(? AS TIMESTAMP), ?, ?)
                """, UUID.randomUUID(), appId, version, deployedAt, deployedBy, actorKind);
    }

    private static void insertFunction(JdbcTemplate jdbc, String appId) {
        jdbc.update("""
                INSERT INTO application_functions
                    (id, app_id, object_path, function_name, source_type, source_body,
                     input_schema_json, output_schema_json)
                VALUES (?, ?, 'root.platform.devices', 'fn', 'expression', '1', '{}', '{}')
                """, UUID.randomUUID(), appId);
    }

    private static String functionOwner(JdbcTemplate jdbc, String appId) {
        return jdbc.queryForObject("SELECT owner FROM application_functions WHERE app_id = ?", String.class, appId);
    }
}
