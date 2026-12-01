package com.ispf.core.object;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ObjectTreeTenantIsolationTest {

    private ObjectTree tree;

    @BeforeEach
    void setUp() {
        ObjectTreeTenantContext.clear();
        tree = new ObjectTree();
        registerFolder("root.platform", "platform-global", ObjectType.PLATFORM);
        registerFolder("root.platform.devices", "devices-global", ObjectType.DEVICES);
        registerFolder("root.platform.devices.global-dev", "dev-global", ObjectType.DEVICE);

        registerFolder("root.tenant", "tenants-root", ObjectType.CUSTOM);

        registerFolder("root.tenant.acme", "acme-root", ObjectType.TENANT);
        registerFolder("root.tenant.acme.platform", "acme-platform", ObjectType.PLATFORM);
        registerFolder("root.tenant.acme.platform.devices", "acme-devices", ObjectType.DEVICES);
        registerFolder("root.tenant.acme.platform.devices.pump-1", "acme-pump-1", ObjectType.DEVICE);

        registerFolder("root.tenant.beta", "beta-root", ObjectType.TENANT);
        registerFolder("root.tenant.beta.platform", "beta-platform", ObjectType.PLATFORM);
        registerFolder("root.tenant.beta.platform.devices", "beta-devices", ObjectType.DEVICES);
        registerFolder("root.tenant.beta.platform.devices.pump-2", "beta-pump-2", ObjectType.DEVICE);
    }

    @AfterEach
    void tearDown() {
        ObjectTreeTenantContext.clear();
    }

    private void registerFolder(String path, String id, ObjectType type) {
        tree.register(new PlatformObject(id, path, type, path, "", null));
    }

    @Test
    void tenantScopeResolvesOwnAndVirtualPlatformPathsAndHidesEverythingElse() {
        ObjectTreeTenantContext.runWithTenant("acme", () -> {
            assertThat(tree.findByPath("root")).isPresent();
            assertThat(tree.findByPath("root.platform"))
                    .get()
                    .extracting(PlatformObject::path)
                    .isEqualTo("root.tenant.acme.platform");
            assertThat(tree.findByPath("root.platform.devices.pump-1"))
                    .get()
                    .extracting(PlatformObject::path)
                    .isEqualTo("root.tenant.acme.platform.devices.pump-1");
            assertThat(tree.findByPath("root.tenant.acme.platform.devices.pump-1")).isPresent();

            // Navigation stubs and foreign tenants and global platform nodes must be invisible.
            assertThat(tree.findByPath("root.tenant")).isEmpty();
            assertThat(tree.findByPath("root.tenant.acme")).isEmpty();
            assertThat(tree.findByPath("root.tenant.beta")).isEmpty();
            assertThat(tree.findByPath("root.tenant.beta.platform")).isEmpty();
            assertThat(tree.findByPath("root.tenant.beta.platform.devices.pump-2")).isEmpty();
            assertThat(tree.findByPath("root.platform.devices.global-dev")).isEmpty();

            assertThatThrownBy(() -> tree.require("root.tenant.beta.platform.devices.pump-2"))
                    .isInstanceOf(ObjectNotFoundException.class)
                    .hasMessageContaining("root.tenant.beta.platform.devices.pump-2");
            assertThatThrownBy(() -> tree.require("root.platform.devices.global-dev"))
                    .isInstanceOf(ObjectNotFoundException.class)
                    .hasMessage("Object not found: root.platform.devices.global-dev");
        });
        assertThat(ObjectTreeTenantContext.current().isUnscoped()).isTrue();
    }

    @Test
    void tenantScopeHidesForeignAndGlobalIds() {
        ObjectTreeTenantContext.runWithTenant("acme", () -> {
            assertThat(tree.findById("root")).isPresent();
            assertThat(tree.findById("acme-pump-1")).isPresent();
            assertThat(tree.findById("beta-pump-2")).isEmpty();
            assertThat(tree.findById("dev-global")).isEmpty();
            assertThat(tree.findById("platform-global")).isEmpty();
            assertThat(tree.findById("tenants-root")).isEmpty();
            assertThat(tree.findById("acme-root")).isEmpty();
        });
    }

    @Test
    void tenantScopeChildrenPrefixTypesAndAllAreStrictlyPartitioned() {
        ObjectTreeTenantContext.runWithTenant("acme", () -> {
            assertThat(tree.childrenOf("root"))
                    .extracting(PlatformObject::path)
                    .containsExactly("root.tenant.acme.platform");
            assertThat(tree.childrenOf("root.platform"))
                    .extracting(PlatformObject::path)
                    .containsExactly("root.tenant.acme.platform.devices");
            assertThat(tree.childrenOf("root.tenant")).isEmpty();
            assertThat(tree.childrenOf("root.tenant.beta.platform")).isEmpty();

            assertThat(tree.findByTypes(Set.of(ObjectType.DEVICE)))
                    .extracting(PlatformObject::path)
                    .containsExactly("root.tenant.acme.platform.devices.pump-1");
            assertThat(tree.findCandidates("root.platform.devices", Set.of(ObjectType.DEVICE)))
                    .extracting(PlatformObject::path)
                    .containsExactly("root.tenant.acme.platform.devices.pump-1");
            assertThat(tree.findByPathPrefix("root.platform.devices"))
                    .extracting(PlatformObject::path)
                    .containsExactlyInAnyOrder(
                            "root.tenant.acme.platform.devices",
                            "root.tenant.acme.platform.devices.pump-1"
                    );
            assertThat(tree.findByPathPrefix("root.tenant")).isEmpty();
            assertThat(tree.findByPathPrefix("root.tenant.")).isEmpty();
            assertThat(tree.findByPathPrefix("root.tenant.beta")).isEmpty();
            assertThat(tree.findByPathPrefix("root.platform_other")).isEmpty();
            assertThat(tree.all())
                    .extracting(PlatformObject::path)
                    .containsExactlyInAnyOrder(
                            "root",
                            "root.tenant.acme.platform",
                            "root.tenant.acme.platform.devices",
                            "root.tenant.acme.platform.devices.pump-1"
                    );
        });
    }

    @Test
    void rejectsTraversalSlashesAndMalformedPaths() {
        ObjectTreeTenantContext.runWithTenant("acme", () -> {
            for (String bad : new String[]{
                    "root..platform",
                    "root.tenant.acme.platform.devices..pump-1",
                    "root.tenant.acme.platform.devices...",
                    "root.tenant.acme.platform.devices.pump-1.",
                    ".root.platform",
                    "root.platform.devices/../tenant.beta",
                    "root/platform",
                    "root\\platform",
                    "root.platform\0",
                    " root.platform.devices.pump-1 ",
                    "foreign.root",
                    "../beta"
            }) {
                assertThat(tree.findByPath(bad)).as("findByPath(%s)", bad).isEmpty();
                assertThat(tree.findByPathPrefix(bad)).as("findByPathPrefix(%s)", bad).isEmpty();
                assertThatThrownBy(() -> tree.require(bad))
                        .isInstanceOf(ObjectNotFoundException.class);
            }

            assertThatThrownBy(() -> tree.resolveChildPath("root.platform", ".."))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> tree.resolveChildPath("root.platform", "a/b"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> tree.resolveChildPath("root.platform", "a\\b"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> tree.resolveChildPath("root", "bypass"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> tree.resolveChildPath("root.tenant.beta.platform", "x"))
                    .isInstanceOf(ObjectNotFoundException.class);
            assertThat(tree.resolveChildPath("root.platform.devices", "pump-9"))
                    .isEqualTo("root.tenant.acme.platform.devices.pump-9");
        });
    }

    @Test
    void tenantCannotRegisterUpdateOrDeleteForeignOrGlobalObjects() {
        ObjectTreeTenantContext.runWithTenant("acme", () -> {
            assertThatThrownBy(() -> registerFolder("root.tenant.beta.platform.devices.evil", "evil-1", ObjectType.DEVICE))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> registerFolder("root.platform.devices.evil", "evil-2", ObjectType.DEVICE))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> tree.updateNodeType("root.tenant.beta.platform.devices.pump-2", ObjectType.CUSTOM))
                    .isInstanceOf(ObjectNotFoundException.class);
            assertThatThrownBy(() -> tree.delete("root.tenant.beta.platform.devices.pump-2"))
                    .isInstanceOf(ObjectNotFoundException.class);
            assertThatThrownBy(() -> tree.delete("root.platform.devices.global-dev"))
                    .isInstanceOf(ObjectNotFoundException.class);

            // Virtual path update and delete stay confined to acme.
            tree.updateNodeType("root.platform.devices.pump-1", ObjectType.VISUAL_GROUP);
            assertThat(tree.require("root.tenant.acme.platform.devices.pump-1").type()).isEqualTo(ObjectType.VISUAL_GROUP);
            tree.delete("root.platform.devices.pump-1");
            assertThat(tree.findByPath("root.tenant.acme.platform.devices.pump-1")).isEmpty();
        });

        assertThat(tree.findByPath("root.tenant.beta.platform.devices.pump-2")).isPresent();
        assertThat(tree.findByPath("root.platform.devices.global-dev")).isPresent();
    }

    @Test
    void globalPlatformScopeHidesAllTenantsAndForOwnerPathNeverEscalatesTenant() {
        ObjectTreeTenantContext.runGlobalPlatform(() -> {
            assertThat(tree.findByPath("root.platform.devices.global-dev")).isPresent();
            assertThat(tree.findByPath("root.tenant")).isEmpty();
            assertThat(tree.findByPath("root.tenant.acme.platform.devices.pump-1")).isEmpty();
            assertThat(tree.findById("acme-pump-1")).isEmpty();
            assertThat(tree.findById("dev-global")).isPresent();
            assertThat(tree.findByTypes(Set.of(ObjectType.DEVICE)))
                    .extracting(PlatformObject::path)
                    .containsExactly("root.platform.devices.global-dev");
            assertThat(tree.findByPathPrefix("root"))
                    .extracting(PlatformObject::path)
                    .containsExactlyInAnyOrder(
                            "root",
                            "root.platform",
                            "root.platform.devices",
                            "root.platform.devices.global-dev"
                    );
            assertThat(tree.findByPathPrefix("root.tenant")).isEmpty();
        });

        // Background owner helpers bind tenant or global platform automatically.
        ObjectTreeTenantContext.runForOwnerPath("root.tenant.beta.platform.alert-rules.r1", () -> {
            assertThat(tree.findByPath("root.platform.devices.pump-2")).isPresent();
            assertThat(tree.findByPath("root.tenant.acme.platform.devices.pump-1")).isEmpty();
            assertThat(tree.findByPath("root.platform.devices.global-dev")).isEmpty();

            // Nested call with virtual or foreign owner path inside active tenant must never widen scope.
            ObjectTreeTenantContext.runForOwnerPath("root.platform.alert-rules.r1", () ->
                    assertThat(tree.findByPath("root.platform.devices.global-dev")).isEmpty()
            );
            ObjectTreeTenantContext.runForOwnerPath("root.tenant.acme.platform.alert-rules.r1", () ->
                    assertThat(tree.findByPath("root.tenant.acme.platform.devices.pump-1")).isEmpty()
            );
        });

        ObjectTreeTenantContext.runForOwnerPath("root.platform.alert-rules.r-global", () -> {
            assertThat(tree.findByPath("root.platform.devices.global-dev")).isPresent();
            assertThat(tree.findByPath("root.tenant.acme.platform.devices.pump-1")).isEmpty();
        });

        assertThat(ObjectTreeTenantContext.current().isUnscoped()).isTrue();
    }
}
