package com.ispf.server.tenant;

import com.ispf.core.object.ObjectTreeTenantContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Ownership of rows in platform tables that carry a nullable {@code tenant_id} column instead of an object path.
 * The owner is the tenant of the active {@link ObjectTreeTenantContext} scope; {@code NULL} means the platform.
 * An unscoped caller (global admin, startup, unscoped background work) sees every row, the global platform scope
 * sees platform rows only, and a tenant scope sees its own rows only.
 */
public final class TenantOwnedRows {

    private TenantOwnedRows() {
    }

    /** Tenant id to store on a row created in the active scope; {@code null} for platform rows. */
    public static String ownerTenantId() {
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        return scope.isTenant() ? scope.tenantId() : null;
    }

    public static boolean isVisible(String rowTenantId) {
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        if (scope.isUnscoped()) {
            return true;
        }
        if (scope.isGlobalPlatform()) {
            return rowTenantId == null;
        }
        return Objects.equals(scope.tenantId(), rowTenantId);
    }

    /** SQL predicate on {@code column} for the active scope, with its bind parameters. */
    public static Filter filter(String column) {
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        if (scope.isUnscoped()) {
            return new Filter("1 = 1", List.of());
        }
        if (scope.isGlobalPlatform()) {
            return new Filter(column + " IS NULL", List.of());
        }
        return new Filter(column + " = ?", List.of(scope.tenantId()));
    }

    /** Runs background work for a row in the scope of its owner: the tenant, or the global platform. */
    public static void runAsOwner(String rowTenantId, Runnable action) {
        if (rowTenantId == null || rowTenantId.isBlank()) {
            ObjectTreeTenantContext.runGlobalPlatform(action);
        } else {
            ObjectTreeTenantContext.runWithTenant(rowTenantId, action);
        }
    }

    public record Filter(String sql, List<Object> params) {

        /** Bind parameters: {@code leading} for the placeholders before the predicate, then the predicate's own. */
        public Object[] args(Object... leading) {
            List<Object> all = new ArrayList<>(Arrays.asList(leading));
            all.addAll(params);
            return all.toArray();
        }
    }
}
