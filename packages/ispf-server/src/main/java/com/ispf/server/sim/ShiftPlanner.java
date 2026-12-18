package com.ispf.server.sim;

import com.google.ortools.Loader;
import com.google.ortools.sat.*;
import com.google.ortools.util.Domain;
import java.util.*;

/** Optional non-preemptive tasks, integer time, half-open intervals. */
public final class ShiftPlanner {
    private ShiftPlanner() {}

    public record Window(int start, int end) {}
    public record Outage(String key, int start, int end, int amount) {}
    public record Use(String key, int offset, int duration, int amount) {}
    public record Task(int id, int release, int deadline, int duration, long weight,
                       List<Window> starts, List<Use> uses, List<Integer> after) {}
    public record Input(int horizon, Map<String,Integer> capacities, List<Task> tasks,
                        List<Outage> outages, String goal) {}
    record Choice(IntVar start, IntVar end, BoolVar present) {}
    private static void check(boolean ok) {
        if (!ok) throw new IllegalArgumentException("Invalid scheduling input");
    }

    public static void validate(Input in) {
        check(in!=null && in.horizon>0 && in.horizon<=525600 && in.tasks!=null
                && !in.tasks.isEmpty() && in.tasks.size()<=1000 && in.capacities!=null
                && in.capacities.size()<=500 && in.outages!=null && in.outages.size()<=200
                && ("weight".equals(in.goal) || "count".equals(in.goal)));
        in.capacities.forEach((key,n)->check(!key.isBlank() && key.length()<=100 && n!=null && n>=0 && n<=100000));
        long total=0;
        int complexity=0;
        Set<Integer> ids=new HashSet<>();
        for (Task t:in.tasks) {
            check(t!=null && t.id>=0 && t.release>=0 && t.release<=in.horizon && t.deadline>=0
                    && t.deadline<=in.horizon && t.duration>0 && t.duration<=10000000
                    && t.weight>=0 && t.weight<=1000000000L && t.starts!=null && t.uses!=null && t.after!=null);
            complexity+=t.starts.size()+t.uses.size()+t.after.size();
            check(complexity<=30000);
            int last=-1;
            for (Window w:t.starts) {
                check(w!=null && w.start>=0 && w.start>=last && w.end>w.start && w.end<=in.horizon);
                last=w.start;
            }
            for (Use u:t.uses) check(u!=null && u.key!=null && in.capacities.containsKey(u.key)
                    && u.offset>=0 && u.duration>0 && (long)u.offset+u.duration<=t.duration
                    && u.amount>0 && u.amount<=100000);
            check(ids.containsAll(t.after) && ids.add(t.id));
            total+="weight".equals(in.goal)?t.weight:1;
        }
        check(total>0 && total<=(Long.MAX_VALUE/4)/(1L+in.tasks.size()*in.horizon));
        for (Outage o:in.outages) {
            check(o!=null && o.key!=null && in.capacities.containsKey(o.key) && o.start>=0
                    && o.start<o.end && o.end<=in.horizon && o.amount>0 && o.amount<=in.capacities.get(o.key));
            long used=in.outages.stream().filter(x->x!=null && o.key.equals(x.key)
                    && x.start<=o.start && o.start<x.end).mapToLong(Outage::amount).sum();
            check(used<=in.capacities.get(o.key));
        }
    }

    public static Map<String,Object> solve(Input in) {
        validate(in);
        Loader.loadNativeLibraries();
        var model=new CpModel();
        var pools=new HashMap<String,CumulativeConstraint>();
        in.capacities.forEach((key,n)->pools.put(key,model.addCumulative(n)));
        for (Outage o:in.outages)
            pools.get(o.key).addDemand(model.newFixedInterval(o.start,o.end-o.start,"outage"),o.amount);
        var objective=LinearExpr.newBuilder();
        var choices=new LinkedHashMap<Integer,Choice>();
        var omitted=new ArrayList<Map<String,Object>>();
        long factor=1L+in.tasks.size()*in.horizon;
        for (Task task:in.tasks) {
            var ranges=new ArrayList<long[]>();
            for (Window w:task.starts) {
                int lo=Math.max(w.start,task.release);
                int hi=Math.min(w.end-1,task.deadline-task.duration);
                if (lo>hi) continue;
                // Convert ordered half-open windows to disjoint inclusive CP-SAT intervals.
                if (!ranges.isEmpty() && lo<=ranges.getLast()[1]+1) {
                    var previous=ranges.getLast();
                    previous[1]=Math.max(previous[1],hi);
                } else {
                    ranges.add(new long[]{lo,hi});
                }
            }
            if (ranges.isEmpty() || !choices.keySet().containsAll(task.after)) {
                omitted.add(Map.of("id",task.id,"reason",ranges.isEmpty()?"NO_WINDOW":"DEPENDENCY"));
                continue;
            }
            var start=model.newIntVarFromDomain(Domain.fromIntervals(ranges.toArray(long[][]::new)),"start");
            var ok=model.newBoolVar("include");
            var finish=model.newIntVar(0,in.horizon,"end");
            model.addEquality(finish,LinearExpr.affine(start,1,task.duration)).onlyEnforceIf(ok);
            model.addEquality(finish,0).onlyEnforceIf(ok.not());
            for (Integer id:task.after) {
                var parent=choices.get(id);
                model.addImplication(ok,parent.present);
                model.addGreaterOrEqual(start,parent.end).onlyEnforceIf(ok);
            }
            for (Use u:task.uses) {
                var interval=model.newOptionalFixedSizeIntervalVar(LinearExpr.affine(start,1,u.offset),u.duration,ok,u.key);
                pools.get(u.key).addDemand(interval,u.amount);
            }
            objective.addTerm(ok,factor*("weight".equals(in.goal)?task.weight:1)).addTerm(finish,-1);
            choices.put(task.id,new Choice(start,finish,ok));
        }
        model.maximize(objective);
        var solver=new CpSolver();
        solver.getParameters().setNumSearchWorkers(1).setMaxTimeInSeconds(5);
        var status=solver.solve(model);
        if (status!=CpSolverStatus.OPTIMAL && status!=CpSolverStatus.FEASIBLE)
            throw new IllegalStateException("CP-SAT: "+status);
        var rows=new ArrayList<Map<String,Object>>();
        choices.forEach((id,v)->{
            if (solver.booleanValue(v.present)) rows.add(Map.of("id",id,"start",solver.value(v.start),"end",solver.value(v.end)));
            else omitted.add(Map.of("id",id,"reason","NOT_SELECTED"));
        });
        rows.sort(Comparator.comparingLong(x->((Number)x.get("start")).longValue()));
        return Map.of("rows",rows,"omitted",omitted,"status",status.name());
    }
}
