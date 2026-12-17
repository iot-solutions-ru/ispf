package com.ispf.plugin.sim.spi;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Result of expanding one unknown flow block into one or more built-in DES blocks.
 * Document-level merges (resources, networks, …) are applied through
 * {@link SimBlockCompileContext} during {@link SimBlockProvider#expand}.
 */
public record SimBlockExpansion(List<Map<String, Object>> blocks) {

    public SimBlockExpansion {
        Objects.requireNonNull(blocks, "blocks");
        if (blocks.isEmpty()) {
            throw new IllegalArgumentException("expansion must produce at least one block");
        }
        blocks = List.copyOf(blocks);
    }

    public static SimBlockExpansion of(List<Map<String, Object>> blocks) {
        return new SimBlockExpansion(blocks);
    }
}
