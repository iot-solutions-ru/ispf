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

    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public SimRunSessionRegistry(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Local controls are process-bound. Report the owner explicitly on other replicas. */
    public Optional<String> owner(UUID id) {
        return jdbc.query("""
                SELECT j.holder_id FROM sim_runs r JOIN platform_jobs j ON j.job_id = r.job_id
                WHERE r.run_id = ? AND r.status = 'RUNNING' AND j.status = 'RUNNING' AND j.holder_id IS NOT NULL
                """, (rs, row) -> rs.getString(1), id).stream().findFirst();
    }

    public void register(UUID runId, RunControl control) {
        if (runId == null || control == null) {
            return;
        }
        active.put(runId, control);
    }

    public void unregister(UUID runId, RunControl control) {
        if (runId != null) {
            active.remove(runId, control);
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
            var holder = runId == null ? Optional.<String>empty() : owner(runId);
            if (holder.isPresent()) {
                // Do not expose holderId (internal worker id) to clients — localControl=false is enough.
                return Map.of("active", false, "running", true, "localControl", false,
                        "runId", runId.toString());
            }
            return Map.of("active", false, "runId", runId != null ? runId.toString() : "");
        }
        Map<String, Object> status = new java.util.LinkedHashMap<>(control.toStatusMap());
        status.put("active", true);
        status.put("runId", runId.toString());
        return status;
    }
}
