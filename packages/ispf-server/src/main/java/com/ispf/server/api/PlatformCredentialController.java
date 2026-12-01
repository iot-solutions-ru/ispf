package com.ispf.server.api;

import com.ispf.server.security.PlatformCredentialService;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Credentials are keyed by a tree path (which need not hold an object), so access follows the path: it is resolved
 * in the caller's tenant partition, must be inside the caller's scope and needs read / write access.
 */
@RestController
@RequestMapping("/api/v1/credentials")
public class PlatformCredentialController {

    private final PlatformCredentialService credentialService;
    private final ObjectAccessService objectAccessService;
    private final TenantScopeService tenantScopeService;
    private final TenantVirtualRootService tenantVirtualRootService;

    public PlatformCredentialController(
            PlatformCredentialService credentialService,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        this.credentialService = credentialService;
        this.objectAccessService = objectAccessService;
        this.tenantScopeService = tenantScopeService;
        this.tenantVirtualRootService = tenantVirtualRootService;
    }

    @GetMapping("/by-path")
    public Map<String, Object> describe(@RequestParam String path, Authentication authentication) {
        String canonical = resolveScopedPath(path, authentication);
        objectAccessService.requireRead(canonical, authentication);
        return withClientPath(credentialService.describe(canonical), path);
    }

    @PutMapping("/by-path")
    public Map<String, Object> upsert(
            @RequestParam String path,
            @RequestBody UpsertCredentialRequest request,
            Authentication authentication
    ) {
        String canonical = resolveScopedPath(path, authentication);
        objectAccessService.requireWrite(canonical, authentication);
        return withClientPath(
                credentialService.upsert(canonical, request.kind(), request.secret(), request.metadata()),
                path
        );
    }

    private String resolveScopedPath(String path, Authentication authentication) {
        if (path == null || path.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "path is required");
        }
        String canonical = tenantVirtualRootService.toCanonical(path.trim(), authentication);
        tenantScopeService.requirePathInScope(canonical, authentication);
        return canonical;
    }

    private static Map<String, Object> withClientPath(Map<String, Object> result, String path) {
        Map<String, Object> copy = new LinkedHashMap<>(result);
        copy.put("objectPath", path.trim());
        return copy;
    }

    public record UpsertCredentialRequest(String kind, String secret, Map<String, Object> metadata) {
    }
}
