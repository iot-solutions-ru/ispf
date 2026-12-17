package com.ispf.plugin.sim.network;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SimNetworkTest {

    @Test
    void dijkstraFindsShortestSegmentPath() {
        SimNetwork net = sampleNet();
        assertThat(net.shortestPath("A", "C")).containsExactly("ab", "bc");
        assertThat(net.shortestPath("A", "A")).isEmpty();
        assertThat(net.shortestPath("A", "missing")).isEmpty();
    }

    @Test
    void pathCacheReusesComputedRoutes() {
        SimNetwork net = sampleNet();
        assertThat(net.pathCacheSize()).isZero();
        List<String> first = net.shortestPath("A", "C");
        assertThat(net.pathCacheSize()).isEqualTo(1);
        List<String> second = net.shortestPath("A", "C");
        assertThat(second).isSameAs(first);
        assertThat(net.pathCacheSize()).isEqualTo(1);
        net.shortestPath("A", "B");
        assertThat(net.pathCacheSize()).isEqualTo(2);
    }

    @Test
    void occupancyBlocksTryEnterUntilLeave() {
        SimNetwork net = sampleNet();
        SimNetwork.Segment seg = net.segment("ab");
        assertThat(seg.tryEnter()).isTrue();
        assertThat(seg.tryEnter()).isTrue();
        assertThat(seg.tryEnter()).isFalse();
        seg.leave();
        assertThat(seg.tryEnter()).isTrue();
    }

    @Test
    void copyFreshClearsOccupancyAndCache() {
        SimNetwork net = sampleNet();
        net.shortestPath("A", "C");
        net.segment("ab").tryEnter();
        SimNetwork copy = net.copyFresh();
        assertThat(copy.pathCacheSize()).isZero();
        assertThat(copy.segment("ab").occupancy).isZero();
        assertThat(copy.shortestPath("A", "C")).containsExactly("ab", "bc");
    }

    private static SimNetwork sampleNet() {
        SimNetwork net = new SimNetwork("road");
        net.addNode("A", 0, 0);
        net.addNode("B", 100, 0);
        net.addNode("C", 200, 0);
        net.addSegment("ab", "A", "B", 100, 10, 2);
        net.addSegment("bc", "B", "C", 100, 10, 2);
        return net;
    }
}
