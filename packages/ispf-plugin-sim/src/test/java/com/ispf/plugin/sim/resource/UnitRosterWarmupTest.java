package com.ispf.plugin.sim.resource;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class UnitRosterWarmupTest {

    @Test
    void resetClearsTicksEarnedBeforeTheBaseline() {
        ResourceUnit crane = new ResourceUnit("c1", "M", "crane", 0, 0, "", "", "", 0, List.of());
        UnitRoster roster = new UnitRoster(
                Map.of("cranes", List.of(crane)),
                Map.of("cranes", 1),
                Map.of(),
                Map.of(),
                1
        );
        roster.assign("cranes", 1, 1, 0);
        roster.advance(40);
        roster.release("cranes", 1, 40);
        roster.resetBusyBaseline(50);

        Map<String, Object> row = roster.snapshot(80).getFirst();
        assertThat(((Number) row.get("busyTicks")).longValue()).isZero();
        assertThat(((Number) row.get("utilisation")).doubleValue()).isZero();
    }
}
