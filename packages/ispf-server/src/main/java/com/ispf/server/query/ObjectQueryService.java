package com.ispf.server.query;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.core.ref.PlatformRef;
import com.ispf.core.ref.PlatformRefKind;
import com.ispf.core.ref.PlatformRefParser;
import com.ispf.expression.ExpressionEngine;
import com.ispf.expression.ExpressionException;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.query.oq.ObjectQueryAggregateSpec;
import com.ispf.server.query.oq.ObjectQueryExpandSpec;
import com.ispf.server.query.oq.ObjectQueryFieldSpec;
import com.ispf.server.query.oq.ObjectQueryFromSpec;
import com.ispf.server.query.oq.ObjectQueryJoinSpec;
import com.ispf.server.query.oq.ObjectQueryOrderSpec;
import com.ispf.server.query.oq.ObjectQueryRefTemplate;
import com.ispf.server.query.oq.ObjectQueryResult;
import com.ispf.server.query.oq.ObjectQuerySpec;
import com.ispf.server.ref.PlatformRefExecutor;
import com.ispf.server.ref.PlatformRefResolver;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.security.acl.VariableMemberAccessService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

import java.util.Locale;
@Service
public class ObjectQueryService {

    private static final Object OMIT_FIELD = new Object();

    private final ObjectManager objectManager;
    private final PlatformRefExecutor platformRefExecutor;
    private final com.ispf.server.query.oq.ObjectQueryJoinResolver joinResolver;
    private final ObjectQueryHistorianColumnResolver historianColumnResolver;
    private final VariableMemberAccessService variableMemberAccessService;
    private final ExpressionEngine expressionEngine = new ExpressionEngine();

    public ObjectQueryService(
            ObjectManager objectManager,
            PlatformRefExecutor platformRefExecutor,
            com.ispf.server.query.oq.ObjectQueryJoinResolver joinResolver,
            ObjectQueryHistorianColumnResolver historianColumnResolver,
            VariableMemberAccessService variableMemberAccessService
    ) {
        this.objectManager = objectManager;
        this.platformRefExecutor = platformRefExecutor;
        this.joinResolver = joinResolver;
        this.historianColumnResolver = historianColumnResolver;
        this.variableMemberAccessService = variableMemberAccessService;
    }

    public ObjectQueryResult execute(ObjectQuerySpec spec, String ruleObjectPath) {
        List<Map<String, Object>> matched = executeMatchedRows(spec, ruleObjectPath);
        int total = matched.size();
        List<Map<String, Object>> page = paginate(matched, spec.limit(), spec.offset());
        boolean truncated = page.size() < total;
        return new ObjectQueryResult(List.copyOf(page), total, truncated);
    }

    public Object executeAggregate(ObjectQuerySpec spec, String aggregate, String field, String ruleObjectPath) {
        List<Map<String, Object>> rows = executeMatchedRows(spec, ruleObjectPath);
        String fn = aggregate != null ? aggregate.trim().toLowerCase(Locale.ROOT) : "count";
        return switch (fn) {
            case "count" -> rows.size();
            case "sum" -> sumField(rows, requireField(field));
            case "avg" -> avgField(rows, requireField(field));
            case "min" -> minField(rows, requireField(field));
            case "max" -> maxField(rows, requireField(field));
            case "first" -> firstField(rows, requireField(field));
            default -> throw new IllegalArgumentException("Unsupported OQ aggregate: " + aggregate);
        };
    }

    private List<Map<String, Object>> executeMatchedRows(ObjectQuerySpec spec, String ruleObjectPath) {
        if (spec == null || spec.from() == null) {
            throw new IllegalArgumentException("OQ spec requires from");
        }
        ObjectQueryFromSpec from = spec.from();
        String pattern = from.sourcePathPattern();
        if (pattern == null || pattern.isBlank()) {
            throw new IllegalArgumentException("from.sourcePathPattern is required");
        }
        String drivingAlias = from.aliasOrDefault();
        Set<ObjectType> indexedTypes = parseObjectTypes(from.objectTypes());
        if (from.objectTypes() != null && !from.objectTypes().isEmpty() && indexedTypes.isEmpty()) {
            return List.of();
        }
        String prefix = ObjectPathPattern.staticPrefix(pattern);
        List<PlatformObject> candidates = objectManager.tree().findCandidates(prefix, indexedTypes);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (PlatformObject node : candidates) {
            if (!ObjectPathPattern.matches(node.path(), pattern)) {
                continue;
            }
            if (!matchesObjectTypes(node, from.objectTypes())) {
                continue;
            }
            if (!matchesTemplateId(node, from.templateId())) {
                continue;
            }
            PlatformObject queryNode = readableVariablesOnly(node);
            if (!passesFilter(from.filter(), queryNode)) {
                continue;
            }
            if (from.expand() != null) {
                rows.addAll(expandRows(queryNode, from.expand(), drivingAlias, spec, ruleObjectPath));
            } else {
                rows.add(buildProjectedRow(queryNode, null, drivingAlias, spec, ruleObjectPath));
            }
        }
        rows = applyGroupBy(rows, spec);
        rows = applyHaving(rows, spec.having());
        return sortRows(rows, spec.orderBy());
    }

    private List<Map<String, Object>> expandRows(
            PlatformObject node,
            ObjectQueryExpandSpec expand,
            String drivingAlias,
            ObjectQuerySpec spec,
            String ruleObjectPath
    ) {
        List<Map<String, Object>> expanded = new ArrayList<>();
        Optional<Variable> variable = node.getVariable(expand.variable());
        if (variable.isEmpty()) {
            return expanded;
        }
        Optional<DataRecord> record = variable.get().value();
        if (record.isEmpty() || record.get().rowCount() == 0) {
            return expanded;
        }
        for (Map<String, Object> recordRow : record.get().rows()) {
            if (!passesExpandFilter(expand.filter(), recordRow)) {
                continue;
            }
            expanded.add(buildProjectedRow(node, recordRow, drivingAlias, spec, ruleObjectPath));
        }
        return expanded;
    }

    private Map<String, Object> buildProjectedRow(
            PlatformObject drivingNode,
            Map<String, Object> recordRow,
            String drivingAlias,
            ObjectQuerySpec spec,
            String ruleObjectPath
    ) {
        Map<String, String> aliasPaths = new LinkedHashMap<>();
        aliasPaths.put(drivingAlias, drivingNode.path());
        for (ObjectQueryJoinSpec join : spec.joinsOrEmpty()) {
            if (join.alias() == null || join.alias().isBlank()) {
                continue;
            }
            String joinType = join.type() != null ? join.type().trim().toLowerCase(Locale.ROOT) : "left";
            Optional<String> joinedPath = joinResolver.resolveJoin(join, aliasPaths, drivingAlias, ruleObjectPath);
            if (joinedPath.isPresent()) {
                aliasPaths.put(join.alias(), joinedPath.get());
            } else if ("inner".equals(joinType)) {
                return Map.of();
            }
        }
        if (aliasPaths.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> projected = new LinkedHashMap<>();
        projected.put("_devicePath", drivingNode.path());
        if (recordRow != null && spec.from().expand() != null) {
            String rowKeyField = spec.from().expand().rowKey();
            Object rowKey = rowKeyField != null ? recordRow.get(rowKeyField) : null;
            projected.put("_rowKey", rowKey != null ? drivingNode.path() + "#" + rowKey : drivingNode.path());
        } else {
            projected.put("_rowKey", drivingNode.path());
        }
        for (ObjectQueryFieldSpec field : spec.fieldsOrEmpty()) {
            Object value = resolveFieldValue(
                    field,
                    aliasPaths,
                    recordRow,
                    ruleObjectPath,
                    drivingNode,
                    projected
            );
            // Sentinel identity: OMIT_FIELD marks "do not project this key".
            @SuppressWarnings("ReferenceEquality")
            boolean omit = value == OMIT_FIELD;
            if (!omit) {
                projected.put(field.name(), value);
            }
        }
        return projected;
    }

    private Object resolveFieldValue(
            ObjectQueryFieldSpec field,
            Map<String, String> aliasPaths,
            Map<String, Object> recordRow,
            String ruleObjectPath,
            PlatformObject drivingNode,
            Map<String, Object> projectedRow
    ) {
        if (field.historianFn() != null && !field.historianFn().isBlank() && field.ref() != null && !field.ref().isBlank()) {
            String resolvedRef = ObjectQueryRefTemplate.substitute(field.ref(), aliasPaths, recordRow);
            try {
                PlatformRef ref = PlatformRefResolver.resolve(
                        PlatformRefParser.parse(resolvedRef),
                        ruleObjectPath
                );
                if (!canRead(ref)) {
                    return OMIT_FIELD;
                }
                return historianColumnResolver.resolve(field.historianFn(), field.historianWindow(), ref);
            } catch (ResponseStatusException ex) {
                // Member ACL denial omits the column; any other historian failure must surface.
                if (VariableAclRequestContext.isMemberEnforced()
                        && ex.getStatusCode().value() == 403) {
                    return OMIT_FIELD;
                }
                throw ex;
            }
        }
        if (field.ref() != null && !field.ref().isBlank()) {
            if (recordRow != null && ObjectQueryRefTemplate.isRowFieldRef(field.ref())) {
                String rowField = ObjectQueryRefTemplate.rowFieldName(field.ref());
                return recordRow.get(rowField);
            }
            String resolvedRef = ObjectQueryRefTemplate.substitute(field.ref(), aliasPaths, recordRow);
            PlatformRef ref = PlatformRefResolver.resolve(
                    PlatformRefParser.parse(resolvedRef),
                    ruleObjectPath
            );
            if (!canRead(ref)) {
                return OMIT_FIELD;
            }
            return platformRefExecutor.read(ref, ruleObjectPath).orElse(null);
        }
        if (field.expression() != null && !field.expression().isBlank()) {
            Map<String, Object> context = new LinkedHashMap<>(projectedRow);
            if (recordRow != null) {
                context.put("row", recordRow);
            }
            try {
                return expressionEngine.evaluate(field.expression(), drivingNode, context);
            } catch (RuntimeException ex) {
                if (VariableAclRequestContext.isMemberEnforced()
                        && shouldOmitExpressionFieldUnderMemberAcl(ex)) {
                    return OMIT_FIELD;
                }
                throw ex;
            }
        }
        String source = field.source();
        String alias = field.alias() != null && !field.alias().isBlank() ? field.alias() : aliasPaths.keySet().iterator().next();
        String objectPath = aliasPaths.get(alias);
        if (objectPath == null) {
            return null;
        }
        PlatformObject node = objectManager.tree().findByPath(objectPath).orElse(null);
        if (node == null) {
            return null;
        }
        if (source == null || source.isBlank() || "path".equals(source)) {
            return node.path();
        }
        if ("type".equals(source)) {
            return node.type().name();
        }
        if ("displayName".equals(source)) {
            return node.displayName();
        }
        if ("description".equals(source)) {
            return node.description();
        }
        if ("variables".equalsIgnoreCase(source)) {
            return readableVariableNames(node);
        }
        Optional<Variable> variable = node.getVariable(source);
        if (variable.isPresent() && !canRead(node.path(), variable.get().name())) {
            return OMIT_FIELD;
        }
        return variable
                .flatMap(Variable::value)
                .map(record -> record.rowCount() > 0 ? record.firstRow() : Map.of())
                .orElse(null);
    }

    private PlatformObject readableVariablesOnly(PlatformObject node) {
        if (!VariableAclRequestContext.isMemberEnforced()) {
            return node;
        }
        PlatformObject readable = new PlatformObject(
                node.id(),
                node.path(),
                node.type(),
                node.displayName(),
                node.description(),
                node.templateId().orElse(null),
                node.sortOrder()
        );
        variableMemberAccessService.filterReadable(
                node.path(),
                node.variables().values(),
                VariableAclRequestContext.requireAuthentication()
        ).forEach(readable::addVariable);
        return readable;
    }

    private List<String> readableVariableNames(PlatformObject node) {
        if (!VariableAclRequestContext.isMemberEnforced()) {
            return node.variables().keySet().stream().sorted().toList();
        }
        return variableMemberAccessService.filterReadable(
                        node.path(),
                        node.variables().values(),
                        VariableAclRequestContext.requireAuthentication()
                ).stream()
                .map(Variable::name)
                .sorted()
                .toList();
    }

    private boolean canRead(PlatformRef ref) {
        return ref != null
                && ref.kind() == PlatformRefKind.VARIABLE
                && canRead(ref.object(), ref.name());
    }

    private boolean canRead(String objectPath, String variableName) {
        if (!VariableAclRequestContext.isMemberEnforced()) {
            return true;
        }
        return variableMemberAccessService.canRead(
                objectPath,
                variableName,
                VariableAclRequestContext.requireAuthentication()
        );
    }

    private boolean passesFilter(String filterExpression, PlatformObject node) {
        if (filterExpression == null || filterExpression.isBlank()) {
            return true;
        }
        try {
            Object result = expressionEngine.evaluate(filterExpression, node);
            return !(result instanceof Boolean bool) || bool;
        } catch (RuntimeException ex) {
            if (VariableAclRequestContext.isMemberEnforced()) {
                return false;
            }
            throw ex;
        }
    }

    private boolean passesExpandFilter(String filterExpression, Map<String, Object> recordRow) {
        if (filterExpression == null || filterExpression.isBlank()) {
            return true;
        }
        Map<String, Object> context = Map.of("row", recordRow);
        Object result = expressionEngine.evaluate(filterExpression, null, context);
        return !(result instanceof Boolean bool) || bool;
    }

    private static boolean matchesObjectTypes(PlatformObject node, Set<String> objectTypes) {
        if (objectTypes == null || objectTypes.isEmpty()) {
            return true;
        }
        return objectTypes.contains(node.type().name());
    }

    private static boolean matchesTemplateId(PlatformObject node, String templateId) {
        if (templateId == null || templateId.isBlank()) {
            return true;
        }
        return node.templateId().map(templateId::equals).orElse(false);
    }

    static Set<ObjectType> parseObjectTypes(Set<String> rawTypes) {
        if (rawTypes == null || rawTypes.isEmpty()) {
            return Set.of();
        }
        EnumSet<ObjectType> resolved = EnumSet.noneOf(ObjectType.class);
        for (String raw : rawTypes) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            try {
                resolved.add(ObjectType.valueOf(raw.trim()));
            } catch (IllegalArgumentException ignored) {
                // Unknown type name cannot match any ObjectType enum constant.
            }
        }
        return resolved;
    }

    private static final List<ObjectQueryAggregateSpec> DEFAULT_GROUP_BY_AGGREGATES = List.of(
            new ObjectQueryAggregateSpec("rowCount", "count", null, null)
    );

    private List<Map<String, Object>> applyGroupBy(List<Map<String, Object>> rows, ObjectQuerySpec spec) {
        List<String> groupBy = spec.groupBy();
        if (groupBy == null || groupBy.isEmpty()) {
            return rows;
        }
        List<ObjectQueryAggregateSpec> aggregates = spec.aggregates();
        if (aggregates == null || aggregates.isEmpty()) {
            aggregates = DEFAULT_GROUP_BY_AGGREGATES;
        }
        Map<String, List<Map<String, Object>>> groups = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            if (row.isEmpty()) {
                continue;
            }
            String key = groupKey(row, groupBy);
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row);
        }
        List<Map<String, Object>> grouped = new ArrayList<>();
        for (List<Map<String, Object>> bucket : groups.values()) {
            if (bucket.isEmpty()) {
                continue;
            }
            Map<String, Object> out = new LinkedHashMap<>();
            Map<String, Object> sample = bucket.getFirst();
            for (String field : groupBy) {
                out.put(field, sample.get(field));
            }
            for (ObjectQueryAggregateSpec aggregate : aggregates) {
                String name = aggregate.name() != null && !aggregate.name().isBlank()
                        ? aggregate.name()
                        : aggregate.fn() + "_" + aggregate.field();
                out.put(name, aggregateBucket(bucket, aggregate));
            }
            grouped.add(out);
        }
        return grouped;
    }

    private static String groupKey(Map<String, Object> row, List<String> groupBy) {
        StringBuilder key = new StringBuilder();
        for (String field : groupBy) {
            if (!key.isEmpty()) {
                key.append('\u0001');
            }
            key.append(String.valueOf(row.get(field)));
        }
        return key.toString();
    }

    private static Object aggregateBucket(List<Map<String, Object>> bucket, ObjectQueryAggregateSpec aggregate) {
        String fn = aggregate.fn() != null ? aggregate.fn().trim().toLowerCase(Locale.ROOT) : "count";
        String field = aggregate.field();
        return switch (fn) {
            case "count" -> bucket.size();
            case "sum" -> sumField(bucket, requireField(field));
            case "avg" -> avgField(bucket, requireField(field));
            case "min" -> minField(bucket, requireField(field));
            case "max" -> maxField(bucket, requireField(field));
            case "first" -> firstField(bucket, requireField(field));
            default -> throw new IllegalArgumentException("Unsupported OQ group aggregate: " + aggregate.fn());
        };
    }

    private static Map<String, Object> normalizeHavingRow(Map<String, Object> row) {
        Map<String, Object> normalized = LinkedHashMap.newLinkedHashMap(row.size());
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Number number) {
                normalized.put(entry.getKey(), number.doubleValue());
            } else {
                normalized.put(entry.getKey(), value);
            }
        }
        return normalized;
    }

    private List<Map<String, Object>> applyHaving(List<Map<String, Object>> rows, String having) {
        if (having == null || having.isBlank()) {
            return rows.stream().filter(row -> !row.isEmpty()).toList();
        }
        List<Map<String, Object>> filtered = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            if (row.isEmpty()) {
                continue;
            }
            try {
                Object result = expressionEngine.evaluate(having, null, normalizeHavingRow(row));
                if (result instanceof Boolean bool) {
                    if (bool) {
                        filtered.add(row);
                    }
                } else {
                    throw new IllegalArgumentException(
                            "HAVING expression must yield boolean: " + having
                                    + " (got " + (result == null ? "null" : result.getClass().getSimpleName()) + ")"
                    );
                }
            } catch (RuntimeException ex) {
                if (!shouldSkipHavingRowUnderMemberAcl(ex)) {
                    throw ex;
                }
            }
        }
        return filtered;
    }

    private List<Map<String, Object>> sortRows(List<Map<String, Object>> rows, List<ObjectQueryOrderSpec> orderBy) {
        if (orderBy == null || orderBy.isEmpty()) {
            return rows;
        }
        Comparator<Map<String, Object>> comparator = null;
        for (ObjectQueryOrderSpec order : orderBy) {
            if (order.field() == null) {
                continue;
            }
        String orderField = order.field();
        Comparator<Map<String, Object>> next = (left, right) -> compareValues(
                left.get(orderField),
                right.get(orderField),
                orderField
        );
            if ("desc".equalsIgnoreCase(order.dir())) {
                next = next.reversed();
            }
            comparator = comparator == null ? next : comparator.thenComparing(next);
        }
        if (comparator == null) {
            return rows;
        }
        List<Map<String, Object>> sorted = new ArrayList<>(rows);
        sorted.sort(comparator);
        return sorted;
    }

    private static List<Map<String, Object>> paginate(List<Map<String, Object>> rows, Integer limit, Integer offset) {
        int start = offset != null && offset > 0 ? offset : 0;
        int end = limit != null && limit >= 0 ? Math.min(start + limit, rows.size()) : rows.size();
        if (start >= rows.size()) {
            return List.of();
        }
        return rows.subList(start, end);
    }

    private static String requireField(String field) {
        if (field == null || field.isBlank()) {
            throw new IllegalArgumentException("OQ aggregate requires field name");
        }
        return field;
    }

    private static double sumField(List<Map<String, Object>> rows, String field) {
        double sum = 0;
        for (double value : numericValues(rows, field)) {
            sum += value;
        }
        return sum;
    }

    private static double avgField(List<Map<String, Object>> rows, String field) {
        List<Double> values = numericValues(rows, field);
        if (values.isEmpty()) {
            throw noNumericValues("avg", field);
        }
        double sum = 0;
        for (double value : values) {
            sum += value;
        }
        return sum / values.size();
    }

    private static double minField(List<Map<String, Object>> rows, String field) {
        return numericValues(rows, field).stream()
                .mapToDouble(Double::doubleValue)
                .min()
                .orElseThrow(() -> noNumericValues("min", field));
    }

    private static double maxField(List<Map<String, Object>> rows, String field) {
        return numericValues(rows, field).stream()
                .mapToDouble(Double::doubleValue)
                .max()
                .orElseThrow(() -> noNumericValues("max", field));
    }

    private static List<Double> numericValues(List<Map<String, Object>> rows, String field) {
        List<Double> values = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            numericCell(row.get(field), field).ifPresent(values::add);
        }
        return values;
    }

    private static IllegalStateException noNumericValues(String aggregate, String field) {
        return new IllegalStateException(
                "Object query " + aggregate + " has no numeric values for field " + field
        );
    }

    /**
     * Blank cells ({@code null}, empty or whitespace-only text) are skipped.
     * A real numeric zero is kept. Anything else is an error, not a silent zero.
     */
    private static OptionalDouble numericCell(Object value, String field) {
        if (value == null) {
            return OptionalDouble.empty();
        }
        if (value instanceof Number number) {
            double parsed = number.doubleValue();
            if (!Double.isFinite(parsed)) {
                throw new IllegalArgumentException(
                        "Object query aggregate field is not a finite number: " + field + "=" + value
                );
            }
            return OptionalDouble.of(parsed);
        }
        if (value instanceof CharSequence || value instanceof Character) {
            String text = String.valueOf(value).trim();
            if (text.isEmpty()) {
                return OptionalDouble.empty();
            }
            try {
                double parsed = Double.parseDouble(text);
                if (!Double.isFinite(parsed)) {
                    throw new IllegalArgumentException(
                            "Object query aggregate field is not a finite number: " + field + "=" + text
                    );
                }
                return OptionalDouble.of(parsed);
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException(
                        "Object query aggregate field is not a number: " + field + "=" + text,
                        ex
                );
            }
        }
        throw new IllegalArgumentException(
                "Object query aggregate field is not a number: " + field + "=" + value
        );
    }

    private static Object firstField(List<Map<String, Object>> rows, String field) {
        if (rows.isEmpty()) {
            return null;
        }
        return rows.get(0).get(field);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int compareValues(Object left, Object right, String fieldName) {
        if (left == null && right == null) {
            return 0;
        }
        if (left == null) {
            return 1;
        }
        if (right == null) {
            return -1;
        }
        if (left instanceof Comparable comparable) {
            try {
                return comparable.compareTo(right);
            } catch (ClassCastException ex) {
                throw incompatibleOrderTypes(fieldName, left, right, ex);
            }
        }
        if (!left.getClass().equals(right.getClass())) {
            throw incompatibleOrderTypes(fieldName, left, right, null);
        }
        return String.valueOf(left).compareToIgnoreCase(String.valueOf(right));
    }

    private static IllegalArgumentException incompatibleOrderTypes(
            String fieldName,
            Object left,
            Object right,
            ClassCastException cause
    ) {
        String message = "Cannot order by field '" + fieldName + "': incompatible types "
                + typeLabel(left) + " and " + typeLabel(right);
        return cause == null ? new IllegalArgumentException(message) : new IllegalArgumentException(message, cause);
    }

    private static String typeLabel(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }

    /**
     * A non-boolean {@code having} result is a query error even under member ACL.
     * Skip the row only for an access denial: explicit 403, or evaluation failed
     * because a member-hidden field is absent from the row.
     */
    private static boolean shouldSkipHavingRowUnderMemberAcl(RuntimeException ex) {
        if (!VariableAclRequestContext.isMemberEnforced()) {
            return false;
        }
        if (containsResponseStatus(ex, HttpStatus.FORBIDDEN)) {
            return true;
        }
        if (ex instanceof ExpressionException expressionEx) {
            String message = expressionEx.getMessage();
            return message != null && message.startsWith("Evaluation failed:");
        }
        return false;
    }

    /**
     * Under member ACL the driving node omits unreadable variables ({@link #readableVariablesOnly}).
     * Field expressions that still touch hidden data fail at evaluation — omit the column.
     * Invalid expressions must fail the query.
     */
    private static boolean shouldOmitExpressionFieldUnderMemberAcl(RuntimeException ex) {
        if (containsResponseStatus(ex, HttpStatus.FORBIDDEN)) {
            return true;
        }
        if (ex instanceof ExpressionException expressionEx) {
            String message = expressionEx.getMessage();
            if (message != null && message.startsWith("Invalid expression:")) {
                return false;
            }
            if (message != null && message.startsWith("Evaluation failed:")) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsResponseStatus(Throwable ex, HttpStatus status) {
        for (Throwable current = ex; current != null; current = current.getCause()) {
            if (current instanceof ResponseStatusException rse
                    && rse.getStatusCode().value() == status.value()) {
                return true;
            }
        }
        return false;
    }
}
