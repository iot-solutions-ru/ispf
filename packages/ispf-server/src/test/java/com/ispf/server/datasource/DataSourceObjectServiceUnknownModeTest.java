package com.ispf.server.datasource;

import com.ispf.server.object.ObjectManager;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DataSourceObjectServiceUnknownModeTest {

    @Mock
    private ObjectManager objectManager;

    @Mock
    private TenantLocalDataAccessGuard tenantLocalDataAccessGuard;

    private DataSourceObjectService service;

    @BeforeEach
    void setUp() {
        service = new DataSourceObjectService(
                objectManager,
                null,
                null,
                null,
                null,
                tenantLocalDataAccessGuard,
                null
        );
    }

    @Test
    void unknownModeIsRejectedBeforeSave() {
        var request = writeRequest("NO_SUCH", "mode_proof", null);

        assertThatThrownBy(() -> service.create(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("connectionMode must be internal or external");
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void blankModeIsRejectedBeforeSave() {
        var request = writeRequest(" ", "mode_proof", null);

        assertThatThrownBy(() -> service.create(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("connectionMode must be internal or external");
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
    }

    @Test
    void unknownModeIsRejectedBeforeUpdate() {
        var request = new DataSourceObjectService.DataSourceWriteRequest(
                null, null, "NO_SUCH", null, null, null, null, null, null, null
        );

        assertThatThrownBy(() -> service.update("root.platform.data-sources.mode-proof", request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("connectionMode must be internal or external");
        verify(objectManager, never()).require(any());
    }

    @Test
    void paddedModesCanonicalize() {
        assertThat(DataSourceObjectService.canonicalConnectionMode(" External "))
                .isEqualTo(DataSourceConnectionResolver.MODE_EXTERNAL);
        assertThat(DataSourceObjectService.canonicalConnectionMode(" internal "))
                .isEqualTo(DataSourceConnectionResolver.MODE_INTERNAL);
        assertThat(DataSourceObjectService.canonicalConnectionMode(null)).isNull();
    }

    @Test
    void updateWithoutConnectionModeSkipsCanonicalReject() {
        assertThat(DataSourceObjectService.canonicalConnectionMode(null)).isNull();
    }

    @Test
    void tenantPaddedExternalWithForbiddenJdbcUrlIsDenied() {
        when(tenantLocalDataAccessGuard.isTenantCaller()).thenReturn(true);
        org.mockito.Mockito.doThrow(new AccessDeniedException("jdbcUrl not allowed"))
                .when(tenantLocalDataAccessGuard)
                .requireAllowedJdbcUrl("jdbc:postgresql://127.0.0.1/platform");

        var request = writeRequest(" external ", null, "jdbc:postgresql://127.0.0.1/platform");

        assertThatThrownBy(() -> service.create(request))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("jdbcUrl not allowed");
        verify(tenantLocalDataAccessGuard).requireExternalConnectionMode("external");
        verify(tenantLocalDataAccessGuard).requireAllowedJdbcUrl("jdbc:postgresql://127.0.0.1/platform");
        verify(objectManager, never()).create(any(), any(), any(), any(), any(), any());
    }

    private static DataSourceObjectService.DataSourceWriteRequest writeRequest(
            String connectionMode,
            String schemaName,
            String jdbcUrl
    ) {
        return new DataSourceObjectService.DataSourceWriteRequest(
                "mode-proof",
                "mode-proof",
                connectionMode,
                schemaName,
                jdbcUrl,
                null,
                null,
                null,
                2,
                null
        );
    }
}
