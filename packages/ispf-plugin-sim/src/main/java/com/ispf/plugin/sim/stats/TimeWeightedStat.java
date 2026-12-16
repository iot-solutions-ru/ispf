package com.ispf.plugin.sim.stats;

public final class TimeWeightedStat {
    private final String name;
    private double level;
    private long lastTick;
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

    public double average(long now) {
        advanceTo(now);
        return now <= 0 ? 0 : area / now;
    }

    public double level() { return level; }
    public double max() { return maxLevel; }
    public String name() { return name; }
}
