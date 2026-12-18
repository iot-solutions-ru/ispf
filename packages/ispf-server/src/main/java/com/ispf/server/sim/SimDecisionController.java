package com.ispf.server.sim;

import com.ispf.server.relational.RelationalDialect;
import com.ispf.server.security.acl.ObjectAccessService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

import static com.ispf.server.sim.DecisionAnalysis.*;

@RestController
@RequestMapping("/api/v1/sim/decisions")
public class SimDecisionController {
    private final DecisionPolicy policy;
    private final RelationalDialect dialect;
    private final JdbcTemplate db;
    private final SimRunAccessGuard guard;
    private final ObjectAccessService acl;
    private final SimModelService models;
    private final SimTwinBindingService bindings;
    private final ObjectMapper json;

    public SimDecisionController(JdbcTemplate db, SimRunAccessGuard guard, ObjectAccessService acl,
                                 SimModelService models, SimTwinBindingService bindings, ObjectMapper json, RelationalDialect dialect,DecisionPolicy policy) {
        this.policy=policy;
        this.dialect = dialect;
        this.db=db;
        this.guard=guard;
        this.acl=acl;
        this.models=models;
        this.bindings=bindings;
        this.json=json;
    }

    public record Spec(String modelPath, String name, List<Goal> goals, double threshold,
                       List<Alternative> options, Map<String,Object> settings) {}
    public record Change(String state, int selected, String reason, String owner, String due,
                         Map<String,Double> actual, UUID replayId) {}
    record Event(String user, String at, Change change) {}
    record Plan(String type, Spec spec, List<Row> rows, List<Event> events) {}
    private static final String TYPE = "sim-decision-v1";

    private String checked(String path, Authentication auth, boolean write) {
        require(path!=null && !path.isBlank(), "Missing model");
        String canonical=guard.canonicalPath(path,auth);
        guard.requireScope(canonical,auth);
        if(write) acl.requireWrite(canonical,auth);
        else acl.requireRead(canonical,auth);
        return canonical;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String,String> invalid(IllegalArgumentException e) {
        return Map.of("error",String.valueOf(e.getMessage()));
    }

    @GetMapping
    public List<Map<String,Object>> list(@RequestParam String modelPath, @RequestParam(defaultValue="0") int offset,
                                          Authentication auth) {
        require(offset>=0,"Invalid page");
        return db.query("""
                SELECT experiment_id, name, created_at, updated_at, created_by, status FROM sim_experiments
                WHERE model_path=? AND status IN ('REVIEW','SUBMITTED','ACCEPTED','REJECTED','VERIFIED','RESOLVED')
                ORDER BY updated_at DESC, experiment_id DESC
                """ + SimSql.page(dialect, 30), SimSql.ROW, checked(modelPath,auth,false),offset);
    }

    private Plan read(UUID id, String path) {
        var found=db.queryForList("SELECT plan_json FROM sim_experiments WHERE experiment_id=? AND model_path=?",
                String.class,id,path);
        if(found.isEmpty() || !TYPE.equals(json.readTree(found.getFirst()).path("type").asText()))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return json.readValue(found.getFirst(),Plan.class);
    }

    @GetMapping("/{id}")
    public Object detail(@PathVariable UUID id,@RequestParam String modelPath, Authentication auth) {
        String path=checked(modelPath,auth,false);
        var plan=read(id,path);
        return Map.of("type",plan.type(),"spec",plan.spec(),"rows",plan.rows(),"events",plan.events(),"access",policy.access(path,plan,auth));
    }

    private Map<String,Object> run(String path, UUID id, boolean port) {
        String columns=port ? ",entity_stats_json" : "";
        var rows=db.query("SELECT master_seed,params_json,kpi_json,input_snapshot_json"+columns+
                " FROM sim_runs WHERE model_path=? AND run_id=? AND status IN ('COMPLETED','SUCCEEDED')",SimSql.ROW,path,id);
        require(rows.size()==1,"Run unavailable");
        return rows.getFirst();
    }

    private SimInputs snapshot(Map<String,Object> r) {
        require(r.get("input_snapshot_json")!=null,"Missing snapshot");
        return json.readValue(r.get("input_snapshot_json").toString(),SimInputs.class);
    }

    private Map<String,Double> values(Map<String,Object> r, SimInputs input, List<Goal> goals, boolean port) {
        var result=new LinkedHashMap<String,Double>();
        var kpi=json.readTree(String.valueOf(r.get("kpi_json")));
        for(var goal:goals) {
            var value=kpi.path(goal.key());
            if(value.isNumber()) result.put(goal.key(),value.asDouble());
        }
        if(port) {
            var params=input.params();
            double hours=params.getOrDefault("horizon_h",0d);
            double tonPlan=hours*params.getOrDefault("ssz_t",0d)/24;
            require(hours>0 && tonPlan>0,"Invalid port plan");
            var flow=json.valueToTree(input.document().get("flow"));
            int total=0;
            for(var block:flow) if("ships".equals(block.path("id").asText()))
                for(var arrival:block.path("arrivals")) if(arrival.path("t").asDouble()<hours*60) total++;
            var entities=json.readTree(String.valueOf(r.get("entity_stats_json"))).path("entities");
            require(entities.isArray(),"Missing port data");
            double ships=0,tons=0,trucks=0,wagons=0;
            for(var e:entities) {
                if(!"sink".equals(e.path("disposition").asText())) continue;
                switch(e.path("type").asText()) {
                    case "Ship" -> {ships++;tons+=e.path("tons").asDouble();}
                    case "Truck" -> trucks++;
                    case "Wagon" -> wagons++;
                }
            }
            require(ships<=total,"Invalid arrivals");
            if(total>0) result.put("port.ships",ships*100/total);
            result.put("port.tons",tons);
            result.put("port.plan",tons*100/tonPlan);
            result.put("port.wagons",wagons);
            result.put("port.trucks",trucks);
        }
        result.keySet().removeIf(k->goals.stream().noneMatch(g->g.key().equals(k)));
        return result;
    }

    private void checkCurrent(String path,Map<String,Object> run) {
        var raw=json.readTree(String.valueOf(run.get("params_json")));
        var params=new LinkedHashMap<String,Double>();
        raw.properties().forEach(e->params.put(e.getKey(),e.getValue().asDouble()));
        if(!SimRunArchiveController.matches(SimInputs.capture(path,models,bindings,params),snapshot(run)))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Model or live inputs changed");
    }

    @PostMapping
    public Object create(@RequestBody Spec spec, Authentication auth) {
        String path=checked(spec.modelPath(),auth,true);
        if(!policy.source(path,spec).isBlank()) DecisionPolicy.allow(policy.can(auth,"prepare"));
        if(spec.settings()!=null && spec.settings().get("revisionOf")!=null) {
            var parent=read(UUID.fromString(spec.settings().get("revisionOf").toString()),path);
            require(!parent.events().isEmpty(),"Invalid revision");
        }
        require(spec.name()!=null&&!spec.name().isBlank()&&spec.name().length()<=200,"Invalid title");
        require(spec.goals()!=null&&!spec.goals().isEmpty()&&spec.goals().size()<=16,"Invalid goals");
        var keys=new HashSet<String>();
        for(var g:spec.goals()) require(g!=null&&g.key()!=null&&!g.key().isBlank()&&keys.add(g.key())
                &&("MIN".equals(g.direction())||"MAX".equals(g.direction()))&&Double.isFinite(g.target()),"Invalid goal");
        require(spec.options()!=null&&!spec.options().isEmpty()&&spec.options().size()<=120
                &&json.writeValueAsString(spec).length()<250000,"Invalid comparison size");
        boolean port=keys.stream().anyMatch(k->k.startsWith("port."));
        var rows=new ArrayList<Row>();
        var ids=new HashSet<UUID>();
        Set<Long> reference=null;
        SimInputs first=null;
        for(var option:spec.options()) {
            require(option!=null&&option.name()!=null&&!option.name().isBlank()&&option.name().length()<=400
                    &&option.extra()>=0&&option.cost()>=0&&Double.isFinite(option.cost())
                    &&option.runs()!=null&&!option.runs().isEmpty(),"Invalid alternative");
            var trials=new ArrayList<Trial>();
            var seeds=new HashSet<Long>();
            Map<String,Double> fixed=null;
            for(UUID id:option.runs()) {
                require(id!=null&&ids.add(id)&&ids.size()<=120,"Duplicate run or too many runs");
                var record=run(path,id,port);
                var input=snapshot(record);
                long seed=((Number)record.get("master_seed")).longValue();
                require(seeds.add(seed),"Duplicate seed");
                var parameters=new LinkedHashMap<>(input.params());
                parameters.remove("seed");
                if(fixed==null) fixed=parameters;
                require(fixed.equals(parameters),"Variant parameters differ");
                if(first==null) {
                    checkCurrent(path,record);
                    first=input;
                }
                var a=new LinkedHashMap<>(first.document());
                var b=new LinkedHashMap<>(input.document());
                a.remove("scenarios");
                b.remove("scenarios");
                require(a.equals(b)&&Objects.equals(first.units(),input.units())&&Objects.equals(first.initState(),input.initState())
                        &&Objects.equals(first.adapterId(),input.adapterId())&&path.equals(input.modelPath()),"Incompatible models or live inputs");
                trials.add(new Trial(id,seed,values(record,input,spec.goals(),port)));
            }
            if(reference==null) reference=seeds;
            require(reference.equals(seeds),"Use matching seeds for all variants");
            rows.add(evaluate(option,trials,spec.goals(),spec.threshold()));
        }
        rows.sort(order(spec.goals().getFirst()));
        UUID id=UUID.randomUUID();
        var now=Instant.now();
        var plan=new Plan(TYPE,spec,rows,List.of(new Event(auth.getName(),now.toString(),new Change("REVIEW",-1,"","","",Map.of(),null))));
        db.update("""
                INSERT INTO sim_experiments (experiment_id, model_path, name, status, plan_json, created_at, created_by, updated_at)
                VALUES (?,?,?,?,?,?,?,?)
                """,id,path,spec.name(),"REVIEW",json.writeValueAsString(plan),Timestamp.from(now),auth.getName(),Timestamp.from(now));
        return Map.of("id",id,"plan",plan);
    }

    @GetMapping("/work")
    public Object work(@RequestParam String modelPath, @RequestParam(defaultValue="0") int offset, Authentication auth) {
        String path=checked(modelPath,auth,false);
        require(offset>=0,"Invalid page");
        var rows=db.query("""
                SELECT experiment_id,name,status,created_by,updated_at,plan_json FROM sim_experiments
                WHERE model_path=? AND status IN ('REVIEW','SUBMITTED','REJECTED','ACCEPTED','VERIFIED','RESOLVED')
                ORDER BY updated_at DESC,experiment_id DESC
                """ + SimSql.page(dialect,30),SimSql.ROW,path,offset);
        List<Map<String,Object>> records=new ArrayList<>();
        for(var item:rows) {
            var plan=json.readValue(item.get("plan_json").toString(),Plan.class);
            if(!TYPE.equals(plan.type())) continue;
            var last=plan.events().getLast().change();
            var chosen=plan.rows().get(Math.max(0,last.selected()));
            var out=new LinkedHashMap<String,Object>();
            out.put("id",item.get("experiment_id").toString());
            out.put("title",plan.spec().name());
            out.put("state",last.state());
            out.put("author",plan.events().getFirst().user());
            out.put("updated",plan.events().getLast().at());
            out.put("owner",last.owner());
            out.put("due",last.due());
            out.put("actual",last.actual());
            out.put("reason",last.reason());
            out.put("goals",plan.spec().goals());
            out.put("chosen",chosen.option().name());
            out.put("mean",chosen.means());
            out.put("rate",chosen.rate());
            out.put("lower",chosen.lower95());
            out.put("n",chosen.trials().size());
            out.put("cost",chosen.option().cost());
            out.put("extra",chosen.option().extra());
            out.put("feasible",chosen.feasible());
            out.put("priced",plan.spec().settings()!=null && Boolean.TRUE.equals(plan.spec().settings().get("priced")));
            out.put("corrective","VERIFIED".equals(last.state()) && DecisionPolicy.deviation(plan));
            out.put("parent",plan.spec().settings()==null?null:plan.spec().settings().get("revisionOf"));
            out.put("mine",auth.getName().equalsIgnoreCase(last.owner()));
            out.put("overdue",("ACCEPTED".equals(last.state()) || Boolean.TRUE.equals(out.get("corrective")))
                    && last.due()!=null && !last.due().isBlank() && last.due().compareTo(policy.today().toString())<0);
            records.add(out);
        }
        return Map.of("items",records,"more",rows.size()==30,"username",auth.getName(),"today",policy.today().toString());
    }

    private void assignment(Authentication auth,Change change) {
        require(change.owner()!=null && !change.owner().isBlank() && change.owner().length()<=180
                && policy.validOwner(auth,change.owner()),"Invalid responsible user");
        try {
            require(change.due()!=null && !java.time.LocalDate.parse(change.due()).isBefore(policy.today()),"Invalid due date");
        } catch(java.time.DateTimeException e) { throw new IllegalArgumentException("Invalid due date"); }
    }

    @PostMapping("/{id}/events")
    @org.springframework.transaction.annotation.Transactional
    public Object event(@PathVariable UUID id,@RequestParam String modelPath,@RequestBody Change change,Authentication auth) {
        String path=checked(modelPath,auth,true);
        Plan plan=read(id,path);
        var previous=plan.events().getLast().change();
        boolean review="REVIEW".equals(previous.state());
        boolean pending="SUBMITTED".equals(previous.state());
        boolean submit="SUBMITTED".equals(change.state());
        boolean accept="ACCEPTED".equals(change.state());
        boolean reject="REJECTED".equals(change.state());
        boolean verify="VERIFIED".equals(change.state());
        boolean close="RESOLVED".equals(change.state());
        String source=policy.source(path,plan.spec());
        boolean gated=!source.isBlank();
        if(!(review&&(reject||(gated?submit:accept)) || pending&&(accept||reject)
                || "ACCEPTED".equals(previous.state())&&verify
                || "VERIFIED".equals(previous.state())&&DecisionPolicy.deviation(plan)&&close))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Invalid decision transition");
        require(change.reason()!=null&&!change.reason().isBlank()&&change.reason().length()<=2000,"Reason required");
        if (submit || accept) {
            if (gated) {
                if (submit) DecisionPolicy.allow(policy.can(auth,"prepare"));
                else {
                    DecisionPolicy.allow(policy.can(auth,"approve") && DecisionPolicy.independent(plan,auth.getName()));
                    require(previous.selected()==change.selected() && Objects.equals(previous.replayId(),change.replayId()),"Version mismatch");
                }
            }
            require(change.selected()>=0 && change.selected()<plan.rows().size(),"Invalid selection");
            if(accept && gated) assignment(auth,change);
            if(accept && !gated) {
                require(change.owner()!=null&&!change.owner().isBlank()&&change.owner().length()<=180,"Missing owner");
                try { java.time.LocalDate.parse(Objects.toString(change.due(),"")); }
                catch(java.time.DateTimeException e){throw new IllegalArgumentException("Invalid due date");}
            }
            if (submit) change=new Change("SUBMITTED",change.selected(),change.reason(),"","",Map.of(),change.replayId());
            else change=new Change("ACCEPTED",change.selected(),change.reason(),change.owner(),change.due(),Map.of(),change.replayId());
            var row=plan.rows().get(change.selected());
            require(row.feasible(),"Unmet targets");
            checkCurrent(path,run(path,row.trials().getFirst().id(),false));
            if (gated || change.replayId()!=null) {
                require(change.replayId()!=null,"Replay required");
                var links=db.queryForList("""
                        SELECT e.plan_json FROM sim_runs r JOIN sim_experiments e ON e.experiment_id=r.experiment_id
                        WHERE r.run_id=? AND r.model_path=? AND e.model_path=? AND r.status IN ('COMPLETED','SUCCEEDED')
                        """,String.class,change.replayId(),path,path);
                require(links.size()==1,"Replay not completed");
                var link=json.readTree(links.getFirst());
                require("schedule-replay".equals(link.path("type").asString("")) &&
                        (!gated || source.equals(link.path("source").asString(""))),"Wrong replay source");
                UUID original=UUID.fromString(link.path("original").asString());
                require(row.trials().stream().anyMatch(t->t.id().equals(original)),"Wrong alternative");
                var goals=plan.spec().goals();
                boolean port=goals.stream().anyMatch(g->g.key().startsWith("port."));
                var record=run(path,change.replayId(),port||policy.trace(path));
                var originalInput=snapshot(run(path,original,false));
                var metrics=values(record,originalInput,goals,port);
                for (var goal:goals)
                    require(metrics.containsKey(goal.key()) && goal.met(metrics.get(goal.key())), "Replay missed target");
                if(policy.trace(path)){
                    var schedule=db.queryForObject("""
                            SELECT plan_json FROM sim_experiments WHERE experiment_id=? AND model_path=? AND status='SCHEDULE'
                            """,String.class,UUID.fromString(link.path("scheduleId").asString()),path);
                    String type="";
                    for(var block:json.valueToTree(originalInput.document().get("flow")))
                        if(source.equals(block.path("id").asString(""))) type=block.path("agent").asString("");
                    require(!type.isBlank(),"Missing source");
                    DecisionTrace.validate(json.readTree(schedule),json.readTree(record.get("entity_stats_json").toString()),type);
                }
            }
        } else if(reject) {
            if(gated) DecisionPolicy.allow(pending?policy.can(auth,"approve")||auth.getName().equals(plan.events().getLast().user())
                    :policy.can(auth,"prepare")||policy.can(auth,"approve"));
            change=new Change("REJECTED",pending?previous.selected():-1,change.reason(),plan.events().getFirst().user(),"",Map.of(),previous.replayId());
        } else if(verify) {
            if(gated) DecisionPolicy.allow(policy.can(auth,"dispatch") ||
                    policy.can(auth,"execute") && auth.getName().equalsIgnoreCase(previous.owner()));
            require(change.selected()==previous.selected() && change.actual()!=null && change.actual().size()==plan.spec().goals().size(),"Invalid follow-up");
            boolean gap=false;
            for(var g:plan.spec().goals()) {
                Double x=change.actual().get(g.key());
                require(x!=null&&Double.isFinite(x)&&(!g.key().startsWith("port.")||x>=0)
                        &&(!"port.ships".equals(g.key())||x<=100),"Invalid actual KPI");
                gap|=!g.met(x);
            }
            if(gated && gap) assignment(auth,change);
            change=new Change("VERIFIED",previous.selected(),change.reason(),
                    gated&&gap?change.owner():previous.owner(),gated&&gap?change.due():previous.due(),change.actual(),previous.replayId());
        } else {
            DecisionPolicy.allow(policy.can(auth,"dispatch") || policy.can(auth,"approve"));
            change=new Change("RESOLVED",previous.selected(),change.reason(),previous.owner(),previous.due(),previous.actual(),previous.replayId());
        }
        var events=new ArrayList<>(plan.events());
        events.add(new Event(auth.getName(),Instant.now().toString(),change));
        Plan updated=new Plan(TYPE,plan.spec(),plan.rows(),events);
        int n=db.update("UPDATE sim_experiments SET status=?,plan_json=?,updated_at=? WHERE experiment_id=? AND model_path=? AND status=?",
                change.state(),json.writeValueAsString(updated),Timestamp.from(Instant.now()),id,path,previous.state());
        if(n!=1) throw new ResponseStatusException(HttpStatus.CONFLICT);
        return updated;
    }
}
