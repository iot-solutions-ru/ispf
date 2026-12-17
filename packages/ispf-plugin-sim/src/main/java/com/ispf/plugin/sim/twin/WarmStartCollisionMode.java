package com.ispf.plugin.sim.twin;

import java.util.Locale;

/**
 * How {@link WarmStartState#mergeOverlay} resolves keys present in both the carried
 * end-of-window state and a live-state snapshot for the next window.
 */
public enum WarmStartCollisionMode {

    /** Default: carried store/resource values win; live fills missing keys only. */
    CARRY_WINS,

    /** Live snapshot wins collisions; carry fills missing keys only. */
    LIVE_WINS;

    public static WarmStartCollisionMode fromPreferLive(boolean preferLive) {
        return preferLive ? LIVE_WINS : CARRY_WINS;
    }

    /**
     * Parses {@code CARRY_WINS}/{@code LIVE_WINS} or boolean-ish {@code preferLive} aliases.
     * Null/blank → {@link #CARRY_WINS}.
     */
    public static WarmStartCollisionMode parse(Object raw) {
        if (raw == null) {
            return CARRY_WINS;
        }
        if (raw instanceof Boolean b) {
            return fromPreferLive(b);
        }
        String s = String.valueOf(raw).trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) {
            return CARRY_WINS;
        }
        String key = s.toUpperCase(Locale.ROOT).replace('-', '_');
        return switch (key) {
            case "CARRY_WINS", "CARRY", "WARM_START", "WARMSTART" -> CARRY_WINS;
            case "LIVE_WINS", "LIVE", "PREFER_LIVE", "PREFERLIVE" -> LIVE_WINS;
            case "TRUE", "1", "YES" -> LIVE_WINS;
            case "FALSE", "0", "NO" -> CARRY_WINS;
            default -> throw new IllegalArgumentException(
                    "unknown warmStartCollision '" + raw + "' (use CARRY_WINS|LIVE_WINS or preferLive boolean)");
        };
    }
}
