package com.ispf.plugin.sim.spi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Mutable view of a sim-model document while {@link SimBlockProvider}s expand macros.
 * Providers may ensure resources, distributions, networks, calendars, and parameters
 * exist (prefixed) so composed models do not collide.
 * <p>
 * {@code ensure*} methods are idempotent by name/id: when several identical macros
 * expand in one document, the second call keeps the first parameter/resource/etc.
 * and does not overwrite defaults. Authors that need distinct capacities should pass
 * distinct ids (or distinct param names) on each macro instance.
 * </p>
 */
public final class SimBlockCompileContext {

    private final Map<String, Object> document;

    public SimBlockCompileContext(Map<String, Object> document) {
        this.document = Objects.requireNonNull(document, "document");
    }

    public Map<String, Object> document() {
        return document;
    }

    @SuppressWarnings("unchecked")
    public void ensureParameter(Map<String, Object> parameter) {
        Object name = parameter.get("name");
        if (name == null || String.valueOf(name).isBlank()) {
            return;
        }
        Object raw = document.get("parameters");
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m && nameEquals(m.get("name"), name)) {
                    return;
                }
            }
            ((List<Object>) list).add(new LinkedHashMap<>(parameter));
            return;
        }
        // Compiler also accepts map form: { name: 4 } or { name: { default: 4, type: "int" } }.
        // Preserve existing keys — do not replace the map with a one-entry list.
        if (raw instanceof Map<?, ?> map) {
            String key = String.valueOf(name);
            if (!map.containsKey(key)) {
                Object def = parameter.get("default");
                Map<String, Object> nested = new LinkedHashMap<>();
                if (parameter.get("type") != null) {
                    nested.put("type", parameter.get("type"));
                }
                if (def != null) {
                    nested.put("default", def);
                }
                ((Map<String, Object>) map).put(key, nested.isEmpty() ? def : nested);
            }
            return;
        }
        List<Object> created = new ArrayList<>();
        created.add(new LinkedHashMap<>(parameter));
        document.put("parameters", created);
    }

    @SuppressWarnings("unchecked")
    public void ensureResource(Map<String, Object> resource) {
        Object id = resource.get("id");
        if (id == null || String.valueOf(id).isBlank()) {
            return;
        }
        Object raw = document.get("resources");
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m && nameEquals(m.get("id"), id)) {
                    return;
                }
            }
            ((List<Object>) list).add(new LinkedHashMap<>(resource));
            return;
        }
        List<Object> created = new ArrayList<>();
        created.add(new LinkedHashMap<>(resource));
        document.put("resources", created);
    }

    @SuppressWarnings("unchecked")
    public void ensureDistribution(Map<String, Object> distribution) {
        Object id = distribution.get("id");
        if (id == null || String.valueOf(id).isBlank()) {
            return;
        }
        Object raw = document.get("distributions");
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m && nameEquals(m.get("id"), id)) {
                    return;
                }
            }
            ((List<Object>) list).add(new LinkedHashMap<>(distribution));
            return;
        }
        if (raw instanceof Map<?, ?> map) {
            String key = String.valueOf(id);
            if (!map.containsKey(key)) {
                ((Map<String, Object>) map).put(key, withoutId(distribution));
            }
            return;
        }
        List<Object> created = new ArrayList<>();
        created.add(new LinkedHashMap<>(distribution));
        document.put("distributions", created);
    }

    @SuppressWarnings("unchecked")
    public void ensureCalendar(String calendarId, Map<String, Object> calendar) {
        if (calendarId == null || calendarId.isBlank()) {
            return;
        }
        Object raw = document.get("calendars");
        Map<String, Object> calendars;
        if (raw instanceof Map<?, ?> map) {
            calendars = (Map<String, Object>) map;
        } else {
            calendars = new LinkedHashMap<>();
            document.put("calendars", calendars);
        }
        calendars.putIfAbsent(calendarId, new LinkedHashMap<>(calendar));
    }

    @SuppressWarnings("unchecked")
    public void ensureNetwork(String networkId, Map<String, Object> network) {
        if (networkId == null || networkId.isBlank()) {
            return;
        }
        Object raw = document.get("networks");
        Map<String, Object> networks;
        if (raw instanceof Map<?, ?> map) {
            networks = (Map<String, Object>) map;
        } else {
            networks = new LinkedHashMap<>();
            document.put("networks", networks);
        }
        networks.putIfAbsent(networkId, new LinkedHashMap<>(network));
    }

    private static boolean nameEquals(Object a, Object b) {
        return a != null && b != null && String.valueOf(a).equals(String.valueOf(b));
    }

    private static Map<String, Object> withoutId(Map<String, Object> distribution) {
        Map<String, Object> copy = new LinkedHashMap<>(distribution);
        copy.remove("id");
        return copy;
    }
}
