package com.ispf.plugin.sim.spi;

import java.util.Map;
import java.util.Set;

/**
 * Service Provider Interface for expanding declarative flow blocks that are not
 * built-in DES types into one or more known blocks (and optional document merges).
 * <p>
 * Providers are discovered via {@link java.util.ServiceLoader} using:
 * {@code META-INF/services/com.ispf.plugin.sim.spi.SimBlockProvider}.
 * Implementations need a public no-arg constructor.
 * </p>
 * <p>
 * The compiler runs a <strong>single-level</strong> expansion pass before validation:
 * unknown {@code flow[].block} values are offered to every loaded provider; the first that
 * {@link #supports(String) supports} the type expands it. Built-in types are never
 * offered to providers. Blocks emitted by an expansion are not re-offered in the same
 * pass — providers must expand directly to built-in DES types (or leave unknowns for
 * {@code UNKNOWN_BLOCK}).
 * </p>
 */
public interface SimBlockProvider {

    /** Stable id for diagnostics and tests. */
    String id();

    /** Exact {@code flow[].block} type names this provider can expand. */
    Set<String> supportedBlockTypes();

    default boolean supports(String blockType) {
        return blockType != null && supportedBlockTypes().contains(blockType);
    }

    /**
     * Expand one unknown block into built-in DES blocks (and optional merges).
     *
     * @param block   original flow element (keep its {@code id} as the expansion anchor / prefix)
     * @param context mutable compile context for merging shared document fragments
     */
    SimBlockExpansion expand(Map<String, Object> block, SimBlockCompileContext context);
}
