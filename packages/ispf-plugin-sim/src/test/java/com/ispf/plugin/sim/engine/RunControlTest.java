package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pause/resume is between events only; with speed=1 and correct pause boundaries, KPI hash is unchanged.
 */
class RunControlTest {

  @Test
  void pauseResumePreservesResultsHash() throws Exception {
    Map<String, Object> doc = delayChainDoc();
    CompiledSimModel model = new SimModelCompiler().compile(doc);
    long seed = 42L;
    SimResults baseline = model.run(seed, Map.of(), Map.of(), new AtomicBoolean(false));

    RunControl control = new RunControl();
    AtomicReference<String> hashWithPause = new AtomicReference<>();
    // Pause before start so the runner blocks at the first between-event boundary (no race).
    control.setPaused(true);
    Thread runner =
        new Thread(
            () -> {
              SimResults r =
                  model.run(seed, Map.of(), Map.of(), new AtomicBoolean(false), control);
              hashWithPause.set(r.resultsHash());
            },
            "run-control-pause-resume");
    runner.start();

    assertThat(awaitAlive(runner, 5, TimeUnit.SECONDS)).isTrue();
    assertThat(control.isPaused()).isTrue();
    // Still blocked after a short wait — proves pause is held mid-run, not a finished race.
    Thread.sleep(50);
    assertThat(runner.isAlive()).isTrue();

    control.setPaused(false);
    runner.join(TimeUnit.SECONDS.toMillis(30));
    assertThat(runner.isAlive()).isFalse();
    assertThat(hashWithPause.get()).isEqualTo(baseline.resultsHash());
  }

  @Test
  void cancelWhilePausedUnblocksAwait() throws Exception {
    RunControl control = new RunControl();
    AtomicBoolean cancelled = new AtomicBoolean(false);
    control.setPaused(true);
    Thread waiter =
        new Thread(
            () -> control.awaitBetweenEvents(cancelled),
            "run-control-cancel-while-paused");
    waiter.start();
    assertThat(awaitAlive(waiter, 5, TimeUnit.SECONDS)).isTrue();
    cancelled.set(true);
    waiter.join(TimeUnit.SECONDS.toMillis(5));
    assertThat(waiter.isAlive()).isFalse();
  }

  @Test
  void interruptWhilePausedKeepsWaitingUntilResume() throws Exception {
    RunControl control = new RunControl();
    AtomicBoolean cancelled = new AtomicBoolean(false);
    control.setPaused(true);
    Thread waiter =
        new Thread(
            () -> control.awaitBetweenEvents(cancelled),
            "run-control-interrupt-while-paused");
    waiter.start();
    assertThat(awaitAlive(waiter, 5, TimeUnit.SECONDS)).isTrue();
    waiter.interrupt();
    Thread.sleep(50);
    assertThat(waiter.isAlive()).isTrue();
    assertThat(waiter.isInterrupted()).isFalse();
    control.setPaused(false);
    waiter.join(TimeUnit.SECONDS.toMillis(5));
    assertThat(waiter.isAlive()).isFalse();
  }

  @Test
  void speedOneWithoutPauseMatchesBaseline() {
    Map<String, Object> doc = delayChainDoc();
    CompiledSimModel model = new SimModelCompiler().compile(doc);
    long seed = 7L;
    SimResults baseline = model.run(seed, Map.of(), Map.of(), new AtomicBoolean(false));
    RunControl control = new RunControl();
    control.setSpeedMultiplier(1.0);
    SimResults withControl =
        model.run(seed, Map.of(), Map.of(), new AtomicBoolean(false), control);
    assertThat(withControl.resultsHash()).isEqualTo(baseline.resultsHash());
  }

  @Test
  void publishInspectOmitsNullFieldsWithoutStatechart() {
    RunControl control = new RunControl();
    Map<String, Object> snap = new LinkedHashMap<>();
    snap.put("entityId", 1);
    snap.put("type", "Job");
    snap.put("block", "d1");
    snap.put("state", null);
    snap.put("t", 10L);
    control.publishInspect(snap);
    Map<String, Object> live = control.liveInspect();
    assertThat(live).containsEntry("entityId", 1).containsEntry("block", "d1");
    assertThat(live).doesNotContainKey("state");
  }

  @Test
  void inspectDuringRunWithoutStatechartDoesNotFail() {
    Map<String, Object> doc = delayChainDoc();
    CompiledSimModel model = new SimModelCompiler().compile(doc);
    RunControl control = new RunControl();
    control.markControlPolled();
    control.setInspectEntityId(1);
    SimResults results = model.run(11L, Map.of(), Map.of(), new AtomicBoolean(false), control);
    assertThat(results.kpi().getOrDefault("arrivals", 0.0)).isGreaterThan(0);
    Map<String, Object> inspect = control.liveInspect();
    // Entity 1 may already be disposed by end of horizon — either a snapshot or missing flag is fine;
    // the critical assertion is that Map.copyOf never threw mid-run.
    assertThat(inspect).isNotNull();
  }

  @Test
  void shouldPublishLiveThrottlesAndRequiresInterest() {
    RunControl control = new RunControl();
    assertThat(control.shouldPublishLive()).isFalse();
    control.markControlPolled();
    assertThat(control.shouldPublishLive()).isTrue();
    assertThat(control.shouldPublishLive()).isFalse();
  }

  private static boolean awaitAlive(Thread thread, long timeout, TimeUnit unit) throws InterruptedException {
    long deadline = System.nanoTime() + unit.toNanos(timeout);
    while (System.nanoTime() < deadline) {
      if (thread.isAlive()) {
        return true;
      }
      Thread.sleep(5);
    }
    return thread.isAlive();
  }

  private static Map<String, Object> delayChainDoc() {
    Map<String, Object> doc = new LinkedHashMap<>();
    doc.put("format", "sim-model-v1");
    doc.put("id", "run-control-micro");
    doc.put("time", Map.of("unit", "min", "horizon", "1000m", "tickResolutionMs", 60_000));
    doc.put(
        "flow",
        java.util.List.of(
            Map.of("id", "src", "block", "Source", "agent", "Job", "interarrival", 5, "next", "d1"),
            Map.of("id", "d1", "block", "Delay", "delay", 2, "next", "sink"),
            Map.of("id", "sink", "block", "Sink")));
    return doc;
  }
}
