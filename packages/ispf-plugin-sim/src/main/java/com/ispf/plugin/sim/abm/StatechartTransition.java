package com.ispf.plugin.sim.abm;

import java.util.Optional;

/** One directed transition with optional message trigger, guard, and delay metadata. */
public record StatechartTransition(
        String from,
        String to,
        Optional<String> message,
        Optional<String> guard,
        Optional<Double> delay
) {
}
