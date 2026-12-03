package com.ispf.server.plugin.blueprint;

import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintException;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.plugin.blueprint.dto.BlueprintDto;
import com.ispf.server.security.PlatformRoleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TypedBlueprintFacadeTest {

    private static final String HUB_PATH = "root.platform.singleton-blueprints.parity-hub-v1";

    @Mock
    private BlueprintRegistry blueprintRegistry;
    @Mock
    private BlueprintEngine blueprintEngine;
    @Mock
    private BlueprintPersistenceService blueprintPersistence;
    @Mock
    private BlueprintApplicationService blueprintApplicationService;
    @Mock
    private ObjectManager objectManager;
    @Mock
    private PlatformRoleService platformRoleService;

    private TypedBlueprintFacade facade;

    @BeforeEach
    void setUp() {
        facade = new TypedBlueprintFacade(
                BlueprintType.SINGLETON,
                blueprintRegistry,
                blueprintEngine,
                blueprintPersistence,
                blueprintApplicationService,
                objectManager
        );
    }

    @Test
    void singletonInstanceUsesTheSamePathAsTheAgent() {
        BlueprintDefinition model = hubBlueprint();
        PlatformObject hub = new PlatformObject("1", HUB_PATH, ObjectType.CUSTOM, "Parity hub", "", null);
        when(blueprintRegistry.requireById(model.id())).thenReturn(model);
        when(blueprintApplicationService.ensureSingletonInstanceWithRules(model.id())).thenReturn(hub);

        assertThat(facade.singletonInstance(model.id())).isSameAs(hub);
        verify(blueprintEngine, never()).ensureSingletonInstance(any());
    }

    @Test
    void singletonInstanceReportsContributionFailureAsBadRequest() {
        BlueprintDefinition model = hubBlueprint();
        when(blueprintRegistry.requireById(model.id())).thenReturn(model);
        when(blueprintApplicationService.ensureSingletonInstanceWithRules(model.id()))
                .thenThrow(new IllegalArgumentException("alert template is invalid"));

        assertThatThrownBy(() -> facade.singletonInstance(model.id()))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getReason()).isEqualTo("alert template is invalid");
                });
    }

    @Test
    void instanceTypeCreateRejectsAnUnknownInvokeRoleBeforeSave() {
        TypedBlueprintFacade instanceTypes = instanceTypeFacade();
        FunctionDescriptor function = functionWithRoles("ping", List.of("noSuchRole"));
        doThrow(new IllegalArgumentException("Unknown role: noSuchRole"))
                .when(platformRoleService).validateOptionalRoleNames(List.of("noSuchRole"));

        assertThatThrownBy(() -> instanceTypes.create(createPayload(List.of(function))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown role: noSuchRole");
        verify(blueprintEngine, never()).createBlueprint(any());
    }

    @Test
    void instanceTypeUpdateKeepsAnInvokeRoleThatIsAlreadyStored() {
        TypedBlueprintFacade instanceTypes = instanceTypeFacade();
        FunctionDescriptor function = functionWithRoles("ping", List.of("noSuchRole"));
        BlueprintDefinition existing = instanceType("bp-it", "it-proof", List.of(function));
        when(blueprintRegistry.requireById("bp-it")).thenReturn(existing);
        when(blueprintEngine.updateBlueprint(any())).thenAnswer(invocation -> invocation.getArgument(0));

        BlueprintDto saved = instanceTypes.update("bp-it", updatePayload(List.of(function)));

        assertThat(saved.functions()).containsExactly(function);
        verify(platformRoleService).validateOptionalRoleNames(List.of());
    }

    @Test
    void missingBlueprintByNameOrIdMapsToNotFound() {
        when(blueprintRegistry.requireByName("missing-hub"))
                .thenThrow(new BlueprintException("Model not found: missing-hub"));
        when(blueprintRegistry.requireById("missing-id"))
                .thenThrow(new BlueprintException("Model not found: missing-id"));

        assertThatThrownBy(() -> facade.getByName("missing-hub"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> facade.get("missing-id"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    private TypedBlueprintFacade instanceTypeFacade() {
        TypedBlueprintFacade instanceTypes = new TypedBlueprintFacade(
                BlueprintType.INSTANCE,
                blueprintRegistry,
                blueprintEngine,
                blueprintPersistence,
                blueprintApplicationService,
                objectManager
        );
        instanceTypes.setPlatformRoleService(platformRoleService);
        return instanceTypes;
    }

    private static FunctionDescriptor functionWithRoles(String name, List<String> roles) {
        return new FunctionDescriptor(name, "", null, null, "expression", "1", null, null, roles);
    }

    private static TypedBlueprintFacade.CreatePayload createPayload(List<FunctionDescriptor> functions) {
        return new TypedBlueprintFacade.CreatePayload(
                "it-proof",
                "",
                ObjectType.DEVICE,
                null,
                null,
                List.of(),
                List.of(),
                functions,
                List.of(),
                List.of(),
                List.of(),
                Map.of()
        );
    }

    private static TypedBlueprintFacade.UpdatePayload updatePayload(List<FunctionDescriptor> functions) {
        return new TypedBlueprintFacade.UpdatePayload(
                "it-proof",
                "",
                ObjectType.DEVICE,
                null,
                null,
                List.of(),
                List.of(),
                functions,
                List.of(),
                List.of(),
                List.of(),
                Map.of()
        );
    }

    private static BlueprintDefinition instanceType(String id, String name, List<FunctionDescriptor> functions) {
        Instant now = Instant.parse("2026-12-03T00:00:00Z");
        return new BlueprintDefinition(
                id,
                name,
                "",
                BlueprintType.INSTANCE,
                ObjectType.DEVICE,
                "",
                List.of(),
                List.of(),
                functions,
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                now,
                now
        );
    }

    private static BlueprintDefinition hubBlueprint() {
        Instant now = Instant.now();
        return new BlueprintDefinition(
                "bp-hub",
                "parity-hub-v1",
                "hub",
                BlueprintType.SINGLETON,
                null,
                "",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                now,
                now
        );
    }
}
