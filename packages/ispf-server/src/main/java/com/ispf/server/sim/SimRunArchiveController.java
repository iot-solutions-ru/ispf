package com.ispf.server.sim;

import com.ispf.server.relational.RelationalDialect;
import com.ispf.server.security.acl.ObjectAccessService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@RestController
public class SimRunArchiveController {
    private final RelationalDialect dialect;
    private final JdbcTemplate db;
    private final SimRunAccessGuard guard;
    private final ObjectAccessService access;
    private final SimModelService models;
    private final SimTwinBindingService bindings;
    private final ObjectMapper json;

    public SimRunArchiveController(JdbcTemplate db, SimRunAccessGuard guard, ObjectAccessService access,
                                   SimModelService models, SimTwinBindingService bindings, ObjectMapper json, RelationalDialect dialect) {
        this.dialect = dialect;
        this.db = db;
        this.guard = guard;
        this.access = access;
        this.models = models;
        this.bindings = bindings;
        this.json = json;
    }

    private String checked(String path, Authentication auth) {
        if (path == null || path.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String canonical = guard.canonicalPath(path, auth);
        guard.requireScope(canonical, auth);
        access.requireRead(canonical, auth);
        return canonical;
    }

    @GetMapping("/api/v1/sim/runs")
    public List<Map<String, Object>> list(@RequestParam String modelPath,
            @RequestParam(defaultValue = "0") int offset, Authentication auth) {
        if (offset < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return db.query("""
                SELECT run_id, master_seed, params_json, created_at, completed_at, status
                FROM sim_runs WHERE model_path = ? AND status IN ('COMPLETED','SUCCEEDED')
                ORDER BY created_at DESC, run_id DESC
                """ + SimSql.page(dialect, 50), SimSql.ROW,  checked(modelPath, auth), offset);
    }

    public record Lookup(String modelPath, Map<String, Double> params, long seed, int offset) {}

    @PostMapping("/api/v1/sim/runs/lookup")
    public Map<String, Object> lookup(@RequestBody Lookup request, Authentication auth) {
        String path = checked(request.modelPath(), auth);
        if (request.offset() < 0 || request.params() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var candidates = db.query("""
                SELECT r.run_id, r.params_json, r.status, j.payload
                FROM sim_runs r JOIN platform_jobs j ON j.job_id = r.job_id
                WHERE r.model_path = ? AND r.master_seed = ?
                  AND r.status IN ('COMPLETED','SUCCEEDED','RUNNING','QUEUED')
                ORDER BY r.created_at DESC, r.run_id DESC
                """ + SimSql.page(dialect, 50), SimSql.ROW,  path, request.seed(), request.offset());
        SimInputs current = null;
        for (var candidate : candidates) {
            if (!standardWindow((String) candidate.get("payload"))) continue;
            var params = json.readTree((String) candidate.get("params_json"));
            if (params.size() != request.params().size() || !request.params().entrySet().stream().allMatch(e ->
                    e.getValue() != null && params.path(e.getKey()).isNumber()
                    && params.path(e.getKey()).asDouble() == e.getValue())) continue;
            if (current == null) current = SimInputs.capture(path, models, bindings, request.params());
            String snapshot = db.queryForObject("""
                    SELECT input_snapshot_json FROM sim_runs WHERE run_id = ? AND model_path = ?
                    """, String.class, UUID.fromString(candidate.get("run_id").toString()), path);
            if (snapshot == null || snapshot.isBlank()) continue;
            SimInputs saved = json.readValue(snapshot, SimInputs.class);
            if (matches(current, saved)) {
                return Map.of("runId", candidate.get("run_id"), "status", candidate.get("status"));
            }
        }
        return Map.of("more", candidates.size() == 50);
    }

    boolean standardWindow(String payload) {
        if (payload == null) return false;
        try {
            var job = json.readTree(payload);
            return job.isObject() && !job.has("horizonMinutes") && !job.has("timeOriginMinutes");
        } catch (tools.jackson.core.JacksonException invalid) {
            return false;
        }
    }

    // Scenario names and presets are editor metadata. The run has its own resolved inputs.
    static boolean matches(SimInputs current, SimInputs saved) {
        if (saved == null || saved.document() == null) return false;
        var a = new LinkedHashMap<>(current.document());
        var b = new LinkedHashMap<>(saved.document());
        a.remove("scenarios");
        b.remove("scenarios");
        return a.equals(b) && Objects.equals(current.modelPath(), saved.modelPath())
                && Objects.equals(current.params(), saved.params())
                && Objects.equals(current.adapterId(), saved.adapterId())
                && Objects.equals(current.units(), saved.units())
                && Objects.equals(current.initState(), saved.initState())
                && Objects.equals(current.bindingWarnings(), saved.bindingWarnings());
    }
}
