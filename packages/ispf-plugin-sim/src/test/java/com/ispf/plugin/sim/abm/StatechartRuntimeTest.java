package com.ispf.plugin.sim.abm;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    // Type matched but guard failed → defer (leave head).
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

  @Test
  void unmatchedHeadIsDroppedSoLaterMessagesCanFire() {
    Statechart chart =
        new Statechart(
            "idle",
            Set.of("idle", "busy"),
            List.of(
                new StatechartTransition(
                    "idle", "busy", Optional.of("start"), Optional.empty(), Optional.empty())));
    StatechartRuntime rt = new StatechartRuntime(chart, new AgentMailbox());
    rt.mailbox().post(SimMessage.of("noise"));
    rt.mailbox().post(SimMessage.of("start"));
    assertThat(rt.stepOnNextMessage()).isFalse();
    assertThat(rt.currentState()).isEqualTo("idle");
    assertThat(rt.mailbox().size()).isEqualTo(1);
    assertThat(rt.stepOnNextMessage()).isTrue();
    assertThat(rt.currentState()).isEqualTo("busy");
    assertThat(rt.mailbox().size()).isZero();
  }

  @Test
  void emptyMessageTransitionDoesNotConsumeMailbox() {
    Statechart chart =
        new Statechart(
            "idle",
            Set.of("idle", "ready", "busy"),
            List.of(
                new StatechartTransition(
                    "idle", "ready", Optional.empty(), Optional.empty(), Optional.empty()),
                new StatechartTransition(
                    "ready", "busy", Optional.of("start"), Optional.empty(), Optional.empty())));
    StatechartRuntime rt = new StatechartRuntime(chart, new AgentMailbox());
    rt.mailbox().post(SimMessage.of("start"));
    // Message step must not let the spontaneous edge steal the head.
    assertThat(rt.stepOnNextMessage()).isFalse();
    assertThat(rt.currentState()).isEqualTo("idle");
    assertThat(rt.mailbox().size()).isZero(); // unmatched in idle → dropped
    rt.mailbox().post(SimMessage.of("start"));
    assertThat(rt.stepSpontaneous()).isTrue();
    assertThat(rt.currentState()).isEqualTo("ready");
    assertThat(rt.mailbox().size()).isEqualTo(1);
    assertThat(rt.stepOnNextMessage()).isTrue();
    assertThat(rt.currentState()).isEqualTo("busy");
  }

  @Test
  void fromMapRejectsMissingInitialFromTo() {
    assertThatThrownBy(() -> Statechart.fromMap(Map.of("states", Map.of("a", Map.of()))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("initial");
    assertThatThrownBy(
            () ->
                Statechart.fromMap(
                    Map.of(
                        "initial",
                        "a",
                        "states",
                        Map.of("a", Map.of()),
                        "transitions",
                        List.of(Map.of("to", "a")))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("from");
    assertThatThrownBy(
            () ->
                Statechart.fromMap(
                    Map.of(
                        "initial",
                        "a",
                        "states",
                        Map.of("a", Map.of()),
                        "transitions",
                        List.of(Map.of("from", "a")))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("to");
  }

  @Test
  void fromMapRejectsUnknownFromToWhenStatesExplicit() {
    assertThatThrownBy(
            () ->
                Statechart.fromMap(
                    Map.of(
                        "initial",
                        "a",
                        "states",
                        Map.of("a", Map.of(), "b", Map.of()),
                        "transitions",
                        List.of(Map.of("from", "typo", "to", "b", "message", "go")))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("from");
    assertThatThrownBy(
            () ->
                Statechart.fromMap(
                    Map.of(
                        "initial",
                        "a",
                        "states",
                        Map.of("a", Map.of(), "b", Map.of()),
                        "transitions",
                        List.of(Map.of("from", "a", "to", "typo", "message", "go")))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("to");
  }
}
