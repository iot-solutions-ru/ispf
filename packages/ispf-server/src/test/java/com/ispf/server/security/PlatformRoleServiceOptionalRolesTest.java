package com.ispf.server.security;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.tenant.TenantScopeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PlatformRoleServiceOptionalRolesTest {

    @Mock
    private PlatformRoleStore roleStore;
    @Mock
    private PlatformUserStore userStore;
    @Mock
    private PlatformUserObjectTreeService objectTreeService;
    @Mock
    private ObjectManager objectManager;
    @Mock
    private TenantScopeService tenantScopeService;

    private PlatformRoleService roleService;

    @BeforeEach
    void setUp() {
        roleService = new PlatformRoleService(
                roleStore,
                userStore,
                objectTreeService,
                objectManager,
                new ObjectMapper(),
                tenantScopeService
        );
    }

    @Test
    void emptyAndNullListsStayAllowed() {
        assertThatCode(() -> roleService.validateOptionalRoleNames(null)).doesNotThrowAnyException();
        assertThatCode(() -> roleService.validateOptionalRoleNames(List.of())).doesNotThrowAnyException();
    }

    @Test
    void blankNullAndUnknownNamesAreRejected() {
        assertThatThrownBy(() -> roleService.validateOptionalRoleNames(List.of("  ")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invoke role must not be blank");
        assertThatThrownBy(() -> roleService.validateOptionalRoleNames(Arrays.asList((String) null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invoke role must not be blank");
        assertThatThrownBy(() -> roleService.validateOptionalRoleNames(List.of("noSuchRole")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown role: noSuchRole");
    }

    @Test
    void existingRoleIsAccepted() {
        when(roleStore.findByName("admin")).thenReturn(Optional.of(role("admin", null)));

        assertThatCode(() -> roleService.validateOptionalRoleNames(List.of("admin"))).doesNotThrowAnyException();
    }

    @Test
    void roleFromAnotherTenantIsRejected() {
        when(roleStore.findByName("other")).thenReturn(Optional.of(role("other", "tenant-b")));

        assertThatThrownBy(() -> ObjectTreeTenantContext.runWithTenant(
                "tenant-a",
                () -> roleService.validateOptionalRoleNames(List.of("other"))
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Role belongs to another tenant: other");
    }

    @Test
    void sharedRoleIsAcceptedFromATenantCaller() {
        when(roleStore.findByName("admin")).thenReturn(Optional.of(role("admin", null)));

        ObjectTreeTenantContext.runWithTenant(
                "tenant-a",
                () -> roleService.validateOptionalRoleNames(List.of("admin"))
        );
    }

    @Test
    void roleOfTheSameTenantIsAccepted() {
        when(roleStore.findByName("mine")).thenReturn(Optional.of(role("mine", "tenant-a")));

        ObjectTreeTenantContext.runWithTenant(
                "tenant-a",
                () -> roleService.validateOptionalRoleNames(List.of("mine"))
        );
    }

    @Test
    void alreadyStoredNamesAreNotRechecked() {
        assertThat(PlatformRoleService.rolesNotAlreadyStored(List.of("admin", "extra"), List.of("admin")))
                .containsExactly("extra");
        assertThat(PlatformRoleService.rolesNotAlreadyStored(List.of("admin"), List.of("admin")))
                .isEmpty();
        assertThat(PlatformRoleService.rolesNotAlreadyStored(null, List.of("admin"))).isEmpty();
    }

    private static PlatformRoleStore.PlatformRole role(String name, String tenantId) {
        Instant now = Instant.parse("2026-12-03T00:00:00Z");
        return new PlatformRoleStore.PlatformRole(name, name, "", false, tenantId, now, now);
    }
}
