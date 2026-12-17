package com.ispf.plugin.sim.network;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;

/** Directed graph of nodes/segments for MoveTo / Transporter. */
public final class SimNetwork {
    private final String id;
    private final Map<String, Node> nodes = new HashMap<>();
    private final Map<String, Segment> segments = new HashMap<>();
    /** Topology-only cache: from\\0to -> segment id path. Occupancy does not affect Dijkstra. */
    private final Map<String, List<String>> pathCache = new ConcurrentHashMap<>();

    public SimNetwork(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public void addNode(String nodeId, double x, double y) {
        nodes.put(nodeId, new Node(nodeId, x, y));
        pathCache.clear();
    }

    public void addSegment(String segId, String from, String to, double lengthM, double speedMps, int capacity) {
        segments.put(segId, new Segment(segId, from, to, lengthM, speedMps, capacity));
        pathCache.clear();
    }

    public Segment segment(String id) {
        return segments.get(id);
    }

    public Node node(String id) {
        return nodes.get(id);
    }

    /** Fresh copy with zero occupancy for a new replication (empty path cache). */
    public SimNetwork copyFresh() {
        SimNetwork copy = new SimNetwork(id);
        for (Node n : nodes.values()) {
            copy.addNode(n.id, n.x, n.y);
        }
        for (Segment s : segments.values()) {
            copy.addSegment(s.id, s.from, s.to, s.lengthM, s.speedMps, s.capacity);
        }
        return copy;
    }

    public List<String> shortestPath(String from, String to) {
        if (from == null || to == null) {
            return List.of();
        }
        if (from.equals(to)) {
            return List.of();
        }
        String key = from + '\0' + to;
        List<String> cached = pathCache.get(key);
        if (cached != null) {
            return cached;
        }
        List<String> path = computeShortestPath(from, to);
        List<String> frozen = List.copyOf(path);
        pathCache.put(key, frozen);
        return frozen;
    }

    /** Visible for tests — number of cached (from,to) pairs. */
    public int pathCacheSize() {
        return pathCache.size();
    }

    private List<String> computeShortestPath(String from, String to) {
        record Entry(String node, double dist) {
        }
        Map<String, Double> dist = new HashMap<>();
        Map<String, String> prevSeg = new HashMap<>();
        Map<String, String> prevNode = new HashMap<>();
        PriorityQueue<Entry> pq = new PriorityQueue<>((a, b) -> Double.compare(a.dist, b.dist));
        dist.put(from, 0.0);
        pq.add(new Entry(from, 0.0));
        while (!pq.isEmpty()) {
            Entry cur = pq.poll();
            if (cur.dist > dist.getOrDefault(cur.node, 1e300)) {
                continue; // stale
            }
            if (cur.node.equals(to)) {
                break;
            }
            for (Segment s : segments.values()) {
                if (!s.from.equals(cur.node)) {
                    continue;
                }
                double nd = cur.dist + s.lengthM;
                if (nd < dist.getOrDefault(s.to, 1e300)) {
                    dist.put(s.to, nd);
                    prevSeg.put(s.to, s.id);
                    prevNode.put(s.to, cur.node);
                    pq.add(new Entry(s.to, nd));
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
            if (seg == null) {
                return List.of();
            }
            pathSegs.add(0, seg);
            cur = prevNode.get(cur);
        }
        return pathSegs;
    }

    public long travelTicks(String segId, double tickPerSecond) {
        Segment s = segments.get(segId);
        if (s == null || s.speedMps <= 0) {
            return 1;
        }
        double seconds = s.lengthM / s.speedMps;
        return Math.max(1L, Math.round(seconds * tickPerSecond));
    }

    public static final class Node {
        public final String id;
        public final double x, y;

        public Node(String id, double x, double y) {
            this.id = id;
            this.x = x;
            this.y = y;
        }
    }

    public static final class Segment {
        public final String id, from, to;
        public final double lengthM, speedMps;
        public final int capacity;
        public int occupancy;

        public Segment(String id, String from, String to, double lengthM, double speedMps, int capacity) {
            this.id = id;
            this.from = from;
            this.to = to;
            this.lengthM = lengthM;
            this.speedMps = speedMps;
            this.capacity = Math.max(1, capacity);
        }

        public boolean tryEnter() {
            if (occupancy >= capacity) {
                return false;
            }
            occupancy++;
            return true;
        }

        public void leave() {
            occupancy = Math.max(0, occupancy - 1);
        }
    }
}
