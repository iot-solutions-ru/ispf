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

    @Test void unionsOrderedWindowsWithoutLosingTheirTail() {
        var task = new Task(0, 0, 10, 2, 1,
                List.of(new Window(0, 4), new Window(2, 7), new Window(3, 5)),
                List.of(new Use("station", 0, 2, 1)), List.of());
        var input = new Input(10, Map.of("station", 1), List.of(task),
                List.of(new Outage("station", 0, 6, 1)), "count");
        assertEquals(List.of(Map.of("id", 0, "start", 6L, "end", 8L)), solve(input).get("rows"));
        var unordered = new Task(0, 0, 10, 2, 1, List.of(new Window(2, 7), new Window(0, 4)),
                task.uses(), List.of());
        assertThrows(IllegalArgumentException.class, () -> validate(new Input(10, Map.of("station", 1),
                List.of(unordered), List.of(), "count")));
    }

    @Test void rejectsCycles() {
        assertThrows(IllegalArgumentException.class,()->validate(new Input(10,Map.of("station",1),
                List.of(task(1,5,1,List.of(1))),List.of(),"count")));
    }
}
