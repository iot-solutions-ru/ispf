package com.ispf.server.sim;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import tools.jackson.databind.ObjectMapper;

import static com.ispf.server.sim.SimDecisionController.*;
import static org.junit.jupiter.api.Assertions.*;

class DecisionPolicyTest {
    private final DecisionPolicy policy=new DecisionPolicy(null,null,"factory=orders",
            "planner","manager","worker","dispatch","UTC");
    private Event event(String user,String state) {
        return new Event(user,"",new Change(state,0,"","","",Map.of(),null));
    }

    @Test void rolesAreIndependent() {
        var plan=new Plan("",null,List.of(),List.of(event("one","REVIEW"),event("two","SUBMITTED")));
        assertFalse(DecisionPolicy.independent(plan,"ONE"));
        assertFalse(DecisionPolicy.independent(plan,"two"));
        assertTrue(DecisionPolicy.independent(plan,"three"));
        var auth=new UsernamePasswordAuthenticationToken("three","",List.of(new SimpleGrantedAuthority("ROLE_manager")));
        assertTrue(policy.can(auth,"approve"));
        assertFalse(policy.can(auth,"execute"));
        assertFalse(policy.can(auth,"prepare"));
        assertFalse(policy.can(auth,"dispatch"));
    }

    @Test void modelConfigurationCoversLegacyRecords() {
        var legacy=new Spec("factory","demo",List.of(),100,List.of(),null);
        assertEquals("orders",policy.source("factory",legacy));
        assertEquals("",policy.source("other",legacy));
    }

    @Test void observedDelayCannotOverlapDowntime() {
        var json=new ObjectMapper();
        var schedule=json.readTree("""
                {"input":{"horizon":100,"capacities":{"machine":1},"outages":[{"key":"machine","start":50,"end":60,"amount":1}],
                 "tasks":[{"id":0,"duration":40,"uses":[{"offset":0,"duration":40,"key":"machine","amount":1}]}]},
                 "result":{"rows":[{"id":0,"start":0}]}}
                """);
        String stats="""
                {"entities":[{"type":"Order","createdTick":0,"id":2}],"poseTrace":[
                {"entityId":2,"t":5,"action":"seize"},{"entityId":2,"action":"exit","t":50}]}
                """;
        DecisionTrace.validate(schedule,json.readTree(stats),"Order");
        assertThrows(IllegalArgumentException.class,()->DecisionTrace.validate(schedule,json.readTree(stats.replace("50","51")),"Order"));
        assertThrows(IllegalArgumentException.class,()->DecisionTrace.validate(schedule,json.readTree("{}"),"Order"));
    }
}
