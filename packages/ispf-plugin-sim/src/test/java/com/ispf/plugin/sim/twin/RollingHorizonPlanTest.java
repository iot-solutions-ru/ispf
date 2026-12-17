package com.ispf.plugin.sim.twin;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.SimResults;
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
    void rejectsDurationMinutesOutsideLongRange() {
        assertThatThrownBy(() -> RollingHorizonPlan.fromDocument(Map.of(
                "windows", List.of(Map.of("durationMinutes", 1e20))
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("out of long range");

        assertThatThrownBy(() -> RollingHorizonPlan.fromDocument(Map.of(
                "windows", List.of(Map.of("durationMinutes", -1e20))
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("out of long range");
    }

    @Test
    void rejectsPlansExceedingSyncCaps() {
        List<RollingHorizonWindow> tooMany = new java.util.ArrayList<>();
        for (int i = 0; i < RollingHorizonPlan.MAX_WINDOWS + 1; i++) {
            tooMany.add(new RollingHorizonWindow(i, 1));
        }
        assertThatThrownBy(() -> new RollingHorizonPlan(1L, 1L, tooMany))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("windowCount");

        assertThatThrownBy(() -> new RollingHorizonPlan(
                1L, 1L, List.of(new RollingHorizonWindow(0, RollingHorizonPlan.MAX_WINDOW_DURATION_MINUTES + 1))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("per-window cap");

        long per = RollingHorizonPlan.MAX_WINDOW_DURATION_MINUTES;
        int need = (int) (RollingHorizonPlan.MAX_TOTAL_DURATION_MINUTES / per) + 1;
        List<RollingHorizonWindow> totalTooBig = new java.util.ArrayList<>();
        for (int i = 0; i < need; i++) {
            totalTooBig.add(new RollingHorizonWindow(i * per, per));
        }
        assertThatThrownBy(() -> new RollingHorizonPlan(1L, 1L, totalTooBig))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("totalDurationMinutes");
    }

    @Test
    void cancelFlagStopsFurtherWindows() throws Exception {
        Map<String, Object> doc = MAPPER.readValue("""
                {
                  "format": "sim-model-v1",
                  "id": "rh-cancel",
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
                new RollingHorizonWindow(10, 10),
                new RollingHorizonWindow(20, 10)
        ));
        AtomicBoolean cancel = new AtomicBoolean(false);
        RollingHorizonRunner runner = new RollingHorizonRunner(model, false);
        List<RollingHorizonRunner.WindowRunResult> runs = runner.run(
                plan,
                idx -> {
                    if (idx == 0) {
                        cancel.set(true);
                    }
                    return null;
                },
                cancel
        );
        // Window 0 still runs (cancel set during its live-state hook); windows 1+ are skipped.
        assertThat(runs).hasSize(1);
        assertThat(cancel.get()).isTrue();
    }

    @Test
    void runnerExecutesOneIndependentReplicationPerWindowWhenWarmStartOff() throws Exception {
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
        RollingHorizonRunner runner = new RollingHorizonRunner(model, false);
        List<RollingHorizonRunner.WindowRunResult> runs = runner.run(plan, null, new AtomicBoolean(false));
        assertThat(runs).hasSize(2);
        assertThat(runs.get(0).results().kpi()).containsKey("departures");
        assertThat(runs.get(1).forecastSeed()).isEqualTo(plan.forecastSeedForWindow(1));
        assertThat(runs.get(0).summaryStub()).containsEntry("independentSeededRun", true);
        assertThat(runs.get(0).results().horizonTicks()).isLessThanOrEqualTo(model.horizonTicks());
    }

    @Test
    void horizonOverrideAndWarmStartCarryStoreBetweenWindows() throws Exception {
        Map<String, Object> doc = MAPPER.readValue("""
                {
                  "format": "sim-model-v1",
                  "id": "rh-warm",
                  "version": "0.0.1",
                  "time": { "unit": "min", "horizon": "60m", "warmup": "0m" },
                  "resources": [ { "id": "cranes", "capacity": 1 } ],
                  "distributions": [
                    { "id": "arr", "type": "exponential", "mean": 100 },
                    { "id": "svc", "type": "exponential", "mean": 1 }
                  ],
                  "init": { "map": [ { "target": "yard.tons", "value": 100 } ] },
                  "flow": [
                    { "id": "src", "block": "Source", "agent": "Truck", "interarrival": "dist.arr", "next": "store" },
                    { "id": "store", "block": "Store", "storeId": "yard", "capacityTons": 5000, "next": "svc" },
                    { "id": "svc", "block": "Service", "seize": "cranes", "delay": "dist.svc", "next": "sink" },
                    { "id": "sink", "block": "Sink" }
                  ],
                  "outputs": { "kpi": ["departures"] }
                }
                """, new tools.jackson.core.type.TypeReference<>() {
        });
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        long compiledHorizon = model.horizonTicks();
        RollingHorizonPlan plan = new RollingHorizonPlan(7L, 1L, List.of(
                new RollingHorizonWindow(0, 5),
                new RollingHorizonWindow(5, 5)
        ));
        // Window 1 would re-seed yard=999 from live; warm-start carry must win (keep 100).
        RollingHorizonRunner runner = new RollingHorizonRunner(model, true);
        List<RollingHorizonRunner.WindowRunResult> runs = runner.run(
                plan,
                idx -> new LiveStateMapper.LiveStateRunInputs(
                        Map.of(),
                        Map.of("yard", idx == 0 ? 100.0 : 999.0)
                ),
                new AtomicBoolean(false)
        );
        assertThat(runs).hasSize(2);

        long overrideTicks = Math.round(5 * model.ticksPerMinute());
        assertThat(runs.get(0).results().horizonTicks()).isLessThanOrEqualTo(overrideTicks);
        assertThat(overrideTicks).isLessThan(compiledHorizon);

        Number w0Tons = (Number) runs.get(0).results().entityStats().get("store.yard.tons");
        Number w1Tons = (Number) runs.get(1).results().entityStats().get("store.yard.tons");
        assertThat(w0Tons.doubleValue()).isEqualTo(100.0);
        assertThat(w1Tons.doubleValue()).isEqualTo(100.0);
        assertThat(runs.get(0).summaryStub()).containsEntry("warmStarted", false);
        assertThat(runs.get(1).summaryStub()).containsEntry("warmStarted", true);
        assertThat(runs.get(1).summaryStub()).containsEntry("independentSeededRun", false);

        WarmStartState carry = WarmStartState.fromResults(runs.get(0).results());
        assertThat(carry.initState()).containsEntry("yard", 100.0);
        assertThat(carry.params()).containsEntry("cranesCount", 1.0);
        WarmStartState merged = carry.mergeOverlay(Map.of(), Map.of("yard", 999.0));
        assertThat(merged.initState()).containsEntry("yard", 100.0);
    }

    @Test
    void carryWinsIsDefaultCollisionMode() throws Exception {
        CompiledSimModel model = compileWarmYardModel();
        RollingHorizonPlan plan = twoWindowsPlan();
        RollingHorizonRunner runner = new RollingHorizonRunner(model, true, WarmStartCollisionMode.CARRY_WINS);
        List<RollingHorizonRunner.WindowRunResult> runs = runner.run(
                plan,
                idx -> new LiveStateMapper.LiveStateRunInputs(
                        Map.of(),
                        Map.of("yard", idx == 0 ? 100.0 : 999.0)
                ),
                new AtomicBoolean(false)
        );
        Number w1Tons = (Number) runs.get(1).results().entityStats().get("store.yard.tons");
        assertThat(w1Tons.doubleValue()).isEqualTo(100.0);
        assertThat(runner.collisionMode()).isEqualTo(WarmStartCollisionMode.CARRY_WINS);
    }

    @Test
    void liveWinsCollisionModeLetsSnapshotOverrideCarry() throws Exception {
        CompiledSimModel model = compileWarmYardModel();
        RollingHorizonPlan plan = twoWindowsPlan();
        RollingHorizonRunner runner = new RollingHorizonRunner(model, true, WarmStartCollisionMode.LIVE_WINS);
        List<RollingHorizonRunner.WindowRunResult> runs = runner.run(
                plan,
                idx -> new LiveStateMapper.LiveStateRunInputs(
                        Map.of(),
                        Map.of("yard", idx == 0 ? 100.0 : 777.0)
                ),
                new AtomicBoolean(false)
        );
        Number w1Tons = (Number) runs.get(1).results().entityStats().get("store.yard.tons");
        assertThat(w1Tons.doubleValue()).isEqualTo(777.0);
        assertThat(runner.collisionMode()).isEqualTo(WarmStartCollisionMode.LIVE_WINS);

        WarmStartState carry = new WarmStartState(Map.of("yard", 100.0), Map.of());
        WarmStartState liveWins = carry.mergeOverlay(Map.of(), Map.of("yard", 777.0), WarmStartCollisionMode.LIVE_WINS);
        WarmStartState carryWins = carry.mergeOverlay(Map.of(), Map.of("yard", 777.0), WarmStartCollisionMode.CARRY_WINS);
        assertThat(liveWins.initState()).containsEntry("yard", 777.0);
        assertThat(carryWins.initState()).containsEntry("yard", 100.0);
        assertThat(WarmStartCollisionMode.fromPreferLive(true)).isEqualTo(WarmStartCollisionMode.LIVE_WINS);
        assertThat(WarmStartCollisionMode.parse("LIVE_WINS")).isEqualTo(WarmStartCollisionMode.LIVE_WINS);
    }

    @Test
    void warmStartExportsNamedResourceCapacityParamForReplication() throws Exception {
        Map<String, Object> doc = MAPPER.readValue("""
                {
                  "format": "sim-model-v1",
                  "id": "rh-warm-named-cap",
                  "version": "0.0.1",
                  "time": { "unit": "min", "horizon": "60m", "warmup": "0m" },
                  "parameters": [ { "name": "craneCount", "default": 2 } ],
                  "resources": [ { "id": "cranes", "capacity": "param.craneCount" } ],
                  "distributions": [
                    { "id": "arr", "type": "exponential", "mean": 100 },
                    { "id": "svc", "type": "exponential", "mean": 1 }
                  ],
                  "init": { "map": [ { "target": "yard.tons", "value": 0 } ] },
                  "flow": [
                    { "id": "src", "block": "Source", "agent": "Truck", "interarrival": "dist.arr", "next": "svc" },
                    { "id": "svc", "block": "Service", "seize": "cranes", "delay": "dist.svc", "next": "sink" },
                    { "id": "sink", "block": "Sink" }
                  ],
                  "outputs": { "kpi": ["departures"] }
                }
                """, new tools.jackson.core.type.TypeReference<>() {
        });
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        assertThat(model.resourceCapacityParams()).containsEntry("cranes", "craneCount");

        SimResults first = model.run(1L, Map.of("craneCount", 7.0), Map.of(), null);
        WarmStartState bare = WarmStartState.fromResults(first);
        assertThat(bare.params()).containsEntry("cranesCount", 7.0);
        assertThat(bare.params()).doesNotContainKey("craneCount");

        WarmStartState named = WarmStartState.fromResults(first, model.resourceCapacityParams());
        assertThat(named.params()).containsEntry("cranesCount", 7.0);
        assertThat(named.params()).containsEntry("craneCount", 7.0);

        // Default params still have craneCount=2; carry must overwrite via named key.
        WarmStartState merged = named.mergeOverlay(Map.of("craneCount", 2.0), Map.of());
        assertThat(merged.params()).containsEntry("craneCount", 7.0);

        RollingHorizonRunner runner = new RollingHorizonRunner(model, true);
        List<RollingHorizonRunner.WindowRunResult> runs = runner.run(
                twoWindowsPlan(),
                idx -> new LiveStateMapper.LiveStateRunInputs(
                        Map.of("craneCount", idx == 0 ? 7.0 : 2.0),
                        Map.of()
                ),
                new AtomicBoolean(false)
        );
        Number w1Cap = (Number) runs.get(1).results().entityStats().get("resource.cranes.capacity");
        assertThat(w1Cap.doubleValue())
                .as("window 1 must keep carried capacity 7, not live default 2")
                .isEqualTo(7.0);
    }

    private static CompiledSimModel compileWarmYardModel() throws Exception {
        Map<String, Object> doc = MAPPER.readValue("""
                {
                  "format": "sim-model-v1",
                  "id": "rh-warm-collision",
                  "version": "0.0.1",
                  "time": { "unit": "min", "horizon": "60m", "warmup": "0m" },
                  "resources": [ { "id": "cranes", "capacity": 1 } ],
                  "distributions": [
                    { "id": "arr", "type": "exponential", "mean": 100 },
                    { "id": "svc", "type": "exponential", "mean": 1 }
                  ],
                  "init": { "map": [ { "target": "yard.tons", "value": 100 } ] },
                  "flow": [
                    { "id": "src", "block": "Source", "agent": "Truck", "interarrival": "dist.arr", "next": "store" },
                    { "id": "store", "block": "Store", "storeId": "yard", "capacityTons": 5000, "next": "svc" },
                    { "id": "svc", "block": "Service", "seize": "cranes", "delay": "dist.svc", "next": "sink" },
                    { "id": "sink", "block": "Sink" }
                  ],
                  "outputs": { "kpi": ["departures"] }
                }
                """, new tools.jackson.core.type.TypeReference<>() {
        });
        return new SimModelCompiler().compile(doc);
    }

    private static RollingHorizonPlan twoWindowsPlan() {
        return new RollingHorizonPlan(7L, 1L, List.of(
                new RollingHorizonWindow(0, 5),
                new RollingHorizonWindow(5, 5)
        ));
    }
}
