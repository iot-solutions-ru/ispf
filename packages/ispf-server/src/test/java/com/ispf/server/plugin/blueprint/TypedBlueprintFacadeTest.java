package com.ispf.server.plugin.blueprint;

import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.EventLevel;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintException;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.PlatformRoleService;
import com.ispf.server.security.PlatformRoleStore;
import com.ispf.server.security.PlatformUserObjectTreeService;
import com.ispf.server.security.PlatformUserStore;
import com.ispf.server.tenant.TenantScopeService;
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
import java.util.Optional;

import static org.mockito.Mockito.mock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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

    @Test
    void instanceTypeCreateRejectsAnUnknownInvokeRoleBeforeSave() {
        facade.setPlatformRoleService(roleService(true));
        FunctionDescriptor function = new FunctionDescriptor(
                "tick", "tick", null, null, "expression", "1", null, "1", List.of("noSuchRole"));

        assertThatThrownBy(() -> facade.create(new TypedBlueprintFacade.CreatePayload(
                "parity-hub-v1",
                "hub",
                null,
                "",
                null,
                List.of(),
                List.of(),
                List.of(function),
                List.of(),
                List.of(),
                List.of(),
                Map.of()
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown role: noSuchRole");
        verify(blueprintEngine, never()).createBlueprint(any());
    }

    @Test
    void instanceTypeUpdateKeepsAnInvokeRoleThatIsAlreadyStored() {
        facade.setPlatformRoleService(roleService(false));
        FunctionDescriptor stored = new FunctionDescriptor(
                "tick", "tick", null, null, "expression", "1", null, "1", List.of("gone"));
        BlueprintDefinition existing = blueprintWith(stored);
        when(blueprintRegistry.requireById(existing.id())).thenReturn(existing);
        when(blueprintEngine.updateBlueprint(any())).thenAnswer(invocation -> invocation.getArgument(0));

        facade.update(existing.id(), new TypedBlueprintFacade.UpdatePayload(
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                List.of(stored),
                null,
                null,
                null,
                null
        ));

        verify(blueprintEngine).updateBlueprint(any());
    }

    private static PlatformRoleService roleService(boolean unknownNames) {
        PlatformRoleStore store = mock(PlatformRoleStore.class);
        if (unknownNames) {
            when(store.findByName(any())).thenReturn(Optional.empty());
        }
        return new PlatformRoleService(
                store,
                mock(PlatformUserStore.class),
                mock(PlatformUserObjectTreeService.class),
                mock(ObjectManager.class),
                new tools.jackson.databind.ObjectMapper(),
                mock(TenantScopeService.class)
        );
    }

    private static BlueprintDefinition blueprintWith(FunctionDescriptor function) {
        Instant now = Instant.now();
        return new BlueprintDefinition(
                "bp-hub",
                "parity-hub-v1",
                "hub",
                BlueprintType.SINGLETON,
                null,
                "",
                List.of(),
                List.of(new EventDescriptor("alarm", "alarm", null, EventLevel.INFO, List.of("gone"))),
                List.of(function),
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
