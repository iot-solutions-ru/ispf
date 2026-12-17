package com.ispf.server.sim;

import com.ispf.plugin.sim.twin.SimPopulationExpander;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pinned at submission. Each scenario overrides bindings without rereading the mutable tree. */
record SimInputs(String modelPath, String capturedAt, String adapterId, Map<String, Object> document,
                 Map<String, Double> params, Map<String, Object> initState, List<String> bindingWarnings,
                 List<SimPopulationExpander.MatchedUnit> units, int matchedUnitCount) {

    static SimInputs capture(String path, SimModelService models, SimTwinBindingService bindings,
                             Map<String, Double> overrides) {
        var document = models.getModelDocument(path);
        var resolved = bindings.resolveBindings(document, path);
        var units = bindings.resolvePopulationUnits(document, path);
        var params = new LinkedHashMap<>(resolved.params());
        if (overrides != null) {
            params.putAll(overrides);
        }
        return new SimInputs(path, Instant.now().toString(), TreeLiveStateAdapter.ID, document,
                params, resolved.initState(), resolved.warnings(), units, units.size());
    }

    Map<String, Object> expandedDocument() {
        return SimPopulationExpander.expand(document, units);
    }
}
