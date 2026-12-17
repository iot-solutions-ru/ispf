package com.ispf.plugin.sim.spi;

import com.ispf.plugin.sim.model.SimModelValidator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Rewrites a sim-model document by expanding unknown {@code flow[].block} types through
 * {@link SimBlockProvider}s. Built-in DES types (see {@link SimModelValidator#knownBlockTypes()})
 * are left unchanged. Expansion runs before structural validation / compile.
 */
public final class SimBlockExpansionPass {

    private final List<SimBlockProvider> providers;
    private final Set<String> builtInBlocks;

    public SimBlockExpansionPass() {
        this(SimBlockProviders.load(), SimModelValidator.knownBlockTypes());
    }

    public SimBlockExpansionPass(List<SimBlockProvider> providers) {
        this(providers, SimModelValidator.knownBlockTypes());
    }

    public SimBlockExpansionPass(List<SimBlockProvider> providers, Set<String> builtInBlocks) {
        this.providers = List.copyOf(Objects.requireNonNull(providers, "providers"));
        this.builtInBlocks = Set.copyOf(Objects.requireNonNull(builtInBlocks, "builtInBlocks"));
    }

    /**
     * Deep-ish copy of {@code doc} with unknown blocks expanded. Does not mutate the input.
     * Nested maps/lists under flow and top-level collections that providers mutate are copied
     * so the returned document is independent of the input reference.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> expand(Map<String, Object> doc) {
        Objects.requireNonNull(doc, "doc");
        Map<String, Object> working = deepCopyMap(doc);
        Object flowObj = working.get("flow");
        if (!(flowObj instanceof List<?> flow) || flow.isEmpty()) {
            return working;
        }
        SimBlockCompileContext context = new SimBlockCompileContext(working);
        // Object list so malformed entries stay in place for SimModelValidator (BAD_BLOCK)
        // instead of aborting expand with an exception.
        List<Object> expanded = new ArrayList<>();
        for (Object item : flow) {
            if (!(item instanceof Map<?, ?> raw)) {
                expanded.add(item);
                continue;
            }
            Map<String, Object> block = deepCopyMap((Map<String, Object>) raw);
            String type = String.valueOf(block.getOrDefault("block", ""));
            if (builtInBlocks.contains(type)) {
                expanded.add(block);
            } else {
                SimBlockProvider provider = findProvider(type);
                if (provider == null) {
                    // Leave unknown type for SimModelValidator to reject with UNKNOWN_BLOCK.
                    expanded.add(block);
                } else {
                    SimBlockExpansion result = provider.expand(block, context);
                    for (Map<String, Object> piece : result.blocks()) {
                        expanded.add(deepCopyMap(piece));
                    }
                }
            }
        }
        working.put("flow", expanded);
        return working;
    }

    private SimBlockProvider findProvider(String type) {
        for (SimBlockProvider provider : providers) {
            if (provider.supports(type)) {
                return provider;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepCopyMap(Map<String, Object> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        for (var e : source.entrySet()) {
            copy.put(e.getKey(), deepCopyValue(e.getValue()));
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static Object deepCopyValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (var e : map.entrySet()) {
                copy.put(String.valueOf(e.getKey()), deepCopyValue(e.getValue()));
            }
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(deepCopyValue(item));
            }
            return copy;
        }
        return value;
    }
}
