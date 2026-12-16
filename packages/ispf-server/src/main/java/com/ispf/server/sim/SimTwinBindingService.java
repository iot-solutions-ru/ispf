package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.ref.PlatformRef;
import com.ispf.core.ref.PlatformRefParser;
import com.ispf.plugin.sim.twin.LiveStateSnapshot;
import com.ispf.plugin.sim.twin.SimBindings;
import com.ispf.plugin.sim.twin.SimPopulation;
import com.ispf.plugin.sim.twin.SimPopulationExpander;
import com.ispf.server.query.ObjectQueryService;
import com.ispf.server.query.oq.ObjectQueryResult;
import com.ispf.server.query.oq.ObjectQuerySpec;
import com.ispf.server.query.oq.ObjectQuerySpecParser;
import com.ispf.server.ref.PlatformRefExecutor;
import com.ispf.server.spi.SimObjectAccess;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Resolves sim-model-v1 {@code bindings} / {@code population} against the live object tree
 * via {@link SimObjectAccess} + Object Query + history.
 */
@Service
public class SimTwinBindingService {

    private final SimObjectAccess simObjectAccess;
    private final ObjectQueryService objectQueryService;
    private final ObjectQuerySpecParser objectQuerySpecParser;
    private final PlatformRefExecutor platformRefExecutor;
    private final ObjectMapper objectMapper;

    public SimTwinBindingService(
            SimObjectAccess simObjectAccess,
            ObjectQueryService objectQueryService,
            ObjectQuerySpecParser objectQuerySpecParser,
            PlatformRefExecutor platformRefExecutor,
            ObjectMapper objectMapper
    ) {
        this.simObjectAccess = simObjectAccess;
        this.objectQueryService = objectQueryService;
        this.objectQuerySpecParser = objectQuerySpecParser;
        this.platformRefExecutor = platformRefExecutor;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> preview(Map<String, Object> document, String modelPath) {
        Map<String, Object> out = new LinkedHashMap<>();
        ResolvedBindings resolved = resolveBindings(document, modelPath);
        out.put("params", resolved.params());
        out.put("initState", resolved.initState());
        out.put("init", resolved.initState());
        out.put("warnings", resolved.warnings());
        List<SimPopulationExpander.MatchedUnit> units = resolvePopulationUnits(document, modelPath);
        Map<String, Object> expanded = SimPopulationExpander.expand(document, units);
        out.put("matchedUnitCount", units.size());
        out.put("expanded", expanded);
        out.put("snapshot", pullTreeSnapshot(document, modelPath, units));
        return out;
    }

    public ResolvedBindings resolveBindings(Map<String, Object> document, String modelPath) {
        SimBindings bindings = SimBindings.fromDocument(document);
        Map<String, Double> params = new LinkedHashMap<>();
        Map<String, Object> initState = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        for (SimBindings.Binding binding : bindings.bindings()) {
            try {
                Optional<Double> value = resolveSource(binding.source(), modelPath);
                if (value.isEmpty()) {
                    warnings.add("unresolved " + (binding.toParam() != null ? binding.toParam() : binding.toInit()));
                    continue;
                }
                if (binding.toParam() != null) {
                    params.put(binding.toParam(), value.get());
                }
                if (binding.toInit() != null) {
                    initState.put(binding.toInit(), value.get());
                }
            } catch (RuntimeException ex) {
                warnings.add(ex.getMessage());
            }
        }
        return new ResolvedBindings(params, initState, warnings);
    }

    public List<SimPopulationExpander.MatchedUnit> resolvePopulationUnits(
            Map<String, Object> document,
            String modelPath
    ) {
        SimPopulation population = SimPopulation.fromDocument(document);
        List<SimPopulationExpander.MatchedUnit> all = new ArrayList<>();
        List<SimPopulation.Spec> specs = population.specs();
        for (int i = 0; i < specs.size(); i++) {
            all.addAll(queryUnits(specs.get(i), modelPath, i));
        }
        return all;
    }

    @SuppressWarnings("unchecked")
    private List<SimPopulationExpander.MatchedUnit> queryUnits(
            SimPopulation.Spec spec,
            String modelPath,
            int specIndex
    ) {
        Map<String, Object> oq = new LinkedHashMap<>();
        oq.put("from", spec.from());
        oq.put("fields", List.of(
                Map.of("name", "path", "source", "path"),
                Map.of("name", "type", "source", "type")
        ));
        oq.put("limit", 10_000);
        ObjectQuerySpec querySpec = objectQuerySpecParser.parse(objectMapper.valueToTree(oq));
        ObjectQueryResult result = objectQueryService.execute(querySpec, modelPath);
        List<SimPopulationExpander.MatchedUnit> units = new ArrayList<>();
        for (Map<String, Object> row : result.rows()) {
            Object pathObj = row.get("path");
            if (pathObj == null || String.valueOf(pathObj).isBlank()) {
                continue;
            }
            String path = String.valueOf(pathObj);
            PlatformObject node = simObjectAccess.findByPath(path).orElse(null);
            if (node == null) {
                continue;
            }
            if (node.type() == ObjectType.DEVICE) {
                // Population twin hosts are CUSTOM/INSTANCE-shaped, never DEVICE telemetry.
                continue;
            }
            Map<String, Object> attrs = new LinkedHashMap<>();
            for (String varName : spec.attrsFromVariables().values()) {
                simObjectAccess.readVariableField(path, varName, "value")
                        .ifPresent(v -> attrs.put(varName, v));
            }
            // Always pull provenance when present
            simObjectAccess.readVariableField(path, "source", "value")
                    .ifPresent(v -> attrs.putIfAbsent("source", v));
            units.add(new SimPopulationExpander.MatchedUnit(
                    path,
                    node.type().name(),
                    node.templateId().orElse(""),
                    attrs,
                    specIndex
            ));
        }
        return units;
    }

    private Optional<Double> resolveSource(SimBindings.Source source, String modelPath) {
        if (source instanceof SimBindings.PlatformRefSource refSource) {
            PlatformRef ref = PlatformRefParser.parse(refSource.ref());
            return platformRefExecutor.read(ref, modelPath).flatMap(SimTwinBindingService::toDouble);
        }
        if (source instanceof SimBindings.QueryAggregateSource q) {
            Map<String, Object> oq = new LinkedHashMap<>();
            if (q.fromSpec().containsKey("sourcePathPattern")) {
                oq.put("from", q.fromSpec());
            } else {
                oq.putAll(q.fromSpec());
            }
            ObjectQuerySpec querySpec = objectQuerySpecParser.parse(objectMapper.valueToTree(oq));
            Object agg = objectQueryService.executeAggregate(querySpec, q.aggregate(), q.field(), modelPath);
            return toDouble(agg);
        }
        if (source instanceof SimBindings.HistoryAggregateSource h) {
            Instant from = h.from() != null ? Instant.parse(h.from()) : Instant.now().minusSeconds(86400);
            Instant to = h.to() != null ? Instant.parse(h.to()) : Instant.now();
            return simObjectAccess.aggregateHistory(
                    h.objectPath(),
                    h.variableName(),
                    h.fieldName(),
                    from,
                    to,
                    h.aggregate()
            );
        }
        return Optional.empty();
    }

    private Map<String, Object> pullTreeSnapshot(
            Map<String, Object> document,
            String modelPath,
            List<SimPopulationExpander.MatchedUnit> units
    ) {
        List<Map<String, Object>> variables = new ArrayList<>();
        for (SimPopulationExpander.MatchedUnit unit : units) {
            for (Map.Entry<String, Object> e : unit.attrs().entrySet()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("objectPath", unit.objectPath());
                row.put("variableName", e.getKey());
                row.put("value", e.getValue());
                variables.add(row);
            }
        }
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("format", LiveStateSnapshot.FORMAT_OBJECT_TREE);
        snap.put("capturedAt", Instant.now().toString());
        snap.put("adapterId", TreeLiveStateAdapter.ID);
        snap.put("modelPath", modelPath);
        snap.put("variables", variables);
        return snap;
    }

    private static Optional<Double> toDouble(Object value) {
        if (value instanceof Number n) {
            return Optional.of(n.doubleValue());
        }
        if (value instanceof String s) {
            try {
                return Optional.of(Double.parseDouble(s.trim()));
            } catch (NumberFormatException ignored) {
                return Optional.empty();
            }
        }
        if (value instanceof DataRecord record && record.rowCount() > 0) {
            Object v = record.firstRow().get("value");
            return toDouble(v);
        }
        return Optional.empty();
    }

    public record ResolvedBindings(
            Map<String, Double> params,
            Map<String, Object> initState,
            List<String> warnings
    ) {
        public ResolvedBindings {
            params = params == null ? Map.of() : Map.copyOf(params);
            initState = initState == null ? Map.of() : Map.copyOf(initState);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }
}
