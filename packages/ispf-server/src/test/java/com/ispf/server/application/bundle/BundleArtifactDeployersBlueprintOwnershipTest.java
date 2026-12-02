package com.ispf.server.application.bundle;

import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.expression.ExpressionEngine;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintException;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.server.application.function.ApplicationFunctionStore;
import com.ispf.server.application.bundle.ApplicationBundleDeployService.BundleBlueprint;
import com.ispf.server.automation.AutomationTreeService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.plugin.blueprint.BlueprintPersistenceService;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BundleArtifactDeployersBlueprintOwnershipTest {

    private BlueprintRegistry registry;
    private BlueprintEngine engine;
    private BlueprintPersistenceService persistence;
    private BundleArtifactDeployers deployers;

    @BeforeEach
    void setUp() {
        ObjectTree tree = new ObjectTree();
        tree.register(new PlatformObject(UUID.randomUUID().toString(), "root.platform", ObjectType.CUSTOM,
                "Platform", null, null));
        registry = new BlueprintRegistry();
        engine = new BlueprintEngine(registry, tree, new ExpressionEngine());
        persistence = mock(BlueprintPersistenceService.class);
        deployers = new BundleArtifactDeployers(
                mock(ObjectManager.class),
                mock(AutomationTreeService.class),
                mock(ApplicationFunctionStore.class),
                engine,
                registry,
                persistence,
                new ObjectMapper());
    }

    @Test
    void bundlesDoNotTakeOverATenantBlueprint() {
        BlueprintDefinition tenantOwned = engine.createBlueprint(blueprint("shared-name",
                Map.of(BlueprintEngine.OWNER_TENANT_PARAM, "alpha")));

        assertThatThrownBy(() -> deployers.deployBlueprint(bundleBlueprint("shared-name", null)))
                .isInstanceOf(BlueprintException.class)
                .hasMessageContaining("tenant");

        assertThat(registry.findByName("shared-name")).contains(tenantOwned);
        verify(persistence, never()).persist(any(), anyBoolean());
    }

    @Test
    void bundlesDoNotTakeOverAStoredTenantBlueprintMissingFromTheRegistry() {
        when(persistence.findOwnerTenantByName("stored-only")).thenReturn(Optional.of("alpha"));

        assertThatThrownBy(() -> deployers.deployBlueprint(bundleBlueprint("stored-only", null)))
                .isInstanceOf(BlueprintException.class)
                .hasMessageContaining("tenant");

        assertThat(registry.findByName("stored-only")).isEmpty();
        verify(persistence, never()).persist(any(), anyBoolean());
    }

    @Test
    void bundleBlueprintsAreAlwaysPlatformBlueprints() throws Exception {
        deployers.deployBlueprint(bundleBlueprint("bundle-bp",
                Map.of(BlueprintEngine.OWNER_TENANT_PARAM, "alpha", "category", "demo")));

        BlueprintDefinition deployed = registry.findByName("bundle-bp").orElseThrow();
        assertThat(BlueprintEngine.ownerTenantId(deployed)).isNull();
        assertThat(deployed.parameters()).containsEntry("category", "demo");
    }

    private static BundleBlueprint bundleBlueprint(String name, Map<String, String> parameters) {
        return new BundleBlueprint(name, "", BlueprintType.INSTANCE, ObjectType.DEVICE, null,
                null, null, null, null, null, null, parameters);
    }

    private static BlueprintDefinition blueprint(String name, Map<String, String> parameters) {
        return new BlueprintDefinition(UUID.randomUUID().toString(), name, "", BlueprintType.INSTANCE,
                ObjectType.DEVICE, "", List.of(), List.of(), List.of(), List.of(), parameters,
                Instant.now(), Instant.now());
    }
}
