package com.ispf.plugin.sim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Creates and disposes entities; tracks per-type counts. */
public final class EntityManager {

    private final List<Entity> byId = new ArrayList<>();
    private final Map<String, Integer> createdByType = new HashMap<>();
    private final Map<String, Integer> disposedByType = new HashMap<>();
    private final Map<String, Integer> liveByType = new HashMap<>();
    private int nextId = 1;

    public EntityManager() {
        byId.add(null); // id 0 unused
    }

    public Entity create(String typeId, long now) {
        int id = nextId++;
        Entity e = new Entity(id, typeId, now);
        while (byId.size() <= id) {
            byId.add(null);
        }
        byId.set(id, e);
        createdByType.merge(typeId, 1, Integer::sum);
        liveByType.merge(typeId, 1, Integer::sum);
        return e;
    }

    public Entity get(int id) {
        if (id <= 0 || id >= byId.size()) {
            return null;
        }
        return byId.get(id);
    }

    public void dispose(Entity entity) {
        if (entity == null || entity.isDisposed()) {
            return;
        }
        entity.dispose();
        disposedByType.merge(entity.typeId(), 1, Integer::sum);
        liveByType.merge(entity.typeId(), -1, Integer::sum);
        byId.set(entity.id(), null);
    }

    public int liveCount() {
        int n = 0;
        for (Integer v : liveByType.values()) {
            n += v;
        }
        return n;
    }

    /** Snapshot of currently live entities (for horizon passport flush). */
    public List<Entity> liveSnapshot() {
        List<Entity> out = new ArrayList<>();
        for (Entity e : byId) {
            if (e != null && !e.isDisposed()) {
                out.add(e);
            }
        }
        return out;
    }

    public Map<String, Integer> createdByType() {
        return Map.copyOf(createdByType);
    }

    public Map<String, Integer> disposedByType() {
        return Map.copyOf(disposedByType);
    }

    public Map<String, Integer> liveByType() {
        return Map.copyOf(liveByType);
    }
}
