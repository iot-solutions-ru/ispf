package com.ispf.plugin.sim.abm;

import java.util.Objects;
import java.util.function.Predicate;

/**
 * Steps a {@link Statechart} for one agent when messages arrive.
 * Guards are simple string equality against a caller-supplied predicate (expression binding is E2+).
 * <p>
 * Mailbox semantics (E2):
 * <ul>
 *   <li>Message-triggered transitions consume the head only when {@code message} matches
 *       and the guard (if any) passes.</li>
 *   <li>Transitions with an empty/absent message trigger are <strong>spontaneous</strong>:
 *       they never consume the mailbox ({@link #stepSpontaneous()}).</li>
 *   <li>If the head's type matches no message-triggered transition from the current state,
 *       it is <strong>dropped</strong> so it cannot block later messages forever.</li>
 *   <li>If the type matches but every candidate guard fails, the head is <strong>deferred</strong>
 *       (left in place) so a later step can succeed when the guard becomes true.</li>
 * </ul>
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

    /** Deliver a message and attempt one message-driven transition step. */
    public boolean onMessage(SimMessage message) {
        mailbox.post(message);
        return stepOnNextMessage();
    }

    /**
     * If the head mailbox message matches a message-triggered transition from {@code currentState},
     * consume it and move. If the type is unknown for this state, drop the head. If the type
     * matches but guards fail, leave the head (defer). Spontaneous transitions are ignored here.
     *
     * @return true if state changed
     */
    public boolean stepOnNextMessage() {
        if (!mailbox.hasMessages()) {
            return false;
        }
        SimMessage head = mailbox.peek().orElseThrow();
        boolean sawTypeMatch = false;
        for (StatechartTransition tr : chart.transitions()) {
            if (!tr.from().equals(currentState)) {
                continue;
            }
            if (tr.message().isEmpty()) {
                // Spontaneous transitions must not consume mailbox heads.
                continue;
            }
            if (!tr.message().get().equals(head.type())) {
                continue;
            }
            sawTypeMatch = true;
            if (tr.guard().isPresent() && !guardEvaluator.test(tr.guard().get())) {
                continue;
            }
            mailbox.take();
            currentState = tr.to();
            return true;
        }
        if (!sawTypeMatch) {
            // Unmatched head: drop so it cannot block the queue forever.
            mailbox.take();
        }
        return false;
    }

    /**
     * Fire at most one spontaneous transition (no message trigger) from {@code currentState}.
     * Does not read or modify the mailbox.
     *
     * @return true if state changed
     */
    public boolean stepSpontaneous() {
        for (StatechartTransition tr : chart.transitions()) {
            if (!tr.from().equals(currentState)) {
                continue;
            }
            if (tr.message().isPresent()) {
                continue;
            }
            if (tr.guard().isPresent() && !guardEvaluator.test(tr.guard().get())) {
                continue;
            }
            currentState = tr.to();
            return true;
        }
        return false;
    }
}
