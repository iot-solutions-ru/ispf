package com.ispf.server.bootstrap;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.plugin.blueprint.BlueprintVariableDefinition;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.plugin.blueprint.BlueprintPersistenceService;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Optional {@code sim-forecast-v1} MIXIN for CUSTOM twin hosts that receive opt-in sim write-back
 * (KPI / forecast scalars with history). Never targets DEVICE.
 */
@Component
public class SimForecastMixinBootstrap {

    public static final String SIM_FORECAST_MIXIN = "sim-forecast-v1";
    public static final String SIM_FORECAST_MIXIN_ID = "16516516-5165-1651-6516-5165165165a0";

    public static final String VAR_KPI_JSON = "simKpiJson";
    public static final String VAR_FORECAST_VALUE = "simForecastValue";
    public static final String VAR_LAST_RUN_ID = "simLastRunId";
    public static final String VAR_LAST_RESULTS_HASH = "simLastResultsHash";

    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final DataSchema DOUBLE_VALUE = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();

    private final BlueprintEngine blueprintEngine;
    private final BlueprintRegistry blueprintRegistry;
    private final BlueprintPersistenceService blueprintPersistence;
    private final ObjectManager objectManager;

    public SimForecastMixinBootstrap(
            BlueprintEngine blueprintEngine,
            BlueprintRegistry blueprintRegistry,
            BlueprintPersistenceService blueprintPersistence,
            ObjectManager objectManager
    ) {
        this.blueprintEngine = blueprintEngine;
        this.blueprintRegistry = blueprintRegistry;
        this.blueprintPersistence = blueprintPersistence;
        this.objectManager = objectManager;
    }

    public void ensureForecastMixin() {
        blueprintRegistry.findByName(SIM_FORECAST_MIXIN).ifPresentOrElse(
                existing -> persistBuiltin(existing),
                () -> persistBuiltin(blueprintEngine.createBlueprint(buildDefinition()))
        );
    }

    static BlueprintDefinition buildDefinition() {
        Instant now = Instant.now();
        return new BlueprintDefinition(
                SIM_FORECAST_MIXIN_ID,
                SIM_FORECAST_MIXIN,
                "Opt-in KPI/forecast write-back target for CUSTOM digital twins (ISPF Sim). Never apply to DEVICE.",
                BlueprintType.MIXIN,
                ObjectType.CUSTOM,
                "type == 'CUSTOM'",
                List.of(
                        BlueprintVariableDefinition.of(
                                VAR_KPI_JSON,
                                "Last completed sim run KPI map as JSON string",
                                "sim",
                                STRING_VALUE,
                                true,
                                true,
                                DataRecord.single(STRING_VALUE, Map.of("value", "{}")),
                                true,
                                90
                        ),
                        BlueprintVariableDefinition.withHistory(
                                VAR_FORECAST_VALUE,
                                "Primary forecast scalar from the last write-back (current time; no future ts)",
                                "sim",
                                DOUBLE_VALUE,
                                true,
                                true,
                                DataRecord.single(DOUBLE_VALUE, Map.of("value", 0.0))
                        ),
                        BlueprintVariableDefinition.of(
                                VAR_LAST_RUN_ID,
                                "UUID of the last write-back sim run",
                                "sim",
                                STRING_VALUE,
                                true,
                                true,
                                DataRecord.single(STRING_VALUE, Map.of("value", ""))
                        ),
                        BlueprintVariableDefinition.of(
                                VAR_LAST_RESULTS_HASH,
                                "resultsHash of the last write-back sim run",
                                "sim",
                                STRING_VALUE,
                                true,
                                true,
                                DataRecord.single(STRING_VALUE, Map.of("value", ""))
                        )
                ),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                now,
                now
        );
    }

    private void persistBuiltin(BlueprintDefinition model) {
        blueprintPersistence.persist(model, true);
        objectManager.persistNodeTree(model.catalogObjectPath());
    }
}
