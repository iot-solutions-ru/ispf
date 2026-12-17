package com.ispf.plugin.sim.resource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Assigns named {@link ResourceUnit}s when a pool is seized. Pools without a catalog are ignored
 * and keep anonymous capacity semantics. The active set is the first {@code capacity} units
 * (scenario overrides shrink or grow the set up to the catalog size).
 */
public final class UnitRoster {

    private final Map<String, List<Slot>> byPool;
    private final Map<String, ShiftCalendar> calendars;
    private final Map<String, String> poolCalendars;
    private final double ticksPerMinute;
    private final List<Slot> busy = new ArrayList<>();
    private long baselineTick;
    private long clock;

    public UnitRoster(
            Map<String, List<ResourceUnit>> catalogs,
            Map<String, Integer> activeCounts,
            Map<String, ShiftCalendar> calendars,
            Map<String, String> poolCalendars,
            double ticksPerMinute
    ) {
        this.calendars = calendars == null ? Map.of() : calendars;
        this.poolCalendars = poolCalendars == null ? Map.of() : poolCalendars;
        this.ticksPerMinute = ticksPerMinute <= 0 ? 1 : ticksPerMinute;
        Map<String, List<Slot>> built = new LinkedHashMap<>();
        if (catalogs != null) {
            for (var e : catalogs.entrySet()) {
                List<ResourceUnit> catalog = e.getValue();
                if (catalog == null || catalog.isEmpty()) {
                    continue;
                }
                int active = activeCounts != null && activeCounts.get(e.getKey()) != null
                        ? activeCounts.get(e.getKey())
                        : catalog.size();
                active = Math.max(0, Math.min(active, catalog.size()));
                List<Slot> slots = new ArrayList<>(catalog.size());
                for (int i = 0; i < catalog.size(); i++) {
                    slots.add(new Slot(catalog.get(i), i < active));
                }
                built.put(e.getKey(), slots);
            }
        }
        this.byPool = built;
    }

    public static UnitRoster empty() {
        return new UnitRoster(Map.of(), Map.of(), Map.of(), Map.of(), 1);
    }

    public boolean hasUnits(String poolId) {
        return byPool.containsKey(poolId);
    }

    public void alignClock(long tick) {
        clock = tick;
        baselineTick = tick;
        for (List<Slot> slots : byPool.values()) {
            for (Slot slot : slots) {
                slot.lastTick = tick;
            }
        }
    }

    /** Adds busy time only for units that are actually held. Idle catalog rows are not scanned. */
    public void advance(long now) {
        if (now <= clock) {
            return;
        }
        long delta = now - clock;
        clock = now;
        for (int i = 0; i < busy.size(); i++) {
            Slot slot = busy.get(i);
            slot.busyTicks += delta;
            slot.lastTick = now;
        }
    }

    public boolean canAssign(String poolId, int count, long now) {
        if (!hasUnits(poolId) || count <= 0) {
            return true;
        }
        return freeEligible(poolId, now) >= count;
    }

    /**
     * Marks {@code count} free units busy for {@code entityId}. Rolls back if fewer are free.
     */
    public List<ResourceUnit> assign(String poolId, int entityId, int count, long now) {
        if (!hasUnits(poolId) || count <= 0) {
            return List.of();
        }
        advance(now);
        String shift = activeShift(poolId, now);
        List<Slot> slots = byPool.get(poolId);
        List<Slot> taken = new ArrayList<>();
        for (Slot slot : slots) {
            if (taken.size() >= count) {
                break;
            }
            if (slot.assignable && !slot.busy && eligible(slot, shift)) {
                slot.busy = true;
                slot.entityId = entityId;
                slot.lastTick = now;
                busy.add(slot);
                taken.add(slot);
            }
        }
        if (taken.size() < count) {
            for (Slot slot : taken) {
                slot.busy = false;
                slot.entityId = -1;
                busy.remove(slot);
            }
            return List.of();
        }
        List<ResourceUnit> units = new ArrayList<>(taken.size());
        for (Slot slot : taken) {
            units.add(slot.unit);
        }
        return List.copyOf(units);
    }

    public void release(String poolId, int entityId, long now) {
        release(poolId, entityId, Integer.MAX_VALUE, true, now);
    }

    /**
     * Frees up to {@code count} units this entity holds. {@code newest} frees the most recently
     * assigned slots (a move that ends while an earlier seize of the same pool is still held).
     */
    public void release(String poolId, int entityId, int count, boolean newest, long now) {
        List<Slot> slots = byPool.get(poolId);
        if (slots == null || count <= 0) {
            return;
        }
        advance(now);
        int left = count;
        if (newest) {
            for (int i = slots.size() - 1; i >= 0 && left > 0; i--) {
                left -= freeIfHeld(slots.get(i), entityId);
            }
        } else {
            for (Slot slot : slots) {
                if (left <= 0) {
                    break;
                }
                left -= freeIfHeld(slot, entityId);
            }
        }
    }

    public String firstHeldId(int entityId) {
        for (List<Slot> slots : byPool.values()) {
            for (Slot slot : slots) {
                if (slot.busy && slot.entityId == entityId) {
                    return slot.unit.id();
                }
            }
        }
        return null;
    }

    public String heldIds(int entityId) {
        StringBuilder ids = new StringBuilder();
        for (List<Slot> slots : byPool.values()) {
            for (Slot slot : slots) {
                if (slot.busy && slot.entityId == entityId) {
                    if (!ids.isEmpty()) {
                        ids.append(',');
                    }
                    ids.append(slot.unit.id());
                }
            }
        }
        return ids.toString();
    }

    public String heldCrews(int entityId) {
        StringBuilder crews = new StringBuilder();
        for (List<Slot> slots : byPool.values()) {
            for (Slot slot : slots) {
                if (slot.busy && slot.entityId == entityId && !slot.unit.crew().isBlank()) {
                    if (!crews.isEmpty()) {
                        crews.append(',');
                    }
                    crews.append(slot.unit.crew());
                }
            }
        }
        return crews.toString();
    }

    public void resetBusyBaseline(long now) {
        advance(now);
        // Every slot, not only those still busy. A unit released during warmup must not keep
        // those ticks: snapshot divides them by the time since this reset.
        for (List<Slot> slots : byPool.values()) {
            for (Slot slot : slots) {
                slot.busyTicks = 0;
                slot.lastTick = now;
            }
        }
        baselineTick = now;
    }

    private int freeIfHeld(Slot slot, int entityId) {
        if (!slot.busy || slot.entityId != entityId) {
            return 0;
        }
        slot.busy = false;
        slot.entityId = -1;
        busy.remove(slot);
        return 1;
    }

    /** Attachment capacity of a unit this entity currently holds on {@code poolId}, else 0. */
    public int attachmentCapacity(String poolId, int entityId) {
        List<Slot> slots = byPool.get(poolId);
        if (slots == null) {
            return 0;
        }
        int best = 0;
        for (Slot slot : slots) {
            if (slot.busy && slot.entityId == entityId) {
                best = Math.max(best, slot.unit.attachmentCapacity());
            }
        }
        return best;
    }

    public List<Map<String, Object>> snapshot(long now) {
        advance(now);
        long span = Math.max(1L, now - baselineTick);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var e : byPool.entrySet()) {
            for (Slot slot : e.getValue()) {
                Map<String, Object> row = new LinkedHashMap<>();
                ResourceUnit unit = slot.unit;
                row.put("pool", e.getKey());
                row.put("id", unit.id());
                row.put("model", unit.model());
                row.put("type", unit.type());
                row.put("x", unit.x());
                row.put("y", unit.y());
                row.put("node", unit.node());
                row.put("shift", unit.shift());
                row.put("crew", unit.crew());
                row.put("attachmentCapacity", unit.attachmentCapacity());
                row.put("attachments", unit.attachments());
                row.put("assignable", slot.assignable);
                row.put("busy", slot.busy);
                row.put("entityId", slot.busy ? slot.entityId : null);
                row.put("busyTicks", slot.busyTicks);
                double util = slot.busyTicks / (double) span;
                row.put("utilisation", util);
                row.put("motorHours", slot.busyTicks / ticksPerMinute / 60.0);
                rows.add(row);
            }
        }
        return List.copyOf(rows);
    }

    private int freeEligible(String poolId, long now) {
        String shift = activeShift(poolId, now);
        int free = 0;
        for (Slot slot : byPool.get(poolId)) {
            if (slot.assignable && !slot.busy && eligible(slot, shift)) {
                free++;
            }
        }
        return free;
    }

    private String activeShift(String poolId, long now) {
        String calId = poolCalendars.get(poolId);
        if (calId == null) {
            return null;
        }
        ShiftCalendar cal = calendars.get(calId);
        return cal == null ? null : cal.shiftAt(now);
    }

    private static boolean eligible(Slot slot, String activeShift) {
        String shift = slot.unit.shift();
        if (shift == null || shift.isBlank()) {
            return true;
        }
        return shift.equals(activeShift);
    }

    private static final class Slot {
        final ResourceUnit unit;
        final boolean assignable;
        boolean busy;
        int entityId = -1;
        long busyTicks;
        long lastTick;

        Slot(ResourceUnit unit, boolean assignable) {
            this.unit = unit;
            this.assignable = assignable;
        }
    }
}
