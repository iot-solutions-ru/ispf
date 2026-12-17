package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.plugin.sim.twin.LiveStateSnapshot;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.spi.SimObjectAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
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
    @Mock
    SimRunAccessGuard accessGuard;
    @Mock
    ObjectAccessService objectAccessService;

    private SimTwinService service;

    @BeforeEach
    void setUp() {
        service = new SimTwinService(
                modelService, bindingService, simObjectAccess, accessGuard, objectAccessService);
    }

    @Test
    void rollingHorizonRefreshesBindingsForEachWindow() {
        var doc = Map.<String, Object>of("id", "model");
        when(modelService.getModelDocument("p")).thenReturn(doc);
        when(modelService.compileDocument(any())).thenReturn(
                SimExperimentDesignServiceExecuteTest.compileMm(1, 0.5, 1.0, 100));
        when(bindingService.resolveBindings(doc, "p"))
                .thenReturn(new SimTwinBindingService.ResolvedBindings(Map.of(), Map.of(), List.of("first")))
                .thenReturn(new SimTwinBindingService.ResolvedBindings(Map.of(), Map.of(), List.of("second")));
        var window = Map.of("durationMinutes", 10);
        var result = service.runRollingHorizon(Map.of("modelPath", "p",
                "plan", Map.of("windows", List.of(window, window))));
        assertThat(result.get("bindingWarnings")).isEqualTo(List.of("window 0: first", "window 1: second"));
    }

    @Test
    void mapLiveStateRequiresModelPath() {
        assertThatThrownBy(() -> service.mapLiveState(Map.of(
                "snapshot", Map.of("format", LiveStateSnapshot.FORMAT_OBJECT_TREE, "variables", List.of()),
                "import", true
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("modelPath");
    }

    @Test
    void mapLiveStateRejectsTableSnapshotAsParallelChannel() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("modelPath", "root.platform.sim-models.demo");
        body.put("import", true);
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
    void mapLiveStateRejectsMappingEvenWithSnapshot() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("modelPath", "root.platform.sim-models.demo");
        body.put("import", true);
        body.put("mapping", Map.of("rows", List.of()));
        body.put("snapshot", Map.of(
                "format", LiveStateSnapshot.FORMAT_OBJECT_TREE,
                "variables", List.of()
        ));
        assertThatThrownBy(() -> service.mapLiveState(body))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mapping");
    }

    @Test
    void mapLiveStateRequiresImportFlagForSnapshot() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("modelPath", "root.platform.sim-models.demo");
        body.put("snapshot", Map.of(
                "format", LiveStateSnapshot.FORMAT_OBJECT_TREE,
                "variables", List.of()
        ));
        assertThatThrownBy(() -> service.mapLiveState(body))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("import:true");
    }

    @Test
    void mapLiveStateImportsObjectTreeThenResolvesBindings() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("modelPath", "root.platform.sim-models.demo");
        body.put("import", true);
        body.put("snapshot", Map.of(
                "format", LiveStateSnapshot.FORMAT_OBJECT_TREE,
                "variables", List.of(Map.of(
                        "objectPath", "root.apps.twin",
                        "variableName", "speed",
                        "value", 12.5
                ))
        ));
        Map<String, Object> document = Map.of("format", "sim-model-v1");
        when(accessGuard.canonicalPath(eq("root.apps.twin"), any())).thenReturn("root.apps.twin");
        PlatformObject twin = new PlatformObject(
                "twin-1", "root.apps.twin", ObjectType.CUSTOM, "twin", null, null, 0);
        DataSchema schema = DataSchema.builder("doubleValue").field("value", FieldType.DOUBLE).build();
        twin.addVariable(new Variable("speed", schema, true, true, DataRecord.single(schema, Map.of("value", 0.0))));
        when(simObjectAccess.findByPath("root.apps.twin")).thenReturn(Optional.of(twin));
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
    void importRefusesDeviceTargets() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("modelPath", "root.platform.sim-models.demo");
        body.put("import", true);
        body.put("snapshot", Map.of(
                "format", LiveStateSnapshot.FORMAT_OBJECT_TREE,
                "variables", List.of(Map.of(
                        "objectPath", "root.apps.dev1",
                        "variableName", "temp",
                        "value", 1
                ))
        ));
        when(accessGuard.canonicalPath(eq("root.apps.dev1"), any())).thenReturn("root.apps.dev1");
        PlatformObject device = new PlatformObject(
                "dev-1", "root.apps.dev1", ObjectType.DEVICE, "dev", null, null, 0);
        when(simObjectAccess.findByPath("root.apps.dev1")).thenReturn(Optional.of(device));

        assertThatThrownBy(() -> service.mapLiveState(body))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DEVICE");
        verify(simObjectAccess, never()).setAuthorizedVariableValue(any(), any(), any());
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

    @Test
    void importRefusesForeignTenantTargets() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("modelPath", "root.platform.sim-models.demo");
        body.put("import", true);
        body.put("snapshot", Map.of(
                "format", LiveStateSnapshot.FORMAT_OBJECT_TREE,
                "variables", List.of(Map.of(
                        "objectPath", "root.other.tenant.twin",
                        "variableName", "speed",
                        "value", 1.0
                ))
        ));
        when(accessGuard.canonicalPath(eq("root.other.tenant.twin"), any()))
                .thenReturn("root.other.tenant.twin");
        org.mockito.Mockito.doThrow(new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.FORBIDDEN, "path out of tenant scope"))
                .when(accessGuard).requireScope(eq("root.other.tenant.twin"), any());

        assertThatThrownBy(() -> service.mapLiveState(body))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("tenant");
        verify(simObjectAccess, never()).setAuthorizedVariableValue(any(), any(), any());
    }

    @Test
    void importRejectsAmbiguousBooleanCoercion() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("modelPath", "root.platform.sim-models.demo");
        body.put("import", true);
        body.put("snapshot", Map.of(
                "format", LiveStateSnapshot.FORMAT_OBJECT_TREE,
                "variables", List.of(Map.of(
                        "objectPath", "root.apps.twin",
                        "variableName", "enabled",
                        "value", "abc"
                ))
        ));
        when(accessGuard.canonicalPath(eq("root.apps.twin"), any())).thenReturn("root.apps.twin");
        PlatformObject twin = new PlatformObject(
                "twin-1", "root.apps.twin", ObjectType.CUSTOM, "twin", null, null, 0);
        DataSchema schema = DataSchema.builder("boolValue").field("enabled", FieldType.BOOLEAN).build();
        twin.addVariable(new Variable(
                "enabled", schema, true, true, DataRecord.single(schema, Map.of("enabled", false))));
        when(simObjectAccess.findByPath("root.apps.twin")).thenReturn(Optional.of(twin));

        assertThatThrownBy(() -> service.mapLiveState(body))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("boolean");
        verify(simObjectAccess, never()).setAuthorizedVariableValue(any(), any(), any());
    }
}
