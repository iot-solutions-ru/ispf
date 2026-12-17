package com.ispf.server.report;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.FieldDefinition;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.Variable;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.security.acl.VariableMemberAccessService;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Row source for {@code tree-variables} reports: walks DEVICE objects matching a path pattern and
 * flattens one variable of each into report rows (a RECORD_LIST field expands to one row per item).
 * Interactive MEMBER runs omit devices / variables the caller cannot read (BL-154).
 */
@Component
public class TreeVariablesReportRows {

    private final ObjectManager objectManager;
    private final VariableMemberAccessService variableMemberAccessService;

    public TreeVariablesReportRows(
            ObjectManager objectManager,
            VariableMemberAccessService variableMemberAccessService
    ) {
        this.objectManager = objectManager;
        this.variableMemberAccessService = variableMemberAccessService;
    }

    record Page(List<Map<String, Object>> rows, boolean truncated) {}

    Page collect(String devicePathPattern, String variableName, int maxRows) {
        return collect(devicePathPattern, variableName, maxRows, ignored -> {});
    }

    Page collect(String devicePathPattern, String variableName, int maxRows,
                 java.util.function.Consumer<String> source) {
        if (maxRows < 1) throw new IllegalArgumentException("Positive row limit required");
        if (devicePathPattern == null || devicePathPattern.isBlank()) {
            throw new IllegalArgumentException("Report devicePathPattern is required for tree-variables reports");
        }
        if (variableName == null || variableName.isBlank()) {
            throw new IllegalArgumentException("Report variableName is required for tree-variables reports");
        }

        Authentication memberAuthentication = VariableAclRequestContext.isMemberEnforced()
                ? VariableAclRequestContext.requireAuthentication() : null;
        Predicate<String> matches = pathMatcher(devicePathPattern);
        List<Map<String, Object>> rows = new ArrayList<>();
        objectManager.tree().visitVisibleWhile(node -> {
            if (node.type() != ObjectType.DEVICE || !matches.test(node.path())) return true;
            if (memberAuthentication != null
                    && !variableMemberAccessService.canRead(node.path(), variableName, memberAuthentication)) {
                return true;
            }
            int before = rows.size();
            node.getVariable(variableName).flatMap(Variable::value).ifPresent(record ->
                    flattenVariableToRows(node.path(), record, rows, maxRows));
            if (rows.size() > before && before < maxRows) source.accept(node.path());
            return rows.size() <= maxRows;
        });
        boolean truncated = rows.size() > maxRows;
        if (truncated) rows.removeLast();
        return new Page(rows, truncated);
    }

    /** Exact path, path prefix, or glob with {@code *}. */
    static boolean matchesDevicePathPattern(String path, String pattern) {
        if (path == null || pattern == null || pattern.isBlank()) {
            return false;
        }
        if (!ObjectTreeTenantContext.isCanonicalVisible(path)) {
            return false;
        }
        return pathMatcher(pattern).test(path);
    }

    private static Predicate<String> pathMatcher(String pattern) {
        String canonicalPattern = ObjectTreeTenantContext.canonicalizePattern(pattern);
        if (canonicalPattern.indexOf('/') >= 0
                || canonicalPattern.indexOf('\\') >= 0
                || canonicalPattern.indexOf('\0') >= 0) {
            return ignored -> false;
        }
        for (String segment : canonicalPattern.split("\\.", -1)) {
            if (".".equals(segment) || "..".equals(segment)) {
                return ignored -> false;
            }
        }
        if (canonicalPattern.contains("*")) {
            String regex = "^" + canonicalPattern.replace(".", "\\.").replace("*", ".*") + "$";
            // The predicate is local to one synchronous traversal.
            var matcher = Pattern.compile(regex).matcher("");
            return path -> matcher.reset(path).matches();
        }
        return path -> path.startsWith(canonicalPattern);
    }

    private static void flattenVariableToRows(
            String devicePath,
            DataRecord record,
            List<Map<String, Object>> rows,
            int maxRows
    ) {
        Optional<String> listField = record.schema().fields().stream()
                .filter(field -> field.type() == FieldType.RECORD_LIST)
                .map(FieldDefinition::name)
                .findFirst();
        if (listField.isPresent() && record.rowCount() > 0) {
            Object tableRowsObject = record.firstRow().get(listField.get());
            if (tableRowsObject instanceof List<?> tableRows) {
                for (Object rowObject : tableRows) {
                    if (rowObject instanceof Map<?, ?> row) {
                        rows.add(treeVariableRow(devicePath, row));
                        if (rows.size() > maxRows) return;
                    }
                }
                return;
            }
        }
        for (Map<String, Object> row : record.rows()) {
            rows.add(treeVariableRow(devicePath, row));
            if (rows.size() > maxRows) return;
        }
    }

    private static Map<String, Object> treeVariableRow(String devicePath, Map<?, ?> row) {
        Map<String, Object> mapped = new LinkedHashMap<>();
        mapped.put("devicepath", devicePath);
        for (Map.Entry<?, ?> entry : row.entrySet()) {
            if (entry.getKey() != null) {
                mapped.put(entry.getKey().toString(), entry.getValue());
            }
        }
        return mapped;
    }
}
