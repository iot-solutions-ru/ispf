package com.ispf.plugin.sim.resource;

import java.util.ArrayList;
import java.util.List;

/** Open/closed windows in model ticks (repeating optional period). */
public final class ShiftCalendar {
    private final String id;
    private final List<Window> windows = new ArrayList<>();
    private final long periodTicks;

    public ShiftCalendar(String id, long periodTicks) {
        this.id = id;
        this.periodTicks = Math.max(0, periodTicks);
    }

    public String id() { return id; }

    public ShiftCalendar addWindow(long startInclusive, long endExclusive) {
        windows.add(new Window(startInclusive, endExclusive));
        return this;
    }

    public boolean isOpen(long tick) {
        long t = tick;
        if (periodTicks > 0) {
            t = Math.floorMod(tick, periodTicks);
        }
        for (Window w : windows) {
            if (t >= w.start && t < w.end) {
                return true;
            }
        }
        return windows.isEmpty(); // empty calendar = always open
    }

    private record Window(long start, long end) {}
}
