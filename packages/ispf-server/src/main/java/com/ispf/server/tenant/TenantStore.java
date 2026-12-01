package com.ispf.server.tenant;

import com.ispf.server.application.data.PlatformSqlCatalog;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

@Repository
public class TenantStore {

    private static final long PRESENT_TTL_MS = 30_000L;
    private static final long ABSENT_TTL_MS = 2_000L;

    private final JdbcTemplate jdbcTemplate;
    private final String tenantsTable;
    private final String usersTable;
    private final AtomicLong presenceGeneration = new AtomicLong();
    private volatile PresenceState presence = new PresenceState(true, 0L, -1L);

    public TenantStore(JdbcTemplate jdbcTemplate, PlatformSqlCatalog platformSqlCatalog) {
        this.jdbcTemplate = jdbcTemplate;
        this.tenantsTable = platformSqlCatalog.table("platform_tenants");
        this.usersTable = platformSqlCatalog.table("platform_users");
    }

    public List<Tenant> listAll() {
        return jdbcTemplate.query("""
                SELECT tenant_id, display_name, enabled, max_devices, max_objects, created_at, updated_at
                FROM %s
                ORDER BY tenant_id
                """.formatted(tenantsTable),
                (rs, rowNum) -> mapRow(rs)
        );
    }

    /**
     * True when at least one tenant is registered, i.e. the deployment is multi-tenant. A positive answer is
     * cached for {@link #PRESENT_TTL_MS}, a negative one only for {@link #ABSENT_TTL_MS}. Every tenant
     * insert/delete on this node and every replicated {@code root.tenant.*} change from another node
     * ({@link TenantNamespaceChangedEvent}) drops the cache at once, and a result read before such an
     * invalidation is never stored (generation check). The short negative TTL is only the backstop for a missed
     * event. A failed lookup counts as "tenants exist" (fail closed).
     */
    public boolean hasAnyTenant() {
        long now = System.currentTimeMillis();
        PresenceState state = presence;
        long generationBefore = presenceGeneration.get();
        if (state.generation() == generationBefore
                && now - state.checkedAtMs() <= (state.present() ? PRESENT_TTL_MS : ABSENT_TTL_MS)) {
            return state.present();
        }
        boolean present;
        try {
            Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM %s".formatted(tenantsTable), Long.class);
            present = count != null && count > 0;
        } catch (RuntimeException ex) {
            throw new TenantDirectoryUnavailableException("Tenant directory unavailable; retry later", ex);
        }
        if (presenceGeneration.get() == generationBefore) {
            presence = new PresenceState(present, now, generationBefore);
        }
        return present;
    }

    @EventListener
    public void onTenantNamespaceChanged(TenantNamespaceChangedEvent event) {
        invalidateTenantsPresent();
    }

    private void invalidateTenantsPresent() {
        presenceGeneration.incrementAndGet();
    }

    /** Drops the cache now and again once the surrounding transaction ends, so a pre-commit read cannot stick. */
    private void invalidateTenantsPresentAroundTransaction() {
        invalidateTenantsPresent();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    invalidateTenantsPresent();
                }
            });
        }
    }

    private record PresenceState(boolean present, long checkedAtMs, long generation) {
    }

    public Optional<Tenant> findById(String tenantId) {
        List<Tenant> rows = jdbcTemplate.query("""
                SELECT tenant_id, display_name, enabled, max_devices, max_objects, created_at, updated_at
                FROM %s
                WHERE tenant_id = ?
                """.formatted(tenantsTable),
                (rs, rowNum) -> mapRow(rs),
                tenantId
        );
        return rows.stream().findFirst();
    }

    public Tenant insert(TenantDraft draft) {
        Instant now = Instant.now();
        jdbcTemplate.update("""
                INSERT INTO %s (tenant_id, display_name, enabled, max_devices, max_objects, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """.formatted(tenantsTable),
                draft.tenantId(),
                draft.displayName(),
                draft.enabled(),
                draft.maxDevices(),
                draft.maxObjects(),
                Timestamp.from(now),
                Timestamp.from(now)
        );
        invalidateTenantsPresentAroundTransaction();
        return findById(draft.tenantId()).orElseThrow();
    }

    public void delete(String tenantId) {
        jdbcTemplate.update("DELETE FROM %s WHERE tenant_id = ?".formatted(tenantsTable), tenantId);
        invalidateTenantsPresentAroundTransaction();
    }

    public Optional<String> findTenantIdForUser(String username) {
        List<String> rows = jdbcTemplate.query(
                "SELECT tenant_id FROM %s WHERE username = ?".formatted(usersTable),
                (rs, rowNum) -> rs.getString("tenant_id"),
                username
        );
        return rows.stream()
                .filter(value -> value != null && !value.isBlank())
                .findFirst();
    }

    public void assignUserTenant(String username, String tenantId) {
        int updated = jdbcTemplate.update(
                "UPDATE %s SET tenant_id = ?, updated_at = ? WHERE username = ?".formatted(usersTable),
                tenantId,
                Timestamp.from(Instant.now()),
                username
        );
        if (updated == 0) {
            throw new IllegalArgumentException("User not found: " + username);
        }
    }

    public void clearUserTenant(String username) {
        jdbcTemplate.update(
                "UPDATE %s SET tenant_id = NULL, updated_at = ? WHERE username = ?".formatted(usersTable),
                Timestamp.from(Instant.now()),
                username
        );
    }

    public List<String> listUsernamesForTenant(String tenantId) {
        return jdbcTemplate.query(
                "SELECT username FROM %s WHERE tenant_id = ? ORDER BY username".formatted(usersTable),
                (rs, rowNum) -> rs.getString("username"),
                tenantId
        );
    }

    public void updateQuotas(String tenantId, TenantQuotas quotas) {
        jdbcTemplate.update("""
                UPDATE %s
                SET max_devices = ?, max_objects = ?, updated_at = ?
                WHERE tenant_id = ?
                """.formatted(tenantsTable),
                quotas.maxDevices(),
                quotas.maxObjects(),
                Timestamp.from(Instant.now()),
                tenantId
        );
    }

    private static Tenant mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Tenant(
                rs.getString("tenant_id"),
                rs.getString("display_name"),
                rs.getBoolean("enabled"),
                (Integer) rs.getObject("max_devices"),
                (Integer) rs.getObject("max_objects"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }
}
