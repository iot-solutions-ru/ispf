package com.ispf.server.sim;

import com.ispf.server.security.acl.ObjectAccessService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

@RestController
@RequestMapping("/api/v1/sim/schedules")
public class SimReplayController {
    private final SimRunAccessGuard guard;
    private final ObjectAccessService acl;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final SimExperimentService service;

    public SimReplayController(SimRunAccessGuard guard, ObjectAccessService acl, JdbcTemplate db,
                               ObjectMapper json, SimExperimentService service) {
        this.guard = guard;
        this.acl = acl;
        this.db = db;
        this.json = json;
        this.service = service;
    }

    private String checked(String path, Authentication auth, boolean write) {
        String canonical = guard.canonicalPath(path, auth);
        guard.requireScope(canonical, auth);
        acl.requireRead(canonical, auth);
        if (write) acl.requireWrite(canonical, auth);
        return canonical;
    }

    private static void require(boolean valid) {
        if (!valid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Incompatible schedule or source");
    }

    // Task IDs are zero-based indices in the historical source. Only release times may change.
    static void applyStarts(JsonNode document, String source, JsonNode schedule) {
        var rows = schedule.path("result").path("rows");
        require(rows.isArray() && !rows.isEmpty());
        for (var block : document.path("flow")) {
            if (!source.equals(block.path("id").asString(""))) continue;
            var original = block.path("arrivals");
            require("Source".equals(block.path("block").asString("")) && original.isArray());
            var selected = new ArrayList<JsonNode>();
            var seen = new HashSet<Integer>();
            for (var row : rows) {
                int index = row.path("id").asInt(-1);
                int start = row.path("start").asInt(-1);
                require(index >= 0 && index < original.size() && seen.add(index));
                var entry = original.get(index);
                require(entry.isObject() && entry.path("t").isNumber() && start >= entry.path("t").asDouble());
                ((tools.jackson.databind.node.ObjectNode) entry).put("t", start);
                selected.add(entry);
            }
            selected.sort(Comparator.comparingInt(x -> x.path("t").asInt()));
            var arrivals = (tools.jackson.databind.node.ArrayNode) original;
            arrivals.removeAll();
            selected.forEach(arrivals::add);
            return;
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Source unavailable");
    }

    private List<Map<String,Object>> previous(String path, UUID id, String source) {
        var result = new ArrayList<Map<String,Object>>();
        for (var row : db.queryForList("""
                SELECT r.run_id, r.status, e.plan_json FROM sim_runs r
                JOIN sim_experiments e ON r.experiment_id=e.experiment_id
                WHERE e.model_path=? AND r.model_path=? AND e.name=? ORDER BY r.created_at DESC
                """, path, path, "replay-" + id)) {
            var meta = json.readTree(row.get("plan_json").toString());
            if (source.equals(meta.path("source").asString("")) && id.toString().equals(meta.path("scheduleId").asString("")))
                result.add(Map.of("runId", row.get("run_id").toString(), "status", row.get("status"),
                        "original", meta.path("original").asString()));
        }
        return result;
    }

    @GetMapping("/{scheduleId}/replay")
    public Object read(@PathVariable UUID scheduleId, @RequestParam String modelPath,
                       @RequestParam String source, Authentication auth) {
        return previous(checked(modelPath, auth, false), scheduleId, source);
    }

    @GetMapping("/replays/{replayId}")
    public Object evidence(@PathVariable UUID replayId, @RequestParam String modelPath, Authentication auth) {
        String path = checked(modelPath, auth, false);
        var saved = db.queryForList("""
                SELECT e.plan_json FROM sim_runs r JOIN sim_experiments e ON r.experiment_id=e.experiment_id
                WHERE r.run_id=? AND e.model_path=? AND r.model_path=? AND r.status IN ('COMPLETED','SUCCEEDED')
                """, String.class, replayId, path, path);
        if (saved.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var meta = json.readTree(saved.getFirst());
        require("schedule-replay".equals(meta.path("type").asString("")));
        var id = UUID.fromString(meta.path("scheduleId").asString());
        var record = db.queryForList("""
                SELECT plan_json FROM sim_experiments WHERE experiment_id=? AND model_path=? AND status='SCHEDULE'
                """, String.class, id, path);
        if (record.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return Map.of("link",meta,"schedule",json.readTree(record.getFirst()));
    }

    @Transactional
    @PostMapping("/{scheduleId}/replay")
    public Object submit(@PathVariable UUID scheduleId, @RequestParam String modelPath,
                         @RequestParam String source, Authentication auth) {
        String path = checked(modelPath, auth, true);
        var saved = db.queryForList("""
                SELECT plan_json FROM sim_experiments WHERE experiment_id=? AND model_path=?
                AND status='SCHEDULE' FOR UPDATE
                """, String.class, scheduleId, path);
        if (saved.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var schedule = json.readTree(saved.getFirst());
        require("sim_schedule".equals(schedule.path("type").asString("")));
        var original = UUID.fromString(schedule.path("runId").asString());
        var earlier = previous(path, scheduleId, source);
        for (var item : earlier)
            if (!Set.of("FAILED","CANCELLED","TIMED_OUT").contains(item.get("status"))) return item;
        var runs = db.queryForList("""
                SELECT input_snapshot_json, master_seed FROM sim_runs WHERE run_id=? AND model_path=?
                AND status IN ('COMPLETED','SUCCEEDED')
                """, original, path);
        require(runs.size() == 1);
        var snapshot = json.readTree(runs.getFirst().get("input_snapshot_json").toString());
        require(path.equals(snapshot.path("modelPath").asString()));
        applyStarts(snapshot.path("document"), source, schedule);
        ((tools.jackson.databind.node.ObjectNode) snapshot.path("document")).remove("writeBack");
        var input = json.treeToValue(snapshot, SimInputs.class);
        long seed = ((Number)runs.getFirst().get("master_seed")).longValue();
        // Queue and pin the immutable derived snapshot before the job becomes visible at commit.
        var queued = service.createAndQueueRun(path, input.params(), seed, auth.getName(), true);
        UUID id = UUID.fromString(queued.get("runId").toString());
        UUID experiment = UUID.fromString(queued.get("experimentId").toString());
        require(db.update("UPDATE sim_runs SET input_snapshot_json=? WHERE run_id=? AND model_path=?",
                json.writeValueAsString(input), id, path)==1);
        var meta = Map.of("type","schedule-replay","scheduleId",scheduleId,"original",original,"source",source);
        require(db.update("UPDATE sim_experiments SET name=?,plan_json=? WHERE experiment_id=? AND model_path=?",
                "replay-"+scheduleId,json.writeValueAsString(meta),experiment,path)==1);
        return Map.of("runId",id,"status","QUEUED","original",original);
    }
}
