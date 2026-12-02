package com.ispf.server.plugin.blueprint;

import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantStore;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Blueprint definitions are one platform catalog that only platform accounts change. A platform account can
 * restrict a blueprint to one tenant with {@link #PARAM_OWNER_TENANT}; other tenants neither see nor use it.
 * Blueprints without an owner are readable and usable by every tenant.
 */
@Component
public class BlueprintTenantOwnership {

    public static final String PARAM_OWNER_TENANT = BlueprintEngine.OWNER_TENANT_PARAM;

    /** No tenant scope (unit tests and callers without tenants). */
    public static final BlueprintTenantOwnership NONE = new BlueprintTenantOwnership(null, null);

    private final TenantScopeService tenantScopeService;
    private final TenantStore tenantStore;

    public BlueprintTenantOwnership(TenantScopeService tenantScopeService, TenantStore tenantStore) {
        this.tenantScopeService = tenantScopeService;
        this.tenantStore = tenantStore;
    }

    /** Tenant of the current caller, or {@code null} for platform accounts. */
    public String callerTenantId() {
        if (tenantScopeService == null) {
            return null;
        }
        return tenantScopeService.resolveTenantId(currentAuthentication()).orElse(null);
    }

    public boolean isVisible(BlueprintDefinition model) {
        return isVisibleTo(model, callerTenantId());
    }

    public static boolean isVisibleTo(BlueprintDefinition model, String tenantId) {
        String owner = ownerTenantId(model);
        return tenantId == null || owner == null || owner.equals(tenantId);
    }

    public BlueprintDefinition requireVisible(BlueprintDefinition model, String requested) {
        if (!isVisible(model)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Blueprint not found: " + requested);
        }
        return model;
    }

    public BlueprintDefinition requireModifiable(BlueprintDefinition model, String requested) {
        requireVisible(model, requested);
        if (callerTenantId() != null && ownerTenantId(model) == null) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Platform blueprints cannot be changed by tenant accounts: " + model.name()
            );
        }
        return model;
    }

    /**
     * Only platform accounts reach this (the controller refuses tenant callers first); a tenant caller would
     * still be stamped with its own id rather than trusted to set the tag.
     */
    public Map<String, String> withOwner(Map<String, String> parameters, String existingOwner) {
        String tenantId = callerTenantId();
        Map<String, String> result = new LinkedHashMap<>(parameters != null ? parameters : Map.of());
        String owner = tenantId != null ? tenantId : result.getOrDefault(PARAM_OWNER_TENANT, existingOwner);
        if (owner == null || owner.isBlank()) {
            result.remove(PARAM_OWNER_TENANT);
        } else {
            String trimmed = owner.trim();
            if (tenantStore != null && !trimmed.equals(existingOwner) && tenantStore.findById(trimmed).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown tenant for ownerTenantId: " + trimmed);
            }
            result.put(PARAM_OWNER_TENANT, trimmed);
        }
        return result;
    }

    public boolean isPathVisible(String path) {
        return tenantScopeService == null || tenantScopeService.isPathVisible(path, currentAuthentication());
    }

    public static String ownerTenantId(BlueprintDefinition model) {
        return BlueprintEngine.ownerTenantId(model);
    }

    private static Authentication currentAuthentication() {
        return SecurityContextHolder.getContext().getAuthentication();
    }
}
