package com.ispf.server.sim;

import tools.jackson.databind.JsonNode;
import java.util.*;
import static com.ispf.server.sim.DecisionAnalysis.require;

/** Optional check for models where positive-offset resource groups are acquired in order.
 * Capacity remains reserved until the observed release, or the end of the run if absent.
 */
final class DecisionTrace {
    private DecisionTrace() {}

    static void validate(JsonNode schedule, JsonNode stats, String type) {
        require(!stats.path("poseTraceTruncated").asBoolean(false) && stats.path("poseTrace").isArray(),"Missing full trace");
        var input=schedule.path("input");
        Map<Integer,JsonNode> tasks=new HashMap<>();
        for(var t:input.path("tasks")) tasks.put(t.path("id").asInt(),t);
        Map<Integer,List<JsonNode>> entities=new HashMap<>();
        for(var e:stats.path("entities")) if(type.equals(e.path("type").asString("")))
            entities.computeIfAbsent(e.path("createdTick").asInt(),k->new ArrayList<>()).add(e);
        Map<Integer,List<JsonNode>> events=new HashMap<>();
        for(var e:stats.path("poseTrace")) events.computeIfAbsent(e.path("entityId").asInt(),k->new ArrayList<>()).add(e);
        Map<String,TreeMap<Integer,Integer>> pools=new HashMap<>();
        for(var o:input.path("outages"))
            reserve(pools,o.path("key").asString(),o.path("start").asInt(),o.path("end").asInt(),o.path("amount").asInt());
        for(var row:schedule.path("result").path("rows")){
            var task=tasks.get(row.path("id").asInt());
            var group=entities.get(row.path("start").asInt());
            require(task!=null && group!=null && !group.isEmpty(),"Unmatched simulation task");
            var entity=group.removeFirst();
            var trace=events.getOrDefault(entity.path("id").asInt(),List.of());
            var grabs=new ArrayList<Integer>();
            int release=input.path("horizon").asInt();
            for(var e:trace) {
                int tick=e.path("t").asInt();
                if("seize".equals(e.path("action").asString(""))) grabs.add(tick);
                else if(!grabs.isEmpty() && e.path("unitIds").asString("").isBlank()) {
                    release=tick;
                    break;
                }
            }
            var offsets=new TreeSet<Integer>();
            for(var use:task.path("uses")) offsets.add(use.path("offset").asInt());
            var phases=new ArrayList<>(offsets);
            require(grabs.size()==phases.size(),"Missing acquisition in trace");
            for(var use:task.path("uses")){
                int offset=use.path("offset").asInt();
                int start=grabs.get(phases.indexOf(offset));
                int end=offset+use.path("duration").asInt()==task.path("duration").asInt()
                        ? release : start+use.path("duration").asInt();
                require(start<end && end<=input.path("horizon").asInt(),"Invalid observed interval");
                reserve(pools,use.path("key").asString(),start,end,use.path("amount").asInt());
            }
        }
        pools.forEach((key,changes)->{
            int n=0;
            for(var entry:changes.entrySet()){
                n+=entry.getValue();
                require(n<=input.path("capacities").path(key).asInt(-1),"Capacity exceeded: "+key+" @ "+entry.getKey());
            }
        });
    }

    private static void reserve(Map<String,TreeMap<Integer,Integer>> events,String key,int from,int to,int count){
        var times=events.computeIfAbsent(key,k->new TreeMap<>());
        times.merge(from,count,Integer::sum);
        times.merge(to,-count,Integer::sum);
    }
}
