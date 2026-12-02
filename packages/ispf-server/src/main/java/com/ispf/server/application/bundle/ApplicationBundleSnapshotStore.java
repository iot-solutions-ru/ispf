package com.ispf.server.application.bundle;

import com.ispf.server.application.data.PlatformSqlCatalog;
import com.ispf.server.relational.RelationalDialect;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ApplicationBundleSnapshotStore {

    private final JdbcTemplate jdbcTemplate;
    private final RelationalDialect relationalDialect;
    private final String deploymentsTable;

    public ApplicationBundleSnapshotStore(
            JdbcTemplate jdbcTemplate,
            PlatformSqlCatalog platformSqlCatalog,
            RelationalDialect relationalDialect
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.relationalDialect = relationalDialect;
        this.deploymentsTable = platformSqlCatalog.table("application_bundle_deployments");
    }

    public void recordDeployment(
            String appId,
            String bundleVersion,
            String manifestJson,
            String operatorManifestJson
    ) {
        recordDeployment(appId, bundleVersion, manifestJson, operatorManifestJson, true);
    }

    /**
     * Persist a deployment attempt.
     *
     * @param active when true, deactivate other versions and mark this row active (successful deploy);
     *               when false, INSERT/UPDATE this version with {@code is_active=FALSE} without
     *               clearing the currently active row (failed/partial audit trail).
     */
    public void recordDeployment(
            String appId,
            String bundleVersion,
            String manifestJson,
            String operatorManifestJson,
            boolean active
    ) {
        recordDeployment(appId, bundleVersion, manifestJson, operatorManifestJson, active, null);
    }

    /**
     * @param author who made this attempt; null leaves {@code deployed_by} and {@code actor_kind} NULL,
     *               which history readers treat as "not recorded"
     */
    public void recordDeployment(
            String appId,
            String bundleVersion,
            String manifestJson,
            String operatorManifestJson,
            boolean active,
            DeployAuthor author
    ) {
        String deployedBy = author != null ? author.deployedBy() : null;
        String actorKind = author != null ? author.actorKind() : null;
        if (active) {
            jdbcTemplate.update(
                    "UPDATE %s SET is_active = %s WHERE app_id = ?"
                            .formatted(deploymentsTable, relationalDialect.booleanLiteral(false)),
                    appId
            );
        }

        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM %s
                WHERE app_id = ? AND bundle_version = ?
                """.formatted(deploymentsTable),
                Integer.class,
                appId,
                bundleVersion
        );

        if (count != null && count > 0) {
            // Clear git provenance — a non-git redeploy of the same version must not keep stale sha.
            jdbcTemplate.update("""
                    UPDATE %s
                    SET manifest_json = ?, operator_manifest_json = ?, deployed_at = ?, is_active = ?,
                        deploy_source = NULL, git_ref = NULL, git_sha = NULL,
                        deployed_by = ?, actor_kind = ?
                    WHERE app_id = ? AND bundle_version = ?
                    """.formatted(deploymentsTable),
                    manifestJson,
                    operatorManifestJson,
                    Timestamp.from(Instant.now()),
                    active,
                    deployedBy,
                    actorKind,
                    appId,
                    bundleVersion
            );
            return;
        }

        jdbcTemplate.update("""
                INSERT INTO %s (
                    id, app_id, bundle_version, manifest_json, operator_manifest_json, deployed_at, is_active,
                    deployed_by, actor_kind
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.formatted(deploymentsTable),
                UUID.randomUUID(),
                appId,
                bundleVersion,
                manifestJson,
                operatorManifestJson,
                Timestamp.from(Instant.now()),
                active,
                deployedBy,
                actorKind
        );
    }

    /** Attach Git provenance after a deploy attempt (ADR-0063 Pull release). */
    public void updateGitProvenance(String appId, String bundleVersion, String gitRef, String gitSha) {
        jdbcTemplate.update("""
                UPDATE %s
                SET deploy_source = ?, git_ref = ?, git_sha = ?
                WHERE app_id = ? AND bundle_version = ?
                """.formatted(deploymentsTable),
                "git",
                gitRef,
                gitSha,
                appId,
                bundleVersion
        );
    }

    public Optional<BundleSnapshot> findByVersion(String appId, String bundleVersion) {
        List<BundleSnapshot> rows = jdbcTemplate.query("""
                SELECT id, app_id, bundle_version, manifest_json, operator_manifest_json, deployed_at, is_active
                FROM %s
                WHERE app_id = ? AND bundle_version = ?
                """.formatted(deploymentsTable),
                this::mapRow,
                appId,
                bundleVersion
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public Optional<BundleSnapshot> findActive(String appId) {
        List<BundleSnapshot> rows = jdbcTemplate.query("""
                SELECT id, app_id, bundle_version, manifest_json, operator_manifest_json, deployed_at, is_active
                FROM %s
                WHERE app_id = ? AND is_active = ?
                ORDER BY deployed_at DESC
                """.formatted(deploymentsTable) + relationalDialect.limitClause(),
                this::mapRow,
                appId,
                true,
                1
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public List<Map<String, Object>> listHistory(String appId) {
        return jdbcTemplate.query("""
                SELECT bundle_version, deployed_at, is_active, deploy_source, git_ref, git_sha,
                       deployed_by, actor_kind
                FROM %s
                WHERE app_id = ?
                ORDER BY deployed_at DESC
                """.formatted(deploymentsTable),
                (rs, rowNum) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("version", rs.getString("bundle_version"));
                    row.put("deployedAt", rs.getTimestamp("deployed_at"));
                    row.put("active", rs.getBoolean("is_active"));
                    String source = rs.getString("deploy_source");
                    if (source != null && !source.isBlank()) {
                        row.put("source", source);
                    }
                    String gitRef = rs.getString("git_ref");
                    if (gitRef != null && !gitRef.isBlank()) {
                        row.put("gitRef", gitRef);
                    }
                    String gitSha = rs.getString("git_sha");
                    if (gitSha != null && !gitSha.isBlank()) {
                        row.put("gitSha", gitSha);
                    }
                    String deployedBy = rs.getString("deployed_by");
                    if (deployedBy != null && !deployedBy.isBlank()) {
                        row.put("deployedBy", deployedBy);
                    }
                    String actorKind = rs.getString("actor_kind");
                    if (actorKind != null && !actorKind.isBlank()) {
                        row.put("actorKind", actorKind);
                    }
                    return row;
                },
                appId
        );
    }

    public void activate(String appId, String bundleVersion) {
        jdbcTemplate.update(
                "UPDATE %s SET is_active = %s WHERE app_id = ?"
                        .formatted(deploymentsTable, relationalDialect.booleanLiteral(false)),
                appId
        );
        int updated = jdbcTemplate.update("""
                UPDATE %s SET is_active = %s, deployed_at = ?
                WHERE app_id = ? AND bundle_version = ?
                """.formatted(deploymentsTable, relationalDialect.booleanLiteral(true)),
                Timestamp.from(Instant.now()),
                appId,
                bundleVersion
        );
        if (updated == 0) {
            throw new IllegalArgumentException("Bundle version not found: " + bundleVersion);
        }
    }

    public void deactivateAll(String appId) {
        if (appId == null || appId.isBlank()) {
            return;
        }
        jdbcTemplate.update(
                "UPDATE %s SET is_active = %s WHERE app_id = ?"
                        .formatted(deploymentsTable, relationalDialect.booleanLiteral(false)),
                appId.trim()
        );
    }

    /** Remove all deployment history rows for an app (required before deleting applications). */
    public void deleteAll(String appId) {
        if (appId == null || appId.isBlank()) {
            return;
        }
        jdbcTemplate.update(
                "DELETE FROM %s WHERE app_id = ?".formatted(deploymentsTable),
                appId.trim()
        );
    }

    private BundleSnapshot mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new BundleSnapshot(
                UUID.fromString(rs.getString("id")),
                rs.getString("app_id"),
                rs.getString("bundle_version"),
                rs.getString("manifest_json"),
                rs.getString("operator_manifest_json"),
                rs.getTimestamp("deployed_at").toInstant(),
                rs.getBoolean("is_active")
        );
    }

    /** Author of a deployment row: principal name (or {@code system}) and actor kind wire value. */
    public record DeployAuthor(String deployedBy, String actorKind) {
    }

    public record BundleSnapshot(
            UUID id,
            String appId,
            String bundleVersion,
            String manifestJson,
            String operatorManifestJson,
            Instant deployedAt,
            boolean active
    ) {
    }
}
