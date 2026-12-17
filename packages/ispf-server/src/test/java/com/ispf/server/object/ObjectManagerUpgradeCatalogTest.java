package com.ispf.server.object;

import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.bootstrap.PlatformBootstrap;
import com.ispf.server.config.BootstrapProperties;
import com.ispf.server.history.VariableHistoryService;
import com.ispf.server.object.pubsub.ObjectChangePublicationService;
import com.ispf.server.persistence.ObjectEntityMapper;
import com.ispf.server.persistence.ObjectNodeRepository;
import com.ispf.server.persistence.ObjectVariableRepository;
import com.ispf.server.platform.ClusterPlatformBootstrapService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Upgraded databases already have {@code root.platform}, so {@code PlatformBootstrap} does not run.
 * Folders added after the first install have to be created from that path.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ObjectManagerUpgradeCatalogTest {

    @Mock
    private ObjectNodeRepository nodeRepository;
    @Mock
    private ObjectVariableRepository variableRepository;
    @Mock
    private ObjectEntityMapper mapper;
    @Mock
    private PlatformBootstrap platformBootstrap;
    @Mock
    private BootstrapProperties bootstrapProperties;
    @Mock
    private ObjectChangePublicationService publicationService;
    @Mock
    private ObjectProvider<ObjectManager> self;
    @Mock
    private ObjectConfigAuditService configAuditService;
    @Mock
    private ObjectProvider<ClusterPlatformBootstrapService> clusterBootstrapService;
    @Mock
    private ObjectProvider<DriverTelemetryService> driverTelemetryService;
    @Mock
    private ObjectTreeBootstrapFacade bootstrapFacade;
    @Mock
    private TreeCrudService treeCrudService;
    @Mock
    private ObjectVariableService variableService;
    @Mock
    private ObjectTreeLoadSyncService loadSyncService;
    @Mock
    private ObjectMetadataService metadataService;
    @Mock
    private ObjectProvider<VariableHistoryService> variableHistoryService;

    private ObjectManager objectManager;

    @BeforeEach
    void setUp() {
        objectManager = new ObjectManager(
                nodeRepository,
                variableRepository,
                mapper,
                platformBootstrap,
                bootstrapProperties,
                publicationService,
                self,
                configAuditService,
                clusterBootstrapService,
                driverTelemetryService,
                bootstrapFacade,
                treeCrudService,
                variableService,
                loadSyncService,
                metadataService,
                variableHistoryService
        );
        when(nodeRepository.existsByPath("root.platform")).thenReturn(true);
        when(nodeRepository.findByPath(anyString())).thenReturn(Optional.empty());
        doAnswer(invocation -> {
            String parent = invocation.getArgument(0);
            String name = invocation.getArgument(1);
            ObjectType type = invocation.getArgument(2);
            String displayName = invocation.getArgument(3);
            String description = invocation.getArgument(4);
            String templateId = invocation.getArgument(5);
            PlatformObject node = new PlatformObject(
                    name, parent + "." + name, type, displayName, description, templateId);
            objectManager.tree().register(node);
            return node;
        }).when(treeCrudService).create(
                anyString(), anyString(), any(ObjectType.class), anyString(), anyString(), nullable(String.class));
        doAnswer(invocation -> {
            String path = invocation.getArgument(0);
            ObjectType type = invocation.getArgument(1);
            objectManager.tree().updateNodeType(path, type);
            return objectManager.tree().require(path);
        }).when(treeCrudService).reconcileType(anyString(), any());
    }

    @Test
    void upgradedDatabaseGainsSimModelsFolder() {
        doAnswer(invocation -> {
            objectManager.tree().register(new PlatformObject(
                    "platform", "root.platform", ObjectType.PLATFORM, "Platform", "", null));
            return null;
        }).when(loadSyncService).loadFromDatabase();

        objectManager.initialize();

        PlatformObject folder = objectManager.tree().require("root.platform.sim-models");
        assertThat(folder.type()).isEqualTo(ObjectType.SIM_MODELS);
        assertThat(folder.displayName()).isEqualTo("Simulation Models");
        verify(treeCrudService).create(
                eq("root.platform"),
                eq("sim-models"),
                eq(ObjectType.SIM_MODELS),
                eq("Simulation Models"),
                anyString(),
                isNull()
        );
        verify(platformBootstrap, never()).initialize(any());
    }

    @Test
    void existingSimModelsFolderIsKeptAndRetyped() {
        doAnswer(invocation -> {
            objectManager.tree().register(new PlatformObject(
                    "platform", "root.platform", ObjectType.PLATFORM, "Platform", "", null));
            objectManager.tree().register(new PlatformObject(
                    "sim-models",
                    "root.platform.sim-models",
                    ObjectType.CUSTOM,
                    "Simulation Models",
                    "",
                    null
            ));
            return null;
        }).when(loadSyncService).loadFromDatabase();

        objectManager.initialize();

        assertThat(objectManager.tree().require("root.platform.sim-models").type())
                .isEqualTo(ObjectType.SIM_MODELS);
        verify(treeCrudService, never()).create(
                eq("root.platform"),
                eq("sim-models"),
                any(),
                any(),
                any(),
                any()
        );
    }
}
