package com.ispf.server.plugin.blueprint;

import com.ispf.expression.ExpressionEngine;
import com.ispf.core.object.ObjectTree;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.server.function.FunctionDeployAuthzService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.PlatformRoleService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class BlueprintPluginConfig {

    @Bean
    BlueprintRegistry blueprintRegistry() {
        return new BlueprintRegistry();
    }

    @Bean
    ExpressionEngine expressionEngine() {
        return new ExpressionEngine();
    }

    @Bean
    BlueprintEngine blueprintEngine(
            BlueprintRegistry blueprintRegistry,
            ObjectTree objectTree,
            ExpressionEngine expressionEngine
    ) {
        return new BlueprintEngine(blueprintRegistry, objectTree, expressionEngine);
    }

    @Bean
    TypedBlueprintFacade mixinBlueprintFacade(
            BlueprintRegistry blueprintRegistry,
            BlueprintEngine blueprintEngine,
            BlueprintPersistenceService blueprintPersistence,
            BlueprintApplicationService blueprintApplicationService,
            ObjectManager objectManager,
            WatchMixinIndex watchMixinIndex,
            BlueprintTenantOwnership blueprintTenantOwnership,
            ObjectProvider<FunctionDeployAuthzService> functionDeployAuthzService,
            PlatformRoleService platformRoleService
    ) {
        TypedBlueprintFacade facade = new TypedBlueprintFacade(
                BlueprintType.MIXIN,
                blueprintRegistry,
                blueprintEngine,
                blueprintPersistence,
                blueprintApplicationService,
                objectManager,
                watchMixinIndex,
                blueprintTenantOwnership,
                functionDeployAuthzService
        );
        facade.setPlatformRoleService(platformRoleService);
        return facade;
    }

    @Bean
    TypedBlueprintFacade instanceTypeFacade(
            BlueprintRegistry blueprintRegistry,
            BlueprintEngine blueprintEngine,
            BlueprintPersistenceService blueprintPersistence,
            BlueprintApplicationService blueprintApplicationService,
            ObjectManager objectManager,
            WatchMixinIndex watchMixinIndex,
            BlueprintTenantOwnership blueprintTenantOwnership,
            ObjectProvider<FunctionDeployAuthzService> functionDeployAuthzService,
            PlatformRoleService platformRoleService
    ) {
        TypedBlueprintFacade facade = new TypedBlueprintFacade(
                BlueprintType.INSTANCE,
                blueprintRegistry,
                blueprintEngine,
                blueprintPersistence,
                blueprintApplicationService,
                objectManager,
                watchMixinIndex,
                blueprintTenantOwnership,
                functionDeployAuthzService
        );
        facade.setPlatformRoleService(platformRoleService);
        return facade;
    }

    @Bean
    TypedBlueprintFacade singletonBlueprintFacade(
            BlueprintRegistry blueprintRegistry,
            BlueprintEngine blueprintEngine,
            BlueprintPersistenceService blueprintPersistence,
            BlueprintApplicationService blueprintApplicationService,
            ObjectManager objectManager,
            WatchMixinIndex watchMixinIndex,
            BlueprintTenantOwnership blueprintTenantOwnership,
            ObjectProvider<FunctionDeployAuthzService> functionDeployAuthzService,
            PlatformRoleService platformRoleService
    ) {
        TypedBlueprintFacade facade = new TypedBlueprintFacade(
                BlueprintType.SINGLETON,
                blueprintRegistry,
                blueprintEngine,
                blueprintPersistence,
                blueprintApplicationService,
                objectManager,
                watchMixinIndex,
                blueprintTenantOwnership,
                functionDeployAuthzService
        );
        facade.setPlatformRoleService(platformRoleService);
        return facade;
    }
}
