package com.ispf.server.sim;

import com.ispf.plugin.sim.engine.RunControl;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory registry of active sim runs that expose {@link RunControl}
 * (pause / resume / speed / inspect) while the DES job is executing.
 */
@Component
public class SimRunSessionRegistry {

    private final ConcurrentHashMap<UUID, RunControl> active = new ConcurrentHashMap<>();

    public void register(UUID runId, RunControl control) {
        if (runId == null || control == null) {
            return;
        }
        active.put(runId, control);
    }

    public void unregister(UUID runId) {
        if (runId != null) {
            active.remove(runId);
        }
    }

    public Optional<RunControl> get(UUID runId) {
        return Optional.ofNullable(active.get(runId));
    }

    public boolean isActive(UUID runId) {
        return runId != null && active.containsKey(runId);
    }

    public Map<String, Object> statusOrInactive(UUID runId) {
        RunControl control = active.get(runId);
        if (control == null) {
            return Map.of("active", false, "runId", runId != null ? runId.toString() : "");
        }
        Map<String, Object> status = new java.util.LinkedHashMap<>(control.toStatusMap());
        status.put("active", true);
        status.put("runId", runId.toString());
        return status;
    }
}
