package com.ispf.core.object;

import com.fasterxml.jackson.annotation.JsonCreator;

/**
 * Severity level for object events (alarms, notifications).
 * Names only. A numeric index is not a level.
 */
public enum EventLevel {
    DEBUG,
    INFO,
    WARNING,
    ERROR,
    CRITICAL;

    @JsonCreator
    public static EventLevel fromJson(String value) {
        if (value == null) {
            return null;
        }
        for (EventLevel level : values()) {
            if (level.name().equals(value)) {
                return level;
            }
        }
        throw new IllegalArgumentException("Unknown event level: " + value);
    }
}
