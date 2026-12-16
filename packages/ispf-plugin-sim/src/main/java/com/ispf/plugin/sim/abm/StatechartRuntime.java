package com.ispf.plugin.sim.abm;

import java.util.Objects;
import java.util.function.Predicate;

/**
 * Steps a {@link Statechart} for one agent when messages arrive.
 * Guards are simple string equality against a caller-supplied predicate (expression binding is E2+).
 */
public final class StatechartRuntime {

    private final Statechart chart;
    private final AgentMailbox mailbox;
    private String currentState;
    private final Predicate<String> guardEvaluator;

    public StatechartRuntime(Statechart chart, AgentMailbox mailbox, Predicate<String> guardEvaluator) {
        this.chart = Objects.requireNonNull(chart);
        this.mailbox = Objects.requireNonNull(mailbox);
        this.currentState = chart.initial();
        this.guardEvaluator = guardEvaluator != null ? guardEvaluator : g -> true;
    }

    public StatechartRuntime(Statechart chart, AgentMailbox mailbox) {
        this(chart, mailbox, null);
    }

    public String currentState() {
        return currentState;
    }

    public AgentMailbox mailbox() {
        return mailbox;
    }

    /** Deliver a message and attempt one transition step. */
    public boolean onMessage(SimMessage message) {
        mailbox.post(message);
        return stepOnNextMessage();
    }

    /**
     * If the head mailbox message matches a transition from {@code currentState}, consume it and move.
     *
     * @return true if state changed
     */
    public boolean stepOnNextMessage() {
        if (!mailbox.hasMessages()) {
            return false;
        }
        SimMessage head = mailbox.peek().orElseThrow();
        for (StatechartTransition tr : chart.transitions()) {
            if (!tr.from().equals(currentState)) {
                continue;
            }
            if (tr.message().isPresent() && !tr.message().get().equals(head.type())) {
                continue;
            }
            if (tr.guard().isPresent() && !guardEvaluator.test(tr.guard().get())) {
                continue;
            }
            mailbox.take();
            currentState = tr.to();
            return true;
        }
        return false;
    }
}