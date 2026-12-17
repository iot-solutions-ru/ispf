package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.event.EventService;
import com.ispf.server.history.VariableHistoryService;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.security.acl.VariableMemberAccessService;
import com.ispf.server.spi.SimObjectAccess;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Server-side {@link SimObjectAccess}: ObjectManager + ACL + history + automation events.
 * <p>
 * ACL follows the same MEMBER vs SYSTEM seam as {@link WorkflowObjectAccessService} /
 * Object Query: interactive HTTP/agent calls wrap with
 * {@link VariableAclRequestContext#callAsMember}; platform jobs stay in SYSTEM mode and
 * must not depend on an empty {@code SecurityContextHolder}.
 */
@Service
public class SimObjectAccessService implements SimObjectAccess {

    private final ObjectManager objectManager;
    private final ObjectProvider<ObjectAccessService> objectAccess;
    private final ObjectProvider<VariableMemberAccessService> variableAccess;
    private final ObjectProvider<VariableHistoryService> historyService;
    private final ObjectProvider<EventService> eventService;

    public SimObjectAccessService(
            ObjectManager objectManager,
            ObjectProvider<ObjectAccessService> objectAccess,
            ObjectProvider<VariableMemberAccessService> variableAccess,
            ObjectProvider<VariableHistoryService> historyService,
            ObjectProvider<EventService> eventService
    ) {
        this.objectManager = objectManager;
        this.objectAccess = objectAccess;
        this.variableAccess = variableAccess;
        this.historyService = historyService;
        this.eventService = eventService;
    }

    @Override
    public boolean isInitialized() {
        return objectManager.isInitialized();
    }

    @Override
    public Optional<PlatformObject> findByPath(String path) {
        return objectManager.tree().findByPath(path);
    }

    @Override
    public PlatformObject require(String path) {
        return objectManager.require(path);
    }

    @Override
    public List<PlatformObject> childrenOf(String path) {
        return objectManager.tree().childrenOf(path);
    }

    @Override
    public List<PlatformObject> findByPathPrefix(String prefix) {
        return objectManager.tree().findByPathPrefix(prefix);
    }

    @Override
    public List<PlatformObject> findCandidates(String pathPrefix, Set<ObjectType> types) {
        Set<ObjectType> effective = types == null || types.isEmpty()
                ? EnumSet.allOf(ObjectType.class)
                : EnumSet.copyOf(types);
        return objectManager.tree().findCandidates(pathPrefix == null ? "" : pathPrefix, effective);
    }

    @Override
    public Optional<Object> readVariableField(String objectPath, String variableName, String fieldName) {
        if (VariableAclRequestContext.isMemberEnforced()) {
            VariableMemberAccessService vars = variableAccess.getIfAvailable();
            if (vars != null) {
                try {
                    Authentication auth = VariableAclRequestContext.requireAuthentication();
                    if (!vars.canRead(objectPath, variableName, auth)) {
                        return Optional.empty();
                    }
                } catch (RuntimeException ex) {
                    return Optional.empty();
                }
            }
        }
        Optional<PlatformObject> node = objectManager.tree().findByPath(objectPath);
        if (node.isEmpty()) {
            return Optional.empty();
        }
        Optional<Variable> variable = node.get().getVariable(variableName);
        if (variable.isEmpty()) {
            return Optional.empty();
        }
        String field = fieldName == null || fieldName.isBlank() ? "value" : fieldName;
        return variable.get().value().map(record -> {
            if (record.rowCount() == 0) {
                return null;
            }
            Map<String, Object> row = record.firstRow();
            if (row.containsKey(field)) {
                return row.get(field);
            }
            if ("value".equals(field) && row.size() == 1) {
                return row.values().iterator().next();
            }
            return null;
        });
    }

    @Override
    public void setAuthorizedVariableValue(String objectPath, String variableName, DataRecord value) {
        requireAuthorizedVariableWrite(objectPath, variableName);
        objectManager.setVariableValue(objectPath, variableName, value);
    }

    @Override
    public void setSystemVariableValue(String objectPath, String variableName, DataRecord value) {
        objectManager.setSystemVariableValue(objectPath, variableName, value);
    }

    @Override
    public PlatformObject create(
            String parentPath,
            String name,
            ObjectType type,
            String displayName,
            String description,
            String templateId
    ) {
        return objectManager.create(parentPath, name, type, displayName, description, templateId);
    }

    @Override
    public String resolveChildPath(String parentPath, String name) {
        return objectManager.tree().resolveChildPath(parentPath, name);
    }

    @Override
    public void requireAuthorizedVariableRead(String objectPath, String variableName) {
        if (!VariableAclRequestContext.isMemberEnforced()) {
            return;
        }
        Authentication auth = VariableAclRequestContext.requireAuthentication();
        VariableMemberAccessService vars = variableAccess.getIfAvailable();
        if (vars == null) {
            ObjectAccessService objects = objectAccess.getIfAvailable();
            if (objects != null) {
                objects.requireRead(objectPath, auth);
            }
            return;
        }
        vars.requireRead(objectPath, variableName, auth);
    }

    @Override
    public void requireAuthorizedVariableWrite(String objectPath, String variableName) {
        if (!VariableAclRequestContext.isMemberEnforced()) {
            return;
        }
        Authentication auth = VariableAclRequestContext.requireAuthentication();
        VariableMemberAccessService vars = variableAccess.getIfAvailable();
        if (vars == null) {
            ObjectAccessService objects = objectAccess.getIfAvailable();
            if (objects != null) {
                objects.requireWrite(objectPath, auth);
            }
            return;
        }
        vars.requireWrite(objectPath, variableName, auth);
    }

    @Override
    public void fireAutomation(String objectPath, String eventName, DataRecord payload) {
        EventService events = eventService.getIfAvailable();
        if (events == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "EventService unavailable");
        }
        events.fireAutomation(objectPath, eventName, payload);
    }

    @Override
    public List<Map<String, Object>> queryHistory(
            String objectPath,
            String variableName,
            String fieldName,
            Instant from,
            Instant to,
            int limit
    ) {
        VariableHistoryService history = historyService.getIfAvailable();
        if (history == null) {
            return List.of();
        }
        try {
            requireAuthorizedVariableRead(objectPath, variableName);
            var response = history.query(objectPath, variableName, fieldName, from, to, limit);
            List<Map<String, Object>> out = new ArrayList<>();
            for (var sample : response.samples()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("ts", sample.ts() != null ? sample.ts().toString() : null);
                row.put("value", sample.value());
                row.put("text", sample.text());
                out.add(row);
            }
            return out;
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    // The history API caps responses at 2,000 buckets. Reserve one row for a split tier boundary.
    static String historyBucket(Instant from, Instant to) {
        if (from == null || to == null || to.isBefore(from)) throw new IllegalArgumentException("Invalid window");
        for (String spec : List.of("1h", "6h", "1d")) {
            long seconds = VariableHistoryService.parseBucket(spec).getSeconds();
            long span = Math.floorDiv(to.getEpochSecond(), seconds) - Math.floorDiv(from.getEpochSecond(), seconds);
            if (span < 1_999) return spec;
        }
        throw new IllegalArgumentException("Window exceeds 1,999 daily buckets");
    }

    static Optional<Double> weightedMean(List<VariableHistoryService.VariableHistoryBucket> buckets) {
        long count = 0;
        double total = 0;
        for (var bucket : buckets) {
            if (bucket.avg() == null || bucket.count() <= 0) continue;
            total += bucket.avg() * bucket.count();
            count += bucket.count();
        }
        return count == 0 ? Optional.empty() : Optional.of(total / count);
    }

    @Override
    public Optional<Double> aggregateHistory(
            String objectPath,
            String variableName,
            String fieldName,
            Instant from,
            Instant to,
            String fn
    ) {
        VariableHistoryService history = historyService.getIfAvailable();
        if (history == null) {
            return Optional.empty();
        }
        try {
            requireAuthorizedVariableRead(objectPath, variableName);
            String interval = historyBucket(from, to);
            var response = history.aggregateRawWindow(objectPath, variableName, fieldName, from, to, interval, 2_000);
            String op = fn == null ? "avg" : fn.trim().toLowerCase();
            List<VariableHistoryService.VariableHistoryBucket> buckets = response.buckets();
            if (buckets == null || buckets.isEmpty()) {
                return Optional.empty();
            }
            return switch (op) {
                case "count" -> Optional.of(buckets.stream()
                        .mapToDouble(VariableHistoryService.VariableHistoryBucket::count)
                        .sum());
                case "sum" -> {
                    double sum = 0.0;
                    boolean any = false;
                    for (var b : buckets) {
                        if (b.avg() != null && b.count() > 0) {
                            sum += b.avg() * b.count();
                            any = true;
                        }
                    }
                    yield any ? Optional.of(sum) : Optional.empty();
                }
                case "min" -> {
                    var min = buckets.stream()
                            .map(VariableHistoryService.VariableHistoryBucket::min)
                            .filter(v -> v != null)
                            .mapToDouble(Double::doubleValue)
                            .min();
                    yield min.isPresent() ? Optional.of(min.getAsDouble()) : Optional.empty();
                }
                case "max" -> {
                    var max = buckets.stream()
                            .map(VariableHistoryService.VariableHistoryBucket::max)
                            .filter(v -> v != null)
                            .mapToDouble(Double::doubleValue)
                            .max();
                    yield max.isPresent() ? Optional.of(max.getAsDouble()) : Optional.empty();
                }
                default -> {
                    yield weightedMean(buckets);
                }
            };
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }
}
