package com.ispf.plugin.sim.twin;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RollingHorizonPlanTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void forecastSeedsDifferPerWindowAndScheduleStubListsThem() {
        RollingHorizonPlan plan = RollingHorizonPlan.fromDocument(Map.of(
                "baseSeed", 100L,
                "reseedSalt", 3L,
                "windows", List.of(
                        Map.of("durationMinutes", 60),
                        Map.of("durationMinutes", 45)
                )
        ));
        assertThat(plan.windowCount()).isEqualTo(2);
        assertThat(plan.window(0).startOffsetMinutes()).isZero();
        assertThat(plan.window(1).startOffsetMinutes()).isEqualTo(60L);
        assertThat(plan.forecastSeedForWindow(0)).isNotEqualTo(plan.forecastSeedForWindow(1));

        Map<String, Object> stub = plan.scheduleStub();
        assertThat(stub.get("windowCount")).isEqualTo(2);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) stub.get("windows");
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get("forecastSeed")).isEqualTo(plan.forecastSeedForWindow(0));
    }

    @Test
    void rejectsNonPositiveDurationAndNegativeOffset() {
        assertThatThrownBy(() -> new RollingHorizonPlan(1L, 1L, List.of(new RollingHorizonWindow(0, 0))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("durationMinutes");

        assertThatThrownBy(() -> new RollingHorizonPlan(1L, 1L, List.of(new RollingHorizonWindow(-1, 10))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("startOffsetMinutes");

        assertThatThrownBy(() -> RollingHorizonPlan.fromDocument(Map.of(
                "windows", List.of(Map.of("durationMinutes", 0))
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("durationMinutes");

        assertThatThrownBy(() -> RollingHorizonPlan.fromDocument(Map.of(
                "windows", List.of(Map.of("durationMinutes", 10, "startOffsetMinutes", -5))
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("startOffsetMinutes");
    }

    @Test
    void durationMinutesPreferredOverBrokenDurationAlias() {
        RollingHorizonPlan plan = RollingHorizonPlan.fromDocument(Map.of(
                "windows", List.of(Map.of(
                        "durationMinutes", 30,
                        "duration", "not-a-number"
                ))
        ));
        assertThat(plan.window(0).durationMinutes()).isEqualTo(30L);
    }

    @Test
    void rejectsFractionalDurationMinutesWithClearMessage() {
        assertThatThrownBy(() -> RollingHorizonPlan.fromDocument(Map.of(
                "windows", List.of(Map.of("durationMinutes", 0.5))
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("whole number of minutes");
    }

    @Test
    void rejectsNonFiniteDurationMinutes() {
        assertThatThrownBy(() -> RollingHorizonPlan.fromDocument(Map.of(
                "windows", List.of(Map.of("durationMinutes", Double.POSITIVE_INFINITY))
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("finite");
    }

    @Test
    void runnerExecutesOneIndependentReplicationPerWindow() throws Exception {
        Map<String, Object> doc = MAPPER.readValue("""
                {
                  "format": "sim-model-v1",
                  "id": "rh-mm1",
                  "version": "0.0.1",
                  "time": { "unit": "min", "horizon": "10m", "warmup": "0m" },
                  "resources": [ { "id": "s", "capacity": 1 } ],
                  "distributions": [
                    { "id": "arr", "type": "exponential", "mean": 2 },
                    { "id": "svc", "type": "exponential", "mean": 0.5 }
                  ],
                  "flow": [
                    { "id": "src", "block": "Source", "agent": "Cust", "interarrival": "dist.arr", "next": "svc" },
                    { "id": "svc", "block": "Service", "seize": "s", "delay": "dist.svc", "next": "sink" },
                    { "id": "sink", "block": "Sink" }
                  ],
                  "outputs": { "kpi": ["departures"] }
                }
                """, new tools.jackson.core.type.TypeReference<>() {
        });
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        RollingHorizonPlan plan = new RollingHorizonPlan(42L, 9L, List.of(
                new RollingHorizonWindow(0, 10),
                new RollingHorizonWindow(10, 10)
        ));
        RollingHorizonRunner runner = new RollingHorizonRunner(model);
        List<RollingHorizonRunner.WindowRunResult> runs = runner.run(plan, null, new AtomicBoolean(false));
        assertThat(runs).hasSize(2);
        assertThat(runs.get(0).results().kpi()).containsKey("departures");
        assertThat(runs.get(1).forecastSeed()).isEqualTo(plan.forecastSeedForWindow(1));
        assertThat(runs.get(0).summaryStub()).containsEntry("independentSeededRun", true);
        // Window duration is schedule metadata only — DES still uses the compiled 10m horizon.
        assertThat(runs.get(0).results().horizonTicks()).isEqualTo(model.horizonTicks());
    }
}
