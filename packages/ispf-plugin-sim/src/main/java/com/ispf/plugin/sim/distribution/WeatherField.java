package com.ispf.plugin.sim.distribution;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/**
 * One or more weather Markov chains keyed by zone. A model that only declares top-level
 * {@code weather.states} is a single legacy zone stepped on the {@code weather} RNG stream
 * so existing draws stay put. Named zones each use {@code weather.<zone>}.
 */
public final class WeatherField {

    public static final String DEFAULT_ZONE = "default";

    private final LinkedHashMap<String, WeatherMarkov> zones;
    private final boolean legacyStream;

    public WeatherField(Map<String, WeatherMarkov> zones, boolean legacyStream) {
        this.zones = new LinkedHashMap<>();
        if (zones != null) {
            this.zones.putAll(zones);
        }
        this.legacyStream = legacyStream;
    }

    public Set<String> zones() {
        return zones.keySet();
    }

    public String state() {
        return state(DEFAULT_ZONE);
    }

    public String state(String zone) {
        String key = zone == null || zone.isBlank() ? DEFAULT_ZONE : zone;
        WeatherMarkov chain = zones.get(key);
        if (chain == null) {
            chain = zones.get(DEFAULT_ZONE);
        }
        if (chain == null && !zones.isEmpty()) {
            chain = zones.values().iterator().next();
        }
        return chain == null ? "clear" : chain.state();
    }

    /**
     * Steps every zone once. {@code streams} is asked for {@code weather} in legacy mode and
     * {@code weather.<zone>} otherwise. Returns whether any zone changed state.
     */
    public boolean step(Function<String, RandomGenerator> streams) {
        if (zones.isEmpty()) {
            return false;
        }
        boolean changed = false;
        if (legacyStream) {
            WeatherMarkov chain = zones.get(DEFAULT_ZONE);
            if (chain == null) {
                chain = zones.values().iterator().next();
            }
            String before = chain.state();
            chain.step(streams.apply("weather"));
            return !before.equals(chain.state());
        }
        for (var entry : zones.entrySet()) {
            String before = entry.getValue().state();
            entry.getValue().step(streams.apply("weather." + entry.getKey()));
            changed |= !before.equals(entry.getValue().state());
        }
        return changed;
    }
}
