package com.ispf.server.tenant;

import com.ispf.server.application.data.PlatformSqlCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantStoreHasAnyTenantTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PlatformSqlCatalog catalog = mock(PlatformSqlCatalog.class);

    private TenantStore store() {
        when(catalog.table(any())).thenAnswer(invocation -> invocation.getArgument(0));
        return new TenantStore(jdbc, catalog);
    }

    @Test
    void negativeAnswerIsCachedBrieflyButAReplicatedTenantChangeClosesTheTreeAtOnce() {
        when(jdbc.queryForObject(any(String.class), eq(Long.class))).thenReturn(0L, 1L);
        TenantStore store = store();

        assertThat(store.hasAnyTenant()).isFalse();
        assertThat(store.hasAnyTenant()).isFalse();
        verify(jdbc, times(1)).queryForObject(any(String.class), eq(Long.class));

        store.onTenantNamespaceChanged(new TenantNamespaceChangedEvent("root.tenant.acme"));

        assertThat(store.hasAnyTenant()).isTrue();
    }

    @Test
    void anAnswerReadBeforeAnInvalidationIsNeverStored() {
        TenantStore[] holder = new TenantStore[1];
        when(jdbc.queryForObject(any(String.class), eq(Long.class))).thenAnswer(invocation -> {
            holder[0].onTenantNamespaceChanged(new TenantNamespaceChangedEvent("root.tenant.acme"));
            return 0L;
        }).thenReturn(1L);
        holder[0] = store();

        assertThat(holder[0].hasAnyTenant()).isFalse();
        assertThat(holder[0].hasAnyTenant()).isTrue();
    }

    @Test
    void positiveAnswerIsCachedAndLookupFailureIsReportedAsUnavailable() {
        when(jdbc.queryForObject(any(String.class), eq(Long.class))).thenReturn(2L);
        TenantStore store = store();
        assertThat(store.hasAnyTenant()).isTrue();
        assertThat(store.hasAnyTenant()).isTrue();
        verify(jdbc, times(1)).queryForObject(any(String.class), eq(Long.class));

        JdbcTemplate failing = mock(JdbcTemplate.class);
        when(failing.queryForObject(any(String.class), eq(Long.class)))
                .thenThrow(new DataAccessResourceFailureException("db down"));
        assertThatThrownBy(() -> new TenantStore(failing, catalog).hasAnyTenant())
                .isInstanceOf(TenantDirectoryUnavailableException.class);
    }
}
