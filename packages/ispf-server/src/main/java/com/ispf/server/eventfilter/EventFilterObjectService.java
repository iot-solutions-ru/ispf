package com.ispf.server.eventfilter;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.expression.ExpressionException;
import com.ispf.server.bootstrap.SystemObjectCatalogSupport;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class EventFilterObjectService {

    public static final String EVENT_FILTERS_ROOT = "root.platform.event-filters";

    private static final DataSchema STRING_SCHEMA = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();

    private static final DataSchema INTEGER_SCHEMA = DataSchema.builder("integerValue")
            .field("value", FieldType.INTEGER)
            .build();

    private static final DataSchema BOOLEAN_SCHEMA = DataSchema.builder("booleanValue")
            .field("value", FieldType.BOOLEAN)
            .build();

    private final ObjectManager objectManager;
    private final SystemObjectStructureService structureService;
    private final EventFilterMatcher eventFilterMatcher;

    public EventFilterObjectService(
            ObjectManager objectManager,
            SystemObjectStructureService structureService,
            EventFilterMatcher eventFilterMatcher
    ) {
        this.objectManager = objectManager;
        this.structureService = structureService;
        this.eventFilterMatcher = eventFilterMatcher;
    }

    @Transactional
    public void ensureCatalog() {
        SystemObjectCatalogSupport.ensureFolder(objectManager, EVENT_FILTERS_ROOT, ObjectType.EVENT_FILTERS, null);
    }

    /** Read-only listing; catalog ensured by {@link #ensureCatalog()} at bootstrap. */
    @Transactional(readOnly = true)
    public List<EventFilterDefinition> list() {
        List<EventFilterDefinition> filters = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (objectManager.tree().findByPath(EVENT_FILTERS_ROOT).isPresent()) {
            for (PlatformObject child : objectManager.tree().childrenOf(EVENT_FILTERS_ROOT)) {
                if (child.type() == ObjectType.EVENT_FILTER && seen.add(child.path())) {
                    toDefinition(child.path(), child).ifPresent(filters::add);
                }
            }
        }
        List<PlatformObject> typed = new ArrayList<>(
                objectManager.tree().findByTypes(Set.of(ObjectType.EVENT_FILTER)));
        typed.sort(Comparator.comparing(PlatformObject::path));
        for (PlatformObject node : typed) {
            if (seen.add(node.path())) {
                toDefinition(node.path(), node).ifPresent(filters::add);
            }
        }
        return filters;
    }

    @Transactional(readOnly = true)
    public EventFilterDefinition getByPath(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.EVENT_FILTER) {
            throw new IllegalArgumentException("Not an event filter object: " + path);
        }
        String canonicalPath = node.path() != null ? node.path() : path;
        return toDefinition(canonicalPath, node)
                .orElseThrow(() -> new IllegalArgumentException("Invalid event filter: " + path));
    }

    @Transactional
    public EventFilterDefinition upsert(EventFilterDefinition definition) {
        if (definition.filterId() == null || definition.filterId().isBlank()) {
            throw new IllegalArgumentException("filterId is required");
        }
        requireValidTimeWindow(definition.timeWindowMs());
        if (definition.eventNamePattern() != null && definition.eventNamePattern().isBlank()) {
            throw new IllegalArgumentException("eventNamePattern must not be blank");
        }
        if (definition.sourceObjectPathPattern() != null && definition.sourceObjectPathPattern().isBlank()) {
            throw new IllegalArgumentException("sourceObjectPathPattern must not be blank");
        }
        validateSeverity(definition.minSeverity(), definition.maxSeverity());
        requireReadableExpression(definition.filterExpression());
        ensureCatalog();
        String path = pathForFilterId(definition.filterId());
        PlatformObject node = objectManager.tree().findByPath(path).orElse(null);
        if (node == null) {
            node = objectManager.create(
                    EVENT_FILTERS_ROOT,
                    sanitizeNodeName(definition.filterId()),
                    ObjectType.EVENT_FILTER,
                    definition.displayName() != null && !definition.displayName().isBlank()
                            ? definition.displayName()
                            : definition.filterId(),
                    definition.description() != null ? definition.description() : "Event filter " + definition.filterId(),
                    null
            );
        } else {
            objectManager.reconcileType(node.path() != null ? node.path() : path, ObjectType.EVENT_FILTER);
        }
        String canonicalPath = node != null && node.path() != null ? node.path() : path;
        ensureStructure(canonicalPath);
        setString(canonicalPath, "filterId", definition.filterId());
        setString(canonicalPath, "eventNamePattern",
                definition.eventNamePattern() != null ? definition.eventNamePattern() : "*");
        setString(canonicalPath, "sourceObjectPathPattern",
                definition.sourceObjectPathPattern() != null ? definition.sourceObjectPathPattern() : "root.platform.**");
        setInteger(canonicalPath, "minSeverity", definition.minSeverity());
        setInteger(canonicalPath, "maxSeverity", definition.maxSeverity());
        setInteger(canonicalPath, "timeWindowMs", definition.timeWindowMs());
        setString(canonicalPath, "filterExpression",
                definition.filterExpression() != null ? definition.filterExpression() : "");
        setBoolean(canonicalPath, "enabled", definition.enabled());
        return getByPath(canonicalPath);
    }

    /**
     * Direct variable write. Upsert validates the same fields and then stores them itself.
     * A blank {@code eventNamePattern} or {@code sourceObjectPathPattern} is rejected, including a string of spaces,
     * {@code null}, or a non-string value.
     * {@code minSeverity} and {@code maxSeverity} use the stored other bound, so a write cannot
     * leave a value outside 0..100 or a minimum above the maximum.
     */
    public void validateExternalVariable(PlatformObject node, String name, DataRecord value) {
        if (node == null
                || node.type() != ObjectType.EVENT_FILTER
                || value == null
                || value.rowCount() == 0) {
            return;
        }
        Object raw = value.firstRow().get("value");
        switch (name) {
            case "filterExpression" -> {
                if (raw instanceof String text) {
                    requireReadableExpression(text);
                }
            }
            case "timeWindowMs" -> {
                Long window = readWindow(raw);
                if (window != null) {
                    requireValidTimeWindow(window);
                }
            }
            case "eventNamePattern", "sourceObjectPathPattern" -> {
                if (!(raw instanceof String text) || text.isBlank()) {
                    throw new IllegalArgumentException(name + " must not be blank");
                }
            }
            case "minSeverity", "maxSeverity" -> {
                Long severity = readWindow(raw);
                if (severity == null) {
                    return;
                }
                long min = "minSeverity".equals(name) ? severity : readLong(node, "minSeverity").orElse(0L);
                long max = "maxSeverity".equals(name) ? severity : readLong(node, "maxSeverity").orElse(100L);
                validateSeverity(min, max);
            }
            default -> {
            }
        }
    }

    private void requireReadableExpression(String expression) {
        try {
            eventFilterMatcher.validateExpression(expression);
        } catch (ExpressionException ex) {
            throw new IllegalArgumentException("filterExpression: " + ex.getMessage(), ex);
        }
    }

    private static void requireValidTimeWindow(long timeWindowMs) {
        if (timeWindowMs < 0) {
            throw new IllegalArgumentException("timeWindowMs must not be negative");
        }
        if (timeWindowMs > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("timeWindowMs must not exceed " + Integer.MAX_VALUE);
        }
    }

    private static Long readWindow(Object raw) {
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw instanceof String text && !text.isBlank()) {
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        return null;
    }

    @Transactional
    public void delete(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.EVENT_FILTER) {
            throw new IllegalArgumentException("Not an event filter object: " + path);
        }
        objectManager.delete(node.path() != null ? node.path() : path);
    }

    private static void validateSeverity(long minSeverity, long maxSeverity) {
        if (minSeverity < 0 || minSeverity > 100) {
            throw new IllegalArgumentException("minSeverity must be between 0 and 100");
        }
        if (maxSeverity < 0 || maxSeverity > 100) {
            throw new IllegalArgumentException("maxSeverity must be between 0 and 100");
        }
        if (minSeverity > maxSeverity) {
            throw new IllegalArgumentException("minSeverity must not be greater than maxSeverity");
        }
    }

    public String pathForFilterId(String filterId) {
        return EVENT_FILTERS_ROOT + "." + sanitizeNodeName(filterId);
    }

    public static String sanitizeNodeName(String name) {
        if (name == null || name.isBlank()) {
            return "filter";
        }
        String sanitized = name.replaceAll("[^a-zA-Z0-9_-]", "_");
        if (sanitized.isEmpty()) {
            return "filter";
        }
        if (Character.isDigit(sanitized.charAt(0))) {
            return "f_" + sanitized;
        }
        return sanitized;
    }

    private void ensureStructure(String path) {
        structureService.ensureEventFilterStructure(path);
    }

    private Optional<EventFilterDefinition> toDefinition(String path, PlatformObject node) {
        String filterId = readString(node, "filterId").orElse(path.substring(path.lastIndexOf('.') + 1));
        return Optional.of(new EventFilterDefinition(
                path,
                filterId,
                node.displayName(),
                node.description(),
                readString(node, "eventNamePattern").orElse("*"),
                readString(node, "sourceObjectPathPattern").orElse("root.platform.**"),
                readLong(node, "minSeverity").orElse(0L),
                readLong(node, "maxSeverity").orElse(100L),
                readLong(node, "timeWindowMs").orElse(0L),
                readString(node, "filterExpression").orElse(""),
                readBoolean(node, "enabled").orElse(true)
        ));
    }

    private void setString(String path, String variable, String value) {
        objectManager.setVariableValue(path, variable, DataRecord.single(STRING_SCHEMA, Map.of("value", value != null ? value : "")));
    }

    private void setInteger(String path, String variable, long value) {
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(variable + " must fit in an integer");
        }
        objectManager.setVariableValue(
                path,
                variable,
                DataRecord.single(INTEGER_SCHEMA, Map.of("value", (int) value))
        );
    }

    private void setBoolean(String path, String variable, boolean value) {
        objectManager.setVariableValue(path, variable, DataRecord.single(BOOLEAN_SCHEMA, Map.of("value", value)));
    }

    private static Optional<String> readString(PlatformObject node, String name) {
        return node.getVariable(name).flatMap(Variable::value).map(r -> String.valueOf(r.firstRow().get("value")));
    }

    private static Optional<Boolean> readBoolean(PlatformObject node, String name) {
        return node.getVariable(name).flatMap(Variable::value).map(r -> {
            Object v = r.firstRow().get("value");
            return v instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(v));
        });
    }

    private static Optional<Long> readLong(PlatformObject node, String name) {
        return node.getVariable(name).flatMap(Variable::value).map(r -> {
            Object v = r.firstRow().get("value");
            if (v instanceof Number n) {
                return n.longValue();
            }
            return Long.parseLong(String.valueOf(v));
        });
    }

    public record EventFilterDefinition(
            String path,
            String filterId,
            String displayName,
            String description,
            String eventNamePattern,
            String sourceObjectPathPattern,
            long minSeverity,
            long maxSeverity,
            long timeWindowMs,
            String filterExpression,
            boolean enabled
    ) {
    }
}
