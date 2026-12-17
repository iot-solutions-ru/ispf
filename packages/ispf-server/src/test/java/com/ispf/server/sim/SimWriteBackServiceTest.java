package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.server.bootstrap.SimForecastMixinBootstrap;
import com.ispf.server.spi.SimObjectAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SimWriteBackServiceTest {

    @Mock
    private SimObjectAccess access;
    @Mock
    private PlatformObject customNode;
    @Mock
    private PlatformObject deviceNode;

    private SimWriteBackService service;

    @BeforeEach
    void setUp() {
        service = new SimWriteBackService(access, JsonMapper.builder().build());
    }

    @Test
    void disabledByDefaultIsNoOp() {
        SimResults results = sampleResults(Map.of("W", 1.0));
        var report = service.apply(Map.of("format", "sim-model-v1"), "root.platform.sim-models.m", UUID.randomUUID(), results);
        assertThat(report.enabled()).isFalse();
        assertThat(report.writes()).isZero();
        verify(access, never()).setAuthorizedVariableValue(any(), any(), any());
    }

    @Test
    void refusesDeviceTargets() {
        when(deviceNode.type()).thenReturn(ObjectType.DEVICE);
        when(access.findByPath("root.platform.devices.x")).thenReturn(Optional.of(deviceNode));
        Map<String, Object> doc = Map.of(
                "writeBack", Map.of(
                        "enabled", true,
                        "targets", List.of(Map.of("objectPath", "root.platform.devices.x", "mode", "mixin"))
                )
        );
        SimResults results = sampleResults(Map.of("W", 1.0));
        var report = service.apply(doc, "root.platform.sim-models.m", UUID.randomUUID(), results);
        assertThat(report.enabled()).isTrue();
        assertThat(report.writes()).isZero();
        assertThat(report.notes()).anyMatch(n -> n.contains("DEVICE"));
        verify(access, never()).setAuthorizedVariableValue(any(), any(), any());
    }

    @Test
    void skipsNonFiniteKpiValues() {
        when(customNode.type()).thenReturn(ObjectType.CUSTOM);
        when(access.findByPath("root.apps.twin")).thenReturn(Optional.of(customNode));
        Map<String, Object> doc = Map.of("writeBack", Map.of(
                "enabled", true, "targets", List.of(Map.of(
                        "objectPath", "root.apps.twin", "mode", "kpiKey", "kpiKey", "W"))));
        for (double value : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            var report = service.apply(doc, "root.platform.sim-models.m", UUID.randomUUID(),
                    sampleResults(Map.of("W", value)));
            assertThat(report.writes()).isZero();
            assertThat(report.notes()).anyMatch(note -> note.contains("non-numeric: W"));
        }
        verify(access, never()).setAuthorizedVariableValue(any(), any(), any());
    }

    @Test
    void respectsMaxWritesCap() {
        when(customNode.type()).thenReturn(ObjectType.CUSTOM);
        when(access.findByPath("root.apps.twin")).thenReturn(Optional.of(customNode));
        Map<String, Object> doc = Map.of(
                "writeBack", Map.of(
                        "enabled", true,
                        "maxWritesPerRun", 1,
                        "targets", List.of(Map.of("objectPath", "root.apps.twin", "mode", "mixin"))
                )
        );
        SimResults results = sampleResults(Map.of("W", 2.5));
        var report = service.apply(doc, "root.platform.sim-models.m", UUID.randomUUID(), results);
        assertThat(report.writes()).isEqualTo(1);
        ArgumentCaptor<String> varCap = ArgumentCaptor.forClass(String.class);
        verify(access).setAuthorizedVariableValue(eq("root.apps.twin"), varCap.capture(), any(DataRecord.class));
        assertThat(varCap.getValue()).isEqualTo(SimForecastMixinBootstrap.VAR_KPI_JSON);
    }

    @Test
    void clearsStaleForecastWhenPrimaryKpiMissing() {
        when(customNode.type()).thenReturn(ObjectType.CUSTOM);
        when(access.findByPath("root.apps.twin")).thenReturn(Optional.of(customNode));
        Map<String, Object> doc = Map.of(
                "outputs", Map.of("forecastKpi", "wait"),
                "writeBack", Map.of(
                        "enabled", true,
                        "targets", List.of(Map.of("objectPath", "root.apps.twin", "mode", "mixin"))
                )
        );
        // KPI map has no "wait" — previous forecast must not stick beside the new run id.
        SimResults results = sampleResults(Map.of("throughput", 3.0));
        UUID runId = UUID.randomUUID();
        var report = service.apply(doc, "root.platform.sim-models.m", runId, results);
        assertThat(report.enabled()).isTrue();
        assertThat(report.writes()).isGreaterThanOrEqualTo(2);

        ArgumentCaptor<String> varCap = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<DataRecord> recCap = ArgumentCaptor.forClass(DataRecord.class);
        verify(access, org.mockito.Mockito.atLeastOnce())
                .setAuthorizedVariableValue(eq("root.apps.twin"), varCap.capture(), recCap.capture());
        int forecastIdx = varCap.getAllValues().indexOf(SimForecastMixinBootstrap.VAR_FORECAST_VALUE);
        assertThat(forecastIdx).isGreaterThanOrEqualTo(0);
        assertThat(recCap.getAllValues().get(forecastIdx).firstRow().get("value")).isEqualTo(0.0d);
        assertThat(varCap.getAllValues()).contains(SimForecastMixinBootstrap.VAR_LAST_RUN_ID);
    }

    private static SimResults sampleResults(Map<String, Double> kpi) {
        return new SimResults(1L, 100L, 10L, kpi, Map.of(), Map.of(), List.of(), "sha");
    }
}
