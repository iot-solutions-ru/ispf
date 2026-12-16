package com.ispf.plugin.sim.stats;

public final class TimeWeightedStat {
    private final String name;
    private double level;
    private long lastTick;
    private long baselineTick;
    private double area;
    private double maxLevel;

    public TimeWeightedStat(String name) {
        this.name = name;
    }

    public void setLevel(long tick, double newLevel) {
        if (tick > lastTick) {
            area += level * (tick - lastTick);
            lastTick = tick;
        }
        level = newLevel;
        maxLevel = Math.max(maxLevel, level);
    }

    public void advanceTo(long tick) {
        if (tick > lastTick) {
            area += level * (tick - lastTick);
            lastTick = tick;
        }
    }

    /**
     * Drop accumulated area at the warmup boundary while keeping the current level.
     */
    public void resetAccumulators(long now) {
        advanceTo(now);
        area = 0;
        lastTick = now;
        baselineTick = now;
        maxLevel = level;
    }

    public double average(long now) {
        advanceTo(now);
        long horizon = Math.max(1L, now - baselineTick);
        return area / horizon;
    }

    public double level() { return level; }
    public double max() { return maxLevel; }
    public String name() { return name; }
}
