package com.ispf.plugin.sim;

import java.util.LinkedHashMap;
import java.util.Map;

/** Simulation entity (process request / agent) with typed attributes. */
public final class Entity {

    private final int id;
    private final String typeId;
    private final long createdTick;
    private final Map<String, Object> attrs = new LinkedHashMap<>();
    private String currentBlockId;
    private boolean disposed;
    private long measureStartTick = -1L;
    private String measureName;

    public Entity(int id, String typeId, long createdTick) {
        this.id = id;
        this.typeId = typeId;
        this.createdTick = createdTick;
    }

    public int id() {
        return id;
    }

    public String typeId() {
        return typeId;
    }

    public long createdTick() {
        return createdTick;
    }

    public Map<String, Object> attrs() {
        return attrs;
    }

    public Object get(String name) {
        return attrs.get(name);
    }

    public void set(String name, Object value) {
        attrs.put(name, value);
    }

    public String currentBlockId() {
        return currentBlockId;
    }

    public void setCurrentBlockId(String currentBlockId) {
        this.currentBlockId = currentBlockId;
    }

    public boolean isDisposed() {
        return disposed;
    }

    public void dispose() {
        disposed = true;
        attrs.clear();
        currentBlockId = null;
    }

    public long measureStartTick() {
        return measureStartTick;
    }

    public void setMeasureStartTick(long measureStartTick) {
        this.measureStartTick = measureStartTick;
    }

    public String measureName() {
        return measureName;
    }

    public void setMeasureName(String measureName) {
        this.measureName = measureName;
    }
}
