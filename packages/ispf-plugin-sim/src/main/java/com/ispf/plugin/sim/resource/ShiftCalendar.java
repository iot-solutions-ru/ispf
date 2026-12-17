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

    /**
     * Next tick at which this calendar is open. Returns {@code now} if already open.
     * Returns {@link Long#MAX_VALUE} when there is no future open window (caller must not poll).
     * With a repeating {@code periodTicks}, scans the current and next period windows.
     */
    public long nextOpenTick(long now) {
        if (isOpen(now)) {
            return now;
        }
        if (windows.isEmpty()) {
            return now; // empty calendar = always open (isOpen already true unless period quirk)
        }
        if (periodTicks <= 0) {
            long best = Long.MAX_VALUE;
            for (Window w : windows) {
                if (w.start >= now && w.start < best) {
                    best = w.start;
                }
            }
            return best; // MAX_VALUE = never opens again
        }
        long tMod = Math.floorMod(now, periodTicks);
        long periodStart = now - tMod;
        long bestAbs = Long.MAX_VALUE;
        for (Window w : windows) {
            if (tMod < w.start) {
                bestAbs = Math.min(bestAbs, periodStart + w.start);
            }
        }
        if (bestAbs != Long.MAX_VALUE) {
            return bestAbs;
        }
        long firstStart = Long.MAX_VALUE;
        for (Window w : windows) {
            firstStart = Math.min(firstStart, w.start);
        }
        return periodStart + periodTicks + firstStart;
    }

    private record Window(long start, long end) {}
}
