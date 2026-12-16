package com.ispf.plugin.sim.abm;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Declarative statechart: named states and transitions (message / guard / delay metadata).
 */
public final class Statechart {

    private final String initial;
    private final Set<String> states;
    private final List<StatechartTransition> transitions;

    public Statechart(String initial, Set<String> states, List<StatechartTransition> transitions) {
        this.initial = Objects.requireNonNull(initial, "initial");
        this.states = Set.copyOf(states);
        this.transitions = List.copyOf(transitions);
        if (!states.contains(initial)) {
            throw new IllegalArgumentException("initial state '" + initial + "' not in states");
        }
    }

    public String initial() {
        return initial;
    }

    public Set<String> states() {
        return states;
    }

    public List<StatechartTransition> transitions() {
        return transitions;
    }

    /**
     * Build from a {@code statecharts} entry map (sim-model-v1 fragment).
     */
    @SuppressWarnings("unchecked")
    public static Statechart fromMap(Map<String, Object> doc) {
        String initial = requireNonBlank(doc.get("initial"), "initial");
        Set<String> stateNames = new java.util.HashSet<>();
        Object statesObj = doc.get("states");
        boolean explicitStates = false;
        if (statesObj instanceof Map<?, ?> sm && !sm.isEmpty()) {
            explicitStates = true;
            for (Object k : sm.keySet()) {
                stateNames.add(String.valueOf(k));
            }
            if (!stateNames.contains(initial)) {
                throw new IllegalArgumentException("initial state '" + initial + "' not in states");
            }
        } else {
            stateNames.add(initial);
        }

        List<StatechartTransition> transitions = new java.util.ArrayList<>();
        Object trObj = doc.get("transitions");
        if (trObj instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> raw)) {
                    continue;
                }
                Map<String, Object> t = (Map<String, Object>) raw;
                String from = requireNonBlank(t.get("from"), "from");
                String to = requireNonBlank(t.get("to"), "to");
                if (explicitStates) {
                    if (!stateNames.contains(from)) {
                        throw new IllegalArgumentException(
                                "transition 'from' state '" + from + "' not in states");
                    }
                    if (!stateNames.contains(to)) {
                        throw new IllegalArgumentException(
                                "transition 'to' state '" + to + "' not in states");
                    }
                } else {
                    stateNames.add(from);
                    stateNames.add(to);
                }
                String msg = firstNonBlank(t, "message", "on");
                String guard = t.get("guard") != null ? String.valueOf(t.get("guard")) : null;
                Double delay = null;
                if (t.get("delay") instanceof Number n) {
                    delay = n.doubleValue();
                }
                transitions.add(new StatechartTransition(
                        from,
                        to,
                        msg != null && !msg.isBlank() ? Optional.of(msg) : Optional.empty(),
                        guard != null && !guard.isBlank() ? Optional.of(guard) : Optional.empty(),
                        delay != null ? Optional.of(delay) : Optional.empty()
                ));
            }
        }
        return new Statechart(initial, stateNames, transitions);
    }

    private static String requireNonBlank(Object value, String field) {
        if (value == null) {
            throw new IllegalArgumentException("statechart requires '" + field + "'");
        }
        String s = String.valueOf(value);
        if (s.isBlank() || "null".equals(s)) {
            throw new IllegalArgumentException("statechart requires '" + field + "'");
        }
        return s;
    }

    private static String firstNonBlank(Map<String, Object> t, String... keys) {
        for (String k : keys) {
            Object v = t.get(k);
            if (v != null) {
                String s = String.valueOf(v);
                if (!s.isBlank()) {
                    return s;
                }
            }
        }
        return null;
    }
}
