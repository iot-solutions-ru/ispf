package com.ispf.server.sim;

import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Shared ACL / tenant-scope checks for sim run control (REST and {@code /ws/sim}).
 */
@Component
public class SimRunAccessGuard {

    private final SimExperimentService experimentService;
    private final ObjectAccessService objectAccessService;
    private TenantScopeService tenantScopeService;
    private TenantVirtualRootService tenantVirtualRootService;

    public SimRunAccessGuard(
            SimExperimentService experimentService,
            ObjectAccessService objectAccessService
    ) {
        this.experimentService = experimentService;
        this.objectAccessService = objectAccessService;
    }

    @Autowired(required = false)
    void setTenantServices(
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        this.tenantScopeService = tenantScopeService;
        this.tenantVirtualRootService = tenantVirtualRootService;
    }

    public void requireReadRun(UUID runId, Authentication authentication) {
        String modelPath = experimentService.modelPathOfRun(runId);
        String canonical = canonicalPath(modelPath, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireRead(canonical, authentication);
    }

    public void requireWriteRun(UUID runId, Authentication authentication) {
        String modelPath = experimentService.modelPathOfRun(runId);
        String canonical = canonicalPath(modelPath, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireWrite(canonical, authentication);
    }

    public String canonicalPath(String path, Authentication authentication) {
        if (path == null || tenantVirtualRootService == null) {
            return path;
        }
        return tenantVirtualRootService.toCanonical(path, authentication);
    }

    public String toVirtualPath(String path, Authentication authentication) {
        if (path == null || tenantVirtualRootService == null) {
            return path;
        }
        return tenantVirtualRootService.toVirtual(path, authentication);
    }

    public void requireScope(String path, Authentication authentication) {
        if (tenantScopeService != null && path != null && !path.isBlank()) {
            tenantScopeService.requirePathInScope(path, authentication);
        }
    }
}
