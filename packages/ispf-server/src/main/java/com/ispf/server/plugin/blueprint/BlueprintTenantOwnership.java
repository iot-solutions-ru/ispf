package com.ispf.server.plugin.blueprint;

import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.server.tenant.TenantScopeService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Blueprint definitions are one platform catalog. A blueprint created by a tenant account carries the
 * tenant id in {@link #PARAM_OWNER_TENANT}; other tenants neither see nor change it. Blueprints without
 * an owner are platform blueprints: every tenant can read and apply them, only platform accounts change them.
 */
@Component
public class BlueprintTenantOwnership {

    public static final String PARAM_OWNER_TENANT = "ownerTenantId";

    /** No tenant scope (unit tests and callers without tenants). */
    public static final BlueprintTenantOwnership NONE = new BlueprintTenantOwnership(null);

    private final TenantScopeService tenantScopeService;

    public BlueprintTenantOwnership(TenantScopeService tenantScopeService) {
        this.tenantScopeService = tenantScopeService;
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

    /** Tenant callers always own what they create or change; only platform accounts may set the tag. */
    public Map<String, String> withOwner(Map<String, String> parameters, String existingOwner) {
        String tenantId = callerTenantId();
        Map<String, String> result = new LinkedHashMap<>(parameters != null ? parameters : Map.of());
        String owner = tenantId != null ? tenantId : result.getOrDefault(PARAM_OWNER_TENANT, existingOwner);
        if (owner == null || owner.isBlank()) {
            result.remove(PARAM_OWNER_TENANT);
        } else {
            result.put(PARAM_OWNER_TENANT, owner.trim());
        }
        return result;
    }

    public boolean isPathVisible(String path) {
        return tenantScopeService == null || tenantScopeService.isPathVisible(path, currentAuthentication());
    }

    public static String ownerTenantId(BlueprintDefinition model) {
        String owner = model.parameters() == null ? null : model.parameters().get(PARAM_OWNER_TENANT);
        return owner == null || owner.isBlank() ? null : owner.trim();
    }

    private static Authentication currentAuthentication() {
        return SecurityContextHolder.getContext().getAuthentication();
    }
}
