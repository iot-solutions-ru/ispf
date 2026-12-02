package com.ispf.server.application.bundle;

import com.ispf.server.audit.AuditActorResolver;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.tenant.TenantScopeService;
import tools.jackson.databind.ObjectMapper;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public final class BundleChangeAuditFixtures {

    private BundleChangeAuditFixtures() {
    }

    public static BundleChangeAudit recording(AuditEventService auditEventService) {
        return recording(auditEventService, mock(ApplicationBundleSnapshotStore.class));
    }

    public static BundleChangeAudit recording(
            AuditEventService auditEventService,
            ApplicationBundleSnapshotStore snapshotStore
    ) {
        TenantScopeService tenantScopeService = mock(TenantScopeService.class);
        when(tenantScopeService.resolveTenantId(any())).thenReturn(Optional.empty());
        return new BundleChangeAudit(
                auditEventService,
                new AuditActorResolver(tenantScopeService),
                snapshotStore,
                new ObjectMapper()
        );
    }
}
