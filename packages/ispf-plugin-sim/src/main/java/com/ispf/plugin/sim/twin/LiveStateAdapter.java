package com.ispf.plugin.sim.twin;

/**
 * SPI for pulling a live plant snapshot into a {@link LiveStateSnapshot}.
 * <p>
 * Implementations live in integrators / labs — <strong>not</strong> ERP drivers in
 * {@code ispf-server}. Callers map the snapshot with {@link LiveStateMapper} /
 * {@link LiveStateConnector}.
 */
public interface LiveStateAdapter {

    /** Stable id for diagnostics and tests. */
    String id();

    /**
     * Pull the current live state.
     *
     * @return a snapshot document ready for {@link LiveStateSnapshot#fromDocument} consumers
     *         or an already-normalized {@link LiveStateSnapshot}
     */
    LiveStateSnapshot pull();
}
