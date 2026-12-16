package com.ispf.plugin.sim.abm;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class StatechartRuntimeTest {

  @Test
  void transitionsOnMatchingMessage() {
    Statechart chart =
        new Statechart(
            "idle",
            Set.of("idle", "busy"),
            List.of(
                new StatechartTransition(
                    "idle", "busy", Optional.of("start"), Optional.empty(), Optional.empty())));
    StatechartRuntime rt = new StatechartRuntime(chart, new AgentMailbox());
    assertThat(rt.currentState()).isEqualTo("idle");
    assertThat(rt.onMessage(SimMessage.of("start"))).isTrue();
    assertThat(rt.currentState()).isEqualTo("busy");
  }

  @Test
  void guardFailureIsNoOp() {
    Statechart chart =
        new Statechart(
            "idle",
            Set.of("idle", "busy"),
            List.of(
                new StatechartTransition(
                    "idle",
                    "busy",
                    Optional.of("start"),
                    Optional.of("allowed"),
                    Optional.empty())));
    StatechartRuntime rt = new StatechartRuntime(chart, new AgentMailbox(), guard -> false);
    rt.mailbox().post(SimMessage.of("start"));
    assertThat(rt.stepOnNextMessage()).isFalse();
    assertThat(rt.currentState()).isEqualTo("idle");
    assertThat(rt.mailbox().size()).isEqualTo(1);
  }

  @Test
  void guardPassConsumesMessage() {
    Statechart chart =
        new Statechart(
            "idle",
            Set.of("idle", "busy"),
            List.of(
                new StatechartTransition(
                    "idle",
                    "busy",
                    Optional.of("go"),
                    Optional.of("ok"),
                    Optional.empty())));
    StatechartRuntime rt =
        new StatechartRuntime(chart, new AgentMailbox(), g -> "ok".equals(g));
    assertThat(rt.onMessage(SimMessage.of("go"))).isTrue();
    assertThat(rt.currentState()).isEqualTo("busy");
    assertThat(rt.mailbox().size()).isZero();
  }
}