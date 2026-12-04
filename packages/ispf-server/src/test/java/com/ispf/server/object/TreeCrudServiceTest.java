package com.ispf.server.object;

import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.driver.DriverRuntimeService;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.persistence.ObjectNodeRepository;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.persistence.entity.ObjectNodeEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TreeCrudServiceTest {

    @Mock
    private ObjectManager objectManager;
    @Mock
    private ObjectNodeRepository nodeRepository;
    @Mock
    private ObjectVariableRepository variableRepository;
    @Mock
    private ObjectEntityMapper mapper;
    @Mock
    private ObjectProvider<VisualGroupService> visualGroupService;
    @Mock
    private ObjectProvider<DriverRuntimeService> driverRuntimeServiceProvider;
    @Mock
    private DriverRuntimeService driverRuntimeService;

    private ObjectTree objectTree;
    private TreeCrudService treeCrudService;

    @BeforeEach
    void setUp() {
        objectTree = new ObjectTree();
        objectTree.register(new PlatformObject(
                "devices",
                "root.devices",
                ObjectType.DEVICES,
                "Devices",
                "",
                null
        ));
        lenient().when(objectManager.tree()).thenReturn(objectTree);
        lenient().when(nodeRepository.findByPath(any())).thenReturn(Optional.empty());
        lenient().when(objectManager.require(any())).thenAnswer(invocation ->
                objectTree.require(invocation.getArgument(0)));
        lenient().when(driverRuntimeServiceProvider.getIfAvailable()).thenReturn(driverRuntimeService);
        lenient().when(driverRuntimeService.activeDevicePaths()).thenReturn(List.of());
        treeCrudService = new TreeCrudService(
                objectManager,
                nodeRepository,
                variableRepository,
                mapper,
                visualGroupService,
                driverRuntimeServiceProvider
        );
    }

    @Test
    void createRegistersNodeAndPersists() {
        PlatformObject created = treeCrudService.create(
                "root.devices",
                "pump-1",
                ObjectType.DEVICE,
                "Pump",
                "desc",
                "device-v1"
        );

        assertThat(created.path()).isEqualTo("root.devices.pump-1");
        assertThat(objectTree.findByPath("root.devices.pump-1")).isPresent();
        verify(objectManager).persistNode(created);
        verify(objectManager).publish(any(ObjectChangeEvent.class));
    }

    @Test
    void createRejectsDuplicatePath() {
        treeCrudService.create(
                "root.devices",
                "pump-1",
                ObjectType.DEVICE,
                "Pump",
                null,
                null
        );

        assertThatThrownBy(() -> treeCrudService.create(
                "root.devices",
                "pump-1",
                ObjectType.DEVICE,
                "Pump",
                null,
                null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already exists");
    }

    @Test
    void createRejectsAMissingParentBeforePersist() {
        when(nodeRepository.findByPath("root.devices.missing")).thenReturn(Optional.empty());
        objectTree.register(new PlatformObject(
                "keep",
                "root.devices.missing.keep",
                ObjectType.DEVICE,
                "Keep",
                "",
                null
        ));

        assertThatThrownBy(() -> treeCrudService.create(
                "root.devices.missing",
                "child",
                ObjectType.DEVICE,
                "Child",
                null,
                null
        )).isInstanceOf(ObjectNotFoundException.class)
                .hasMessage("Object not found: root.devices.missing");

        assertThat(objectTree.findByPath("root.devices.missing.child")).isEmpty();
        assertThat(objectTree.findByPath("root.devices.missing.keep")).isPresent();
        verify(objectManager, never()).require(any());
        verify(objectManager, never()).persistNode(any());
    }

    @Test
    void createRejectsACachedParentThatRequireSaysIsGone() {
        when(objectManager.require("root.devices")).thenThrow(new ObjectNotFoundException("root.devices"));

        assertThatThrownBy(() -> treeCrudService.create(
                "root.devices",
                "pump-stale",
                ObjectType.DEVICE,
                "Pump",
                null,
                null
        )).isInstanceOf(ObjectNotFoundException.class)
                .hasMessage("Object not found: root.devices");

        assertThat(objectTree.findByPath("root.devices.pump-stale")).isEmpty();
        assertThat(objectTree.findByPath("root.devices")).isPresent();
        verify(objectManager).require("root.devices");
        verify(objectManager, never()).persistNode(any());
    }

    @Test
    void createLoadsAParentThatExistsOnlyInTheDatabase() {
        when(nodeRepository.findByPath("root.devices.stored")).thenReturn(Optional.of(mock(ObjectNodeEntity.class)));
        doAnswer(invocation -> {
            PlatformObject parent = new PlatformObject(
                    "stored",
                    "root.devices.stored",
                    ObjectType.DEVICES,
                    "Stored",
                    "",
                    null
            );
            objectTree.register(parent);
            return parent;
        }).when(objectManager).require("root.devices.stored");

        PlatformObject created = treeCrudService.create(
                "root.devices.stored",
                "child",
                ObjectType.DEVICE,
                "Child",
                null,
                null
        );

        assertThat(created.path()).isEqualTo("root.devices.stored.child");
        verify(objectManager).require("root.devices.stored");
        verify(objectManager).persistNode(created);
    }

    @Test
    void createRejectsAnOverlongPathBeforePersist() {
        String name = "n".repeat(500);

        assertThatThrownBy(() -> treeCrudService.create(
                "root.devices",
                name,
                ObjectType.DEVICE,
                "Pump",
                null,
                null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("path must be at most 512 characters");

        assertThat(objectTree.findByPath("root.devices." + name)).isEmpty();
        verify(objectManager, never()).persistNode(any());
    }

    @Test
    void createRejectsAnOverlongDisplayNameBeforePersist() {
        assertThatThrownBy(() -> treeCrudService.create(
                "root.devices",
                "pump-1",
                ObjectType.DEVICE,
                "d".repeat(257),
                null,
                null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("displayName must be at most 256 characters");

        assertThat(objectTree.findByPath("root.devices.pump-1")).isEmpty();
        verify(objectManager, never()).persistNode(any());
    }

    @Test
    void createRejectsAnOmittedDisplayNameWhenTheLeafIsOverlong() {
        String name = "n".repeat(257);

        assertThatThrownBy(() -> treeCrudService.create(
                "root.devices",
                name,
                ObjectType.DEVICE,
                null,
                null,
                null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("displayName must be at most 256 characters");

        assertThat(objectTree.findByPath("root.devices." + name)).isEmpty();
        verify(objectManager, never()).persistNode(any());
    }

    @Test
    void createRejectsAnOverlongTemplateIdBeforePersist() {
        assertThatThrownBy(() -> treeCrudService.create(
                "root.devices",
                "pump-1",
                ObjectType.DEVICE,
                "Pump",
                null,
                "t".repeat(129)
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("templateId must be at most 128 characters");

        assertThat(objectTree.findByPath("root.devices.pump-1")).isEmpty();
        verify(objectManager, never()).persistNode(any());
    }

    @Test
    void createAcceptsAPathAndDisplayNameAtTheColumnLimit() {
        String name = "n".repeat(512 - "root.devices.".length());
        String templateId = "t".repeat(128);

        PlatformObject created = treeCrudService.create(
                "root.devices",
                name,
                ObjectType.DEVICE,
                "d".repeat(256),
                null,
                templateId
        );

        assertThat(created.path()).hasSize(512);
        assertThat(created.displayName()).hasSize(256);
        assertThat(created.templateId()).contains(templateId);
        verify(objectManager).persistNode(created);
    }

    @Test
    void deleteRemovesMemoryAndPublishes() {
        treeCrudService.create(
                "root.devices",
                "pump-1",
                ObjectType.DEVICE,
                "Pump",
                null,
                null
        );
        when(nodeRepository.findByPathPrefixOrderByPathLengthDesc("root.devices.pump-1"))
                .thenReturn(List.of());

        treeCrudService.delete("root.devices.pump-1");

        verify(objectManager).removePathFromMemoryIfPresent("root.devices.pump-1");
        verify(objectManager, atLeastOnce()).publish(any(ObjectChangeEvent.class));
    }

    @Test
    void deleteStopsActiveDriversUnderPath() {
        treeCrudService.create(
                "root.devices",
                "cluster",
                ObjectType.VISUAL_GROUP,
                "cluster",
                null,
                null
        );
        when(nodeRepository.findByPathPrefixOrderByPathLengthDesc("root.devices.cluster"))
                .thenReturn(List.of());
        when(driverRuntimeService.activeDevicePaths()).thenReturn(List.of(
                "root.devices.cluster.dev-01",
                "root.devices.other"
        ));

        treeCrudService.delete("root.devices.cluster");

        verify(driverRuntimeService).stopIfRunning("root.devices.cluster.dev-01");
        verify(driverRuntimeService, never()).stopIfRunning(eq("root.devices.other"));
        verify(objectManager).removePathFromMemoryIfPresent("root.devices.cluster");
    }

    @Test
    void deleteRootRejected() {
        assertThatThrownBy(() -> treeCrudService.delete("root"))
                .isInstanceOf(IllegalArgumentException.class);
        verify(objectManager, never()).removePathFromMemoryIfPresent(any());
    }

    @Test
    void persistNodeTreePersistsNode() {
        PlatformObject node = treeCrudService.create(
                "root.devices",
                "pump-1",
                ObjectType.DEVICE,
                "Pump",
                null,
                null
        );

        treeCrudService.persistNodeTree("root.devices.pump-1");

        verify(objectManager, atLeastOnce()).persistNode(node);
        verify(objectManager, atLeastOnce()).publish(any(ObjectChangeEvent.class));
    }

    @Test
    void deleteMissingPathThrows() {
        when(nodeRepository.findByPathPrefixOrderByPathLengthDesc("root.missing"))
                .thenReturn(List.of());

        assertThatThrownBy(() -> treeCrudService.delete("root.missing"))
                .isInstanceOf(ObjectNotFoundException.class);
    }

    @Test
    void ensureSystemCatalogFolderRestoresBlueprintContributionsFromPersistedNode() {
        objectTree.register(new PlatformObject("p", "root.platform", ObjectType.PLATFORM, "Platform", "", null));
        com.ispf.server.persistence.entity.ObjectNodeEntity entity = new com.ispf.server.persistence.entity.ObjectNodeEntity();
        entity.setId("cat-id");
        entity.setPath("root.platform.mixin-blueprints");
        entity.setType(ObjectType.BLUEPRINT);
        entity.setDisplayName("Mixin Blueprints");
        entity.setBlueprintContributionsJson("{\"m1\":{\"variables\":[\"v1\"]}}");

        when(nodeRepository.findByPath("root.platform.mixin-blueprints")).thenReturn( java.util.Optional.of(entity));
        when(mapper.readappliedBlueprintIds(any())).thenReturn(List.of("m1"));
        when(mapper.readBlueprintContributions(entity.getBlueprintContributionsJson())).thenReturn(
                java.util.Map.of("m1", new com.ispf.core.object.BlueprintContribution(List.of("v1"), List.of(), List.of(), List.of()))
        );
        when(mapper.readEvents(any())).thenReturn(new com.ispf.core.object.EventDescriptor[0]);
        when(mapper.readFunctions(any())).thenReturn(new com.ispf.core.object.FunctionDescriptor[0]);
        when(variableRepository.findByObjectPathIn(List.of("root.platform.mixin-blueprints"))).thenReturn(List.of());

        treeCrudService.ensureSystemCatalogFolder("root.platform.mixin-blueprints", ObjectType.BLUEPRINT, null);

        PlatformObject restored = objectTree.require("root.platform.mixin-blueprints");
        assertThat(restored.ownerOfVariable("v1")).contains("m1");
    }
}
