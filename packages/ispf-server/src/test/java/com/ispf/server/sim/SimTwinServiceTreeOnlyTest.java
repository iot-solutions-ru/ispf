package com.ispf.server.sim;

import com.ispf.plugin.sim.twin.LiveStateSnapshot;
import com.ispf.server.spi.SimObjectAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SimTwinServiceTreeOnlyTest {

    @Mock
    SimModelService modelService;
    @Mock
    SimTwinBindingService bindingService;
    @Mock
    SimObjectAccess simObjectAccess;

    private SimTwinService service;

    @BeforeEach
    void setUp() {
        service = new SimTwinService(modelService, bindingService, simObjectAccess);
    }

    @Test
    void mapLiveStateRequiresModelPath() {
        assertThatThrownBy(() -> service.mapLiveState(Map.of(
                "snapshot", Map.of("format", LiveStateSnapshot.FORMAT_OBJECT_TREE, "variables", List.of())
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("modelPath");
    }

    @Test
    void mapLiveStateRejectsTableSnapshotAsParallelChannel() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("modelPath", "root.platform.sim-models.demo");
        body.put("snapshot", Map.of(
                "format", LiveStateSnapshot.FORMAT_TABLE,
                "table", "mes",
                "rows", List.of(Map.of("kpi", 1))
        ));
        assertThatThrownBy(() -> service.mapLiveState(body))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("table-format");
    }

    @Test
    void mapLiveStateImportsObjectTreeThenResolvesBindings() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("modelPath", "root.platform.sim-models.demo");
        body.put("snapshot", Map.of(
                "format", LiveStateSnapshot.FORMAT_OBJECT_TREE,
                "variables", List.of(Map.of(
                        "objectPath", "root.apps.twin",
                        "variableName", "speed",
                        "value", 12.5
                ))
        ));
        Map<String, Object> document = Map.of("format", "sim-model-v1");
        when(modelService.getModelDocument("root.platform.sim-models.demo")).thenReturn(document);
        when(bindingService.preview(document, "root.platform.sim-models.demo")).thenReturn(Map.of(
                "params", Map.of("craneCount", 4.0),
                "initState", Map.of(),
                "warnings", List.of(),
                "matchedUnitCount", 0,
                "snapshot", Map.of("adapterId", "tree")
        ));

        Map<String, Object> out = service.mapLiveState(body);

        verify(simObjectAccess).setAuthorizedVariableValue(eq("root.apps.twin"), eq("speed"), any());
        verify(bindingService).preview(document, "root.platform.sim-models.demo");
        assertThat(out.get("params")).isEqualTo(Map.of("craneCount", 4.0));
        assertThat(out.get("adapterId")).isEqualTo(TreeLiveStateAdapter.ID);
    }

    @Test
    void rollingHorizonRejectsMappingSnapshotBypass() {
        assertThatThrownBy(() -> service.runRollingHorizon(Map.of(
                "modelPath", "root.platform.sim-models.demo",
                "plan", Map.of("windows", List.of()),
                "snapshot", Map.of("format", LiveStateSnapshot.FORMAT_OBJECT_TREE)
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("parallel channel");
    }
}
