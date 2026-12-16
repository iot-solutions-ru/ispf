package com.ispf.plugin.sim.abm;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;

/** FIFO inbox for one agent instance. */
public final class AgentMailbox {

    private final Deque<SimMessage> queue = new ArrayDeque<>();

    public void post(SimMessage message) {
        queue.addLast(message);
    }

    public boolean hasMessages() {
        return !queue.isEmpty();
    }

    public Optional<SimMessage> peek() {
        return Optional.ofNullable(queue.peekFirst());
    }

    public Optional<SimMessage> take() {
        return Optional.ofNullable(queue.pollFirst());
    }

    public void clear() {
        queue.clear();
    }

    public int size() {
        return queue.size();
    }
}
