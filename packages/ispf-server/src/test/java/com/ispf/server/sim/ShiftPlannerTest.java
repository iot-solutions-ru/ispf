package com.ispf.server.sim;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.ispf.server.sim.ShiftPlanner.*;

class ShiftPlannerTest {
    private Task task(int id, int duration, int weight, List<Integer> after) {
        return new Task(id, 0, 10, duration, weight, List.of(new Window(0, 10)),
                List.of(new Use("station", 0, duration, 1)), after);
    }

    private Input input(String goal, List<Outage> breaks) {
        return new Input(10, Map.of("station", 1), List.of(
                task(0, 5, 1, List.of()), task(1, 5, 1, List.of(0)), task(2, 10, 5, List.of())),
                breaks, goal);
    }

    @Test void choosesByGoalAndRespectsPrecedence() {
        assertEquals(List.of(Map.of("id",0,"start",0L,"end",5L),Map.of("id",1,"start",5L,"end",10L)),
                solve(input("count",List.of())).get("rows"));
        assertEquals(List.of(Map.of("id",2,"start",0L,"end",10L)),solve(input("weight",List.of())).get("rows"));
    }

    @Test void checksCapacityAndOutages() {
        var down=new Outage("station",0,10,1);
        assertEquals(List.of(),solve(input("count",List.of(down))).get("rows"));
        assertThrows(IllegalArgumentException.class,()->validate(input("count",List.of(down,down))));
    }

    @Test void rejectsCycles() {
        assertThrows(IllegalArgumentException.class,()->validate(new Input(10,Map.of("station",1),
                List.of(task(1,5,1,List.of(1))),List.of(),"count")));
    }
}
