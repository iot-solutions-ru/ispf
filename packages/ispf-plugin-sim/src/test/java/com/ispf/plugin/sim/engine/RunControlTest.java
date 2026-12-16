package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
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
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch resume = new CountDownLatch(1);
    Thread runner =
        new Thread(
            () -> {
              started.countDown();
              control.setPaused(true);
              SimResults r =
                  model.run(seed, Map.of(), Map.of(), new AtomicBoolean(false), control);
              hashWithPause.set(r.resultsHash());
            });
    runner.start();
    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
    control.setPaused(false);
    runner.join(TimeUnit.SECONDS.toMillis(30));
    assertThat(hashWithPause.get()).isEqualTo(baseline.resultsHash());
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