package com.ispf.plugin.sim.engine;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnimationFrameSamplingTest {
    private static Map<String, Object> pose(long tick, int id, String node) {
        return Map.of("t", tick, "entityId", id, "type", "Vehicle", "x", id, "y", tick,
                "node", node, "action", "move_end");
    }

    private static List<?> changes(Map<String, Object> frame) {
        return (List<?>) frame.get("entities");
    }

    @Test
    void foldsSkippedTicksWithoutLosingAnEntityOrLookingAhead() {
        var frames = ReplicationTraceSupport.buildAnimationFrames(List.of(
                pose(0, 1, "origin"), pose(1, 1, "dock"), pose(2, 2, "yard"),
                pose(3, 2, "gate"), pose(4, 3, "road")), 3);
        assertEquals(List.of(0L, 2L, 4L), frames.stream().map(f -> f.get("t")).toList());
        assertEquals(1, changes(frames.get(0)).size());
        var middle = changes(frames.get(1));
        assertEquals(2, middle.size());
        var dock = (Map<?, ?>) middle.get(0);
        assertEquals(1L, dock.get("poseTick"));
        assertEquals("dock", dock.get("node"));
        assertEquals("yard", ((Map<?, ?>) middle.get(1)).get("node"));
        assertEquals(2, changes(frames.get(2)).size());
    }

    @Test
    void oneFrameContainsTheLastStateAndDoesNotCarryReleasedResources() {
        var assigned = new java.util.LinkedHashMap<>(pose(0, 1, "dock"));
        assigned.put("unitIds", "unit-1");
        var rows = List.of(assigned, pose(1, 1, "dock"), pose(1, 1, "out"));
        var only = ReplicationTraceSupport.buildAnimationFrames(rows, 1).get(0);
        assertEquals(1L, only.get("t"));
        assertEquals(1, changes(only).size());
        var end = (Map<?, ?>) changes(only).get(0);
        assertEquals("out", end.get("node"));
        assertFalse(end.containsKey("unitIds"));
        var first = ReplicationTraceSupport.buildAnimationFrames(rows, 20).get(0);
        assertEquals("unit-1", ((Map<?, ?>) changes(first).get(0)).get("unitIds"));
        assertTrue(ReplicationTraceSupport.buildAnimationFrames(rows, 0).isEmpty());
        assertTrue(ReplicationTraceSupport.buildAnimationFrames(List.of(), 3).isEmpty());
    }
}
