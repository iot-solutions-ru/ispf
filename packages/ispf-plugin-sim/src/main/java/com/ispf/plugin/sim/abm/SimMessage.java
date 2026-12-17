package com.ispf.plugin.sim.abm;

import java.util.Objects;

/** Immutable message delivered to an agent mailbox. */
public record SimMessage(String type, Object payload) {

    public SimMessage {
        Objects.requireNonNull(type, "type");
    }

    public static SimMessage of(String type) {
        return new SimMessage(type, null);
    }
}
