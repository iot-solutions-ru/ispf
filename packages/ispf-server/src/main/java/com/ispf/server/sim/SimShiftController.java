package com.ispf.server.sim;

import com.ispf.server.platform.PlatformJobService;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.spi.PlatformJobExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.*;
import static com.ispf.server.sim.ShiftPlanner.*;

@RestController
@RequestMapping("/api/v1/sim/schedules")
public class SimShiftController implements PlatformJobExecutor {
    private static final String TYPE = "sim_schedule";
    private final PlatformJobService jobs;
    private final SimRunAccessGuard guard;
    private final ObjectAccessService acl;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public SimShiftController(PlatformJobService jobs, SimRunAccessGuard guard, ObjectAccessService acl,
                              JdbcTemplate db, ObjectMapper json) {
        this.jobs=jobs;
        this.guard=guard;
        this.acl=acl;
        this.db=db;
        this.json=json;
    }

    public record Request(String modelPath, UUID runId, Input input) {}
    private String checked(String path, Authentication auth, boolean write) {
        String canonical=guard.canonicalPath(path,auth);
        guard.requireScope(canonical,auth);
        acl.requireRead(canonical,auth);
        if (write) acl.requireWrite(canonical,auth);
        return canonical;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String,String> invalid(IllegalArgumentException e) {
        return Map.of("error","Invalid scheduling input");
    }

    @org.springframework.transaction.annotation.Transactional
    @PostMapping
    public Object submit(@RequestBody Request req, Authentication auth) {
        String path=checked(req.modelPath,auth,true);
        Integer matches=db.queryForObject("""
                SELECT COUNT(*) FROM sim_runs WHERE run_id=? AND model_path=?
                AND status IN ('COMPLETED','SUCCEEDED')
                """,Integer.class,req.runId,path);
        if (!Integer.valueOf(1).equals(matches)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var input=req.input;
        validate(input);
        UUID id=jobs.submit(TYPE,Map.of("modelPath",path,"runId",req.runId.toString()),auth.getName());
        var now=java.sql.Timestamp.from(java.time.Instant.now());
        var payload=Map.of("type",TYPE,"modelPath",path,"runId",req.runId.toString(),"input",input);
        db.update("""
                INSERT INTO sim_experiments
                (experiment_id, model_path, name, status, plan_json, created_at, created_by, updated_at)
                VALUES (?,?,?,?,?,?,?,?)
                """,id,path,"schedule-"+req.runId,"SCHEDULE",json.writeValueAsString(payload),now,auth.getName(),now);
        return Map.of("jobId",id);
    }

    @GetMapping
    public Object list(@RequestParam String modelPath,@RequestParam UUID runId,Authentication auth) {
        String path=checked(modelPath,auth,false);
        var rows=db.queryForList("""
                SELECT e.experiment_id AS job_id, j.status, e.created_at, e.plan_json AS payload
                FROM sim_experiments e LEFT JOIN platform_jobs j ON j.job_id=e.experiment_id
                WHERE e.model_path=? AND e.name=? AND e.status='SCHEDULE'
                ORDER BY e.created_at DESC LIMIT 10
                """,path,"schedule-"+runId);
        List<Map<String,Object>> result=new ArrayList<>();
        for (var row:rows) {
            var payload=json.readTree(row.get("payload").toString());
            if (!path.equals(payload.path("modelPath").asString()) ||
                    !runId.toString().equals(payload.path("runId").asString())) continue;
            var input=payload.path("input");
            var item=new LinkedHashMap<String,Object>();
            item.put("jobId",row.get("job_id").toString());
            item.put("created",row.get("created_at").toString());
            item.put("state",payload.has("result")?"COMPLETED":row.get("status"));
            item.put("input",input);
            if (payload.has("result")) item.put("result",payload.get("result"));
            result.add(item);
        }
        return result;
    }

    @Override public boolean supports(String jobType) {return TYPE.equals(jobType);}
    @Override public Map<String,Object> execute(JobRequest job) {
        String path=String.valueOf(job.payload().get("modelPath"));
        String name="schedule-"+job.payload().get("runId");
        String raw=db.queryForObject("""
                SELECT plan_json FROM sim_experiments
                WHERE experiment_id=? AND model_path=? AND name=? AND status='SCHEDULE'
                """,String.class,job.jobId(),path,name);
        var plan=json.readTree(raw);
        if (!TYPE.equals(plan.path("type").asString())) throw new IllegalStateException("Invalid task");
        if (!plan.has("result")) {
            var input=json.convertValue(plan.path("input"),Input.class);
            var result=ShiftPlanner.solve(input);
            var updated=Map.of("type",TYPE,"modelPath",path,"runId",job.payload().get("runId"),
                    "input",input,"result",result);
            String body=json.writeValueAsString(updated);
            int saved=jobs.writeOwned(job.jobId(),()->db.update("""
                    UPDATE sim_experiments SET plan_json=?,updated_at=?
                    WHERE experiment_id=? AND model_path=? AND name=? AND status='SCHEDULE'
                    """,body,java.sql.Timestamp.from(java.time.Instant.now()),job.jobId(),path,name));
            if (saved!=1) throw new IllegalStateException("Schedule unavailable");
        }
        return Map.of("scheduleId",job.jobId().toString());
    }
}
