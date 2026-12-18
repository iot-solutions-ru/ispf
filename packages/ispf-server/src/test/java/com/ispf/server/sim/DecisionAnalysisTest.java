package com.ispf.server.sim;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static com.ispf.server.sim.DecisionAnalysis.*;
import static org.junit.jupiter.api.Assertions.*;

class DecisionAnalysisTest {
    private final List<Goal> goals = List.of(new Goal("output","MIN",10),new Goal("wait","MAX",5));
    private final Trial good = new Trial(UUID.randomUUID(),1,Map.of("output",10d,"wait",5d));
    private final Trial bad = new Trial(UUID.randomUUID(),2,Map.of("output",11d,"wait",7d));

    private Alternative option(double price) {
        return new Alternative("test",price,0,List.of(good.id(),bad.id()));
    }

    @Test void checksJointThresholdAtEachSeed() {
        var row = evaluate(option(1),List.of(good,bad),goals,100);
        assertEquals(1,row.hits());
        assertFalse(row.feasible());
        assertEquals(10.5,row.means().get("output"),1e-8);
        assertTrue(evaluate(option(1),List.of(good,bad),goals,50).feasible());
        assertTrue(row.lower95()<50 && row.upper95()>50);
    }

    @Test void feasibilityBeforePrice() {
        var mixed = evaluate(option(1),List.of(good,bad),goals,100);
        var full = evaluate(option(2),List.of(good,good),goals,100);
        assertTrue(order(goals.getFirst()).compare(mixed,full)>0);
        assertTrue(order(goals.getFirst()).compare(evaluate(option(1),List.of(good,good),goals,100),full)<0);
    }

    @Test void missingValuesDoNotPass() {
        var incomplete = new Trial(UUID.randomUUID(),1,Map.of("output",20d));
        assertThrows(IllegalArgumentException.class,()->evaluate(option(1),List.of(incomplete),goals,90));
    }
}
