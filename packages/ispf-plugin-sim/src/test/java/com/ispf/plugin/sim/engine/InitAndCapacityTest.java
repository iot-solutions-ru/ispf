package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class InitAndCapacityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void initMapSeedsStoreAndParamCapacityOverrides() throws Exception {
        Map<String, Object> doc = MAPPER.readValue("""
                {
                  "format": "sim-model-v1",
                  "id": "init-cap",
                  "version": "0.0.1",
                  "time": { "unit": "min", "horizon": "1h", "warmup": "0m" },
                  "parameters": [
                    { "name": "craneCount", "default": 2 },
                    { "name": "maxTons", "default": 1000 }
                  ],
                  "resources": [
                    { "id": "cranes", "capacity": "param.craneCount" }
                  ],
                  "distributions": [
                    { "id": "arr", "type": "exponential", "mean": 10 },
                    { "id": "svc", "type": "exponential", "mean": 1 }
                  ],
                  "init": {
                    "map": [ { "target": "yard.tons", "value": 42 } ]
                  },
                  "flow": [
                    { "id": "src", "block": "Source", "agent": "Truck", "interarrival": "dist.arr", "next": "store" },
                    { "id": "store", "block": "Store", "storeId": "yard", "capacityTons": "param.maxTons", "next": "svc" },
                    { "id": "svc", "block": "Service", "seize": "cranes", "delay": "dist.svc", "next": "sink" },
                    { "id": "sink", "block": "Sink" }
                  ],
                  "outputs": { "kpi": ["departures"] }
                }
                """, new tools.jackson.core.type.TypeReference<>() {
        });
        CompiledSimModel model = new SimModelCompiler().compile(doc);
        assertThat(model.initStoreTons()).containsEntry("yard", 42.0);
        assertThat(model.resourceCapacityParams()).containsEntry("cranes", "craneCount");
        assertThat(model.storeCapacityParams()).containsEntry("yard", "maxTons");
        assertThat(model.blocks().stream().filter(b -> "store".equals(b.id())).findFirst())
                .get()
                .extracting(CompiledSimModel.BlockDef::storeCapacityTons)
                .isEqualTo(1000.0);

        SimResults r = model.run(1L, Map.of("craneCount", 5.0, "maxTons", 500.0), Map.of(), null);
        assertThat(r.entityStats().get("store.yard.tons")).isInstanceOf(Number.class);
        // After arrivals may add tons; starting from 42 means level stayed at least that early on.
        assertThat(((Number) r.entityStats().get("store.yard.tons")).doubleValue()).isGreaterThanOrEqualTo(42.0);

        // Runtime override must change capacity: init already has 42 tons, so maxTons=1 blocks
        // every Store enter while maxTons=1000 still admits arrivals → fewer departures when tight.
        SimResults tight = model.run(1L, Map.of("craneCount", 5.0, "maxTons", 1.0), Map.of(), null);
        SimResults loose = model.run(1L, Map.of("craneCount", 5.0, "maxTons", 1000.0), Map.of(), null);
        assertThat(tight.kpi().getOrDefault("departures", 0.0))
                .as("tight store capacity should throttle Sink departures")
                .isLessThan(loose.kpi().getOrDefault("departures", 0.0));
    }
}
