package com.ispf.plugin.sim.twin;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SyntheticLiveStateAdapterTest {

    @Test
    void pullIsDeterministicAndAdvancesTick() {
        LiveStateAdapter a = SyntheticLiveStateAdapter.yardTons(42L);
        LiveStateAdapter b = SyntheticLiveStateAdapter.yardTons(42L);

        LiveStateSnapshot s0 = a.pull();
        LiveStateSnapshot t0 = b.pull();
        assertThat(s0.format()).isEqualTo(LiveStateSnapshot.FORMAT_OBJECT_TREE);
        assertThat(s0.objectTreeVariables()).hasSize(1);
        assertThat(s0.objectTreeVariables().getFirst().asDouble())
                .isEqualTo(SyntheticLiveStateAdapter.deterministicValue(42L, 0, 0));
        assertThat(t0.objectTreeVariables().getFirst().asDouble())
                .isEqualTo(s0.objectTreeVariables().getFirst().asDouble());

        LiveStateSnapshot s1 = a.pull();
        assertThat(s1.objectTreeVariables().getFirst().asDouble())
                .isEqualTo(SyntheticLiveStateAdapter.deterministicValue(42L, 1, 0));
        assertThat(s1.objectTreeVariables().getFirst().asDouble())
                .isNotEqualTo(s0.objectTreeVariables().getFirst().asDouble());
    }

    @Test
    void mapsThroughLiveStateConnector() {
        SyntheticLiveStateAdapter adapter = new SyntheticLiveStateAdapter(
                7L, "plant.yard", List.of("tons", "capacity"));
        LiveStateSnapshot snap = adapter.pull();
        LiveStateMapper mapper = LiveStateMapper.fromDocument(Map.of(
                "parameters", List.of(Map.of(
                        "toParam", "yardCap",
                        "objectPath", "plant.yard",
                        "variableName", "capacity"
                )),
                "initStores", List.of(Map.of(
                        "storeId", "yard",
                        "objectPath", "plant.yard",
                        "variableName", "tons"
                ))
        ));
        LiveStateMapper.LiveStateRunInputs inputs = mapper.map(snap);
        assertThat(inputs.initState()).containsEntry("yard", SyntheticLiveStateAdapter.deterministicValue(7L, 0, 0));
        assertThat(inputs.params()).containsEntry("yardCap", SyntheticLiveStateAdapter.deterministicValue(7L, 0, 1));
        assertThat(adapter.id()).isEqualTo(SyntheticLiveStateAdapter.ID);
    }
}
