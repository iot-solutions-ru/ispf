package com.ispf.plugin.sim.network;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/** Directed graph of nodes/segments for MoveTo / Transporter. */
public final class SimNetwork {
    private final String id;
    private final Map<String, Node> nodes = new HashMap<>();
    private final Map<String, Segment> segments = new HashMap<>();

    public SimNetwork(String id) {
        this.id = id;
    }

    public String id() { return id; }

    public void addNode(String nodeId, double x, double y) {
        nodes.put(nodeId, new Node(nodeId, x, y));
    }

    public void addSegment(String segId, String from, String to, double lengthM, double speedMps, int capacity) {
        segments.put(segId, new Segment(segId, from, to, lengthM, speedMps, capacity));
    }

    public Segment segment(String id) { return segments.get(id); }
    public Node node(String id) { return nodes.get(id); }

    public List<String> shortestPath(String from, String to) {
        // Dijkstra on nodes via segments
        Map<String, Double> dist = new HashMap<>();
        Map<String, String> prevSeg = new HashMap<>();
        Map<String, String> prevNode = new HashMap<>();
        PriorityQueue<String> pq = new PriorityQueue<>((a, b) -> Double.compare(dist.getOrDefault(a, 1e300), dist.getOrDefault(b, 1e300)));
        dist.put(from, 0.0);
        pq.add(from);
        while (!pq.isEmpty()) {
            String u = pq.poll();
            if (u.equals(to)) break;
            for (Segment s : segments.values()) {
                if (!s.from.equals(u)) continue;
                double nd = dist.get(u) + s.lengthM;
                if (nd < dist.getOrDefault(s.to, 1e300)) {
                    dist.put(s.to, nd);
                    prevSeg.put(s.to, s.id);
                    prevNode.put(s.to, u);
                    pq.add(s.to);
                }
            }
        }
        if (!dist.containsKey(to)) {
            return List.of();
        }
        List<String> pathSegs = new ArrayList<>();
        String cur = to;
        while (!cur.equals(from)) {
            String seg = prevSeg.get(cur);
            if (seg == null) return List.of();
            pathSegs.add(0, seg);
            cur = prevNode.get(cur);
        }
        return pathSegs;
    }

    public long travelTicks(String segId, double tickPerSecond) {
        Segment s = segments.get(segId);
        if (s == null || s.speedMps <= 0) return 1;
        double seconds = s.lengthM / s.speedMps;
        return Math.max(1L, Math.round(seconds * tickPerSecond));
    }

    public static final class Node {
        public final String id;
        public final double x, y;
        public Node(String id, double x, double y) { this.id = id; this.x = x; this.y = y; }
    }

    public static final class Segment {
        public final String id, from, to;
        public final double lengthM, speedMps;
        public final int capacity;
        public int occupancy;
        public Segment(String id, String from, String to, double lengthM, double speedMps, int capacity) {
            this.id = id; this.from = from; this.to = to;
            this.lengthM = lengthM; this.speedMps = speedMps; this.capacity = Math.max(1, capacity);
        }
        public boolean tryEnter() {
            if (occupancy >= capacity) return false;
            occupancy++;
            return true;
        }
        public void leave() { occupancy = Math.max(0, occupancy - 1); }
    }
}
