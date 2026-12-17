package com.ispf.plugin.sim.twin;

import java.util.Map;
import java.util.Objects;

/**
 * Live-state connector: parse platform/MES snapshot JSON and map to simulation bootstrap inputs.
 * Pure library — no Spring or ERP drivers.
 */
public final class LiveStateConnector {

    private final LiveStateMapper mapper;

    public LiveStateConnector(LiveStateMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    public static LiveStateConnector fromMappingDocument(Map<String, Object> mappingDoc) {
        return new LiveStateConnector(LiveStateMapper.fromDocument(mappingDoc));
    }

    public LiveStateMapper mapper() {
        return mapper;
    }

    public LiveStateMapper.LiveStateRunInputs connect(Map<String, Object> snapshotDocument) {
        LiveStateSnapshot snapshot = LiveStateSnapshot.fromDocument(snapshotDocument);
        return mapper.map(snapshot);
    }
}
