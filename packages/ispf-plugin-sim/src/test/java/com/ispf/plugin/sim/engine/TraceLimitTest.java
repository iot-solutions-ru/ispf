package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TraceLimitTest {
    private Map<String, Object> simulate(Map<String, Object> outputs, double rate) {
        Map<String, Object> doc = Map.of(
                "format", "sim-model-v1", "id", "limits", "version", "1.0.0",
                "time", Map.of("unit", "min", "horizon", "60m", "tickResolutionMs", 60_000),
                "outputs", outputs,
                "parameters", List.of(Map.of("name", "rate", "type", "double", "default", 1.0)),
                "flow", List.of(
                        Map.of("id", "source", "block", "Source", "agent", "Item",
                                "enabledByParam", "rate", "interarrival", 1, "next", "end"),
                        Map.of("id", "end", "block", "Sink")));
        return new SimModelCompiler().compile(doc).run(1L, Map.of("rate", rate), Map.of(),
                new AtomicBoolean(false)).entityStats();
    }

    @Test
    void explicitLimitChangesPayloadOnly() {
        var limited = simulate(Map.of("zoneTraceLimit", 2), 1);
        var full = simulate(Map.of(), 1);
        assertThat((List<?>) limited.get("zoneTrace")).hasSize(2);
        assertThat(limited.get("zoneTraceTruncated")).isEqualTo(true);
        assertThat(full.get("zoneTraceTruncated")).isEqualTo(false);
        assertThat(full.get("entities")).isEqualTo(limited.get("entities"));
        assertThat(simulate(Map.of("zoneTraceLimit", 150000), 1).get("zoneTrace")).isEqualTo(full.get("zoneTrace"));
    }

    @Test
    void zeroRateDisablesSource() {
        assertThat((List<?>) simulate(Map.of(), 0).get("entities")).isEmpty();
    }

    @Test
    void rejectsUnboundedOrFractionalRequests() {
        assertThatThrownBy(() -> simulate(Map.of("poseTraceLimit", 150001), 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> simulate(Map.of("zoneTraceLimit", 1.2), 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void captureCanExceedLegacyBuffer() {
        assertThat(ReplicationTraceSupport.capacity(null)).isEqualTo(50_000);
        assertThat(ReplicationTraceSupport.capacity(100_000)).isEqualTo(100_000);
        assertThat(ReplicationTraceSupport.capacity(200_000)).isEqualTo(150_000);
    }
}
