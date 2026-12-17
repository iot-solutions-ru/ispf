package com.ispf.server.report;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.server.application.budget.ApplicationExecutionBudgets;
import com.ispf.server.application.data.ApplicationSqlSandbox;
import com.ispf.server.application.report.ApplicationReportStore;
import com.ispf.server.bootstrap.LabBlueprintBootstrap;
import com.ispf.server.datasource.DataSourceObjectService;
import com.ispf.server.datasource.DataSourcePathResolver;
import com.ispf.server.datasource.DataSourceSqlSession;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.time.PlatformCalendarParameterEnricher;
import com.ispf.server.plugin.blueprint.SystemObjectStructureService;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.springframework.jdbc.core.ArgumentPreparedStatementSetter;
import org.springframework.jdbc.core.ColumnMapRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import java.util.Locale;
@Service
public class ReportService {

    public static final String REPORTS_ROOT = "root.platform.reports";
    public static final String REPORT_TYPE_TREE_VARIABLES = LabBlueprintBootstrap.TREE_VARIABLES_REPORT_TYPE;

    private static final List<ReportColumn> DEFAULT_TREE_VARIABLE_COLUMNS = List.of(
            new ReportColumn("devicepath", "Device path"),
            new ReportColumn("int", "Int"),
            new ReportColumn("string", "String")
    );

    private static final DataSchema STRING_SCHEMA = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();

    private static final DataSchema INTEGER_SCHEMA = DataSchema.builder("integerValue")
            .field("value", FieldType.INTEGER)
            .build();

    private static final Set<String> EXTERNAL_REPORT_FIELDS = Set.of(
            "title",
            "columns",
            "parameters",
            "defaultParameters",
            "layout",
            "templateFormat",
            "dataSourcePath",
            "devicePathPattern",
            "variableName",
            "reportType"
    );

    private final ObjectManager objectManager;
    private final BlueprintRegistry blueprintRegistry;
    private final BlueprintEngine blueprintEngine;
    private final SystemObjectStructureService structureService;
    private final ApplicationSqlSandbox sqlSandbox;
    private final ApplicationReportStore reportStore;
    private final ReportTemplateStore templateStore;
    private final DataSourceSqlSession dataSourceSqlSession;
    private final DataSourcePathResolver dataSourcePathResolver;
    private final DataSourceObjectService dataSourceObjectService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final PlatformCalendarParameterEnricher calendarParameterEnricher;
    private final TenantLocalDataAccessGuard tenantLocalDataAccessGuard;
    private final TreeVariablesReportRows treeVariablesReportRows;
    private final ApplicationExecutionBudgets executionBudgets;

    public ReportService(
            ObjectManager objectManager,
            BlueprintRegistry blueprintRegistry,
            BlueprintEngine blueprintEngine,
            SystemObjectStructureService structureService,
            ApplicationSqlSandbox sqlSandbox,
            ApplicationReportStore reportStore,
            ReportTemplateStore templateStore,
            DataSourcePathResolver dataSourcePathResolver,
            DataSourceSqlSession dataSourceSqlSession,
            DataSourceObjectService dataSourceObjectService,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            PlatformCalendarParameterEnricher calendarParameterEnricher,
            TenantLocalDataAccessGuard tenantLocalDataAccessGuard,
            TreeVariablesReportRows treeVariablesReportRows,
            ApplicationExecutionBudgets executionBudgets
    ) {
        this.objectManager = objectManager;
        this.blueprintRegistry = blueprintRegistry;
        this.blueprintEngine = blueprintEngine;
        this.structureService = structureService;
        this.sqlSandbox = sqlSandbox;
        this.reportStore = reportStore;
        this.templateStore = templateStore;
        this.dataSourcePathResolver = dataSourcePathResolver;
        this.dataSourceSqlSession = dataSourceSqlSession;
        this.dataSourceObjectService = dataSourceObjectService;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.calendarParameterEnricher = calendarParameterEnricher;
        this.tenantLocalDataAccessGuard = tenantLocalDataAccessGuard;
        this.treeVariablesReportRows = treeVariablesReportRows;
        this.executionBudgets = executionBudgets;
    }

    public static String reportPath(String reportId) {
        return REPORTS_ROOT + "." + sanitizeReportNodeName(reportId);
    }

    /**
     * Maps legacy application-scoped report paths (pre tree-first) to {@link #REPORTS_ROOT}.
     * Example: {@code root.platform.applications.mini-tec.reports.tec-daily-energy}
     * → {@code root.platform.reports.tec-daily-energy}.
     */
    public static String resolveReportPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return rawPath;
        }
        String path = rawPath.trim();
        if (!path.startsWith("root.platform.applications.") || !path.contains(".reports.")) {
            return path;
        }
        int marker = path.indexOf(".reports.");
        String reportId = path.substring(marker + ".reports.".length());
        if (reportId.isBlank() || reportId.contains(".")) {
            return path;
        }
        return reportPath(reportId);
    }

    private static String resolvePath(String rawPath) {
        return resolveReportPath(rawPath);
    }

    private static String sanitizeReportNodeName(String name) {
        if (name == null || name.isBlank()) {
            return "node";
        }
        String sanitized = name.replaceAll("[^a-zA-Z0-9_-]", "_");
        if (sanitized.isEmpty()) {
            return "node";
        }
        if (Character.isDigit(sanitized.charAt(0))) {
            return "n_" + sanitized;
        }
        return sanitized;
    }

    public static String reportIdFromPath(String path) {
        return path.substring(path.lastIndexOf('.') + 1);
    }

    @Transactional
    public void ensureReportsCatalog() {
        ensureReportsCatalogInternal();
    }

    private void ensureReportsCatalogInternal() {
        if (objectManager.tree().findByPath(REPORTS_ROOT).isEmpty()) {
            objectManager.create(
                    "root.platform",
                    "reports",
                    ObjectType.REPORTS,
                    "Reports",
                    "SQL reports (tree-first)",
                    null
            );
        } else {
            objectManager.reconcileType(REPORTS_ROOT, ObjectType.REPORTS);
        }
    }

    @Transactional
    public void ensureReportStructure(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.REPORT) {
            throw new IllegalArgumentException("Not a report object: " + path);
        }
        String canonical = node.path() != null ? node.path() : path;
        structureService.ensureReportStructure(canonical);
    }

    @Transactional
    public void ensureTreeVariablesReportStructure(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.type() != ObjectType.REPORT) {
            throw new IllegalArgumentException("Not a report object: " + path);
        }
        if (node.getVariable("reportType").isPresent()) {
            return;
        }
        String canonical = node.path() != null ? node.path() : path;
        blueprintRegistry.findByName(LabBlueprintBootstrap.TREE_VARIABLES_REPORT_MODEL).ifPresent(model -> {
            blueprintEngine.applyBlueprint(model.id(), canonical);
            objectManager.persistNodeTree(canonical);
        });
    }

    @Transactional
    public void deploy(
            String dataSourcePath,
            String reportId,
            String title,
            String description,
            String query,
            List<String> parameters,
            List<ReportColumn> columns,
            Integer maxRows,
            Map<String, Object> defaultParameters
    ) {
        String resolvedTitle = requireReportTitle(title != null ? title : "");
        ReportSqlQuery.requireScalarDefaults(defaultParameters);
        List<String> parameterNames = requireParameterNames(parameters);
        requireColumnFields(columns);
        String resolvedDataSource = requireExistingDataSourceForSave(dataSourcePath);
        String normalizedQuery = ReportSqlQuery.validateSelectQuery(query);
        ensureReportsCatalogInternal();
        String canonical = ensureReportNode(reportPath(reportId), resolvedTitle, description, "report-v1");
        ensureReportStructure(canonical);
        saveDefinitionInternal(
                canonical,
                new ReportDefinition(
                        resolvedTitle,
                        resolvedDataSource,
                        normalizedQuery,
                        parameterNames != null ? parameterNames : List.of(),
                        columns != null ? columns : List.of(),
                        defaultParameters != null ? defaultParameters : Map.of(),
                        maxRows != null && maxRows > 0 ? maxRows : 1000,
                        30000,
                        ""
                )
        );
    }

    @Transactional
    public void deployTreeVariables(
            String reportId,
            String title,
            String description,
            String devicePathPattern,
            String variableName,
            List<ReportColumn> columns,
            Integer maxRows
    ) {
        String resolvedTitle = requireReportTitle(title != null ? title : "");
        requireColumnFields(columns);
        ensureReportsCatalogInternal();
        String canonical = ensureReportNode(
                reportPath(reportId), resolvedTitle, description, LabBlueprintBootstrap.TREE_VARIABLES_REPORT_MODEL);
        ensureTreeVariablesReportStructure(canonical);
        saveTreeVariablesDefinitionInternal(
                canonical,
                resolvedTitle,
                devicePathPattern,
                variableName,
                columns != null && !columns.isEmpty() ? columns : DEFAULT_TREE_VARIABLE_COLUMNS,
                maxRows != null && maxRows > 0 ? maxRows : 1000,
                30000,
                ""
        );
    }
    @Deprecated
    @Transactional
    public void deployLegacyApp(
            String appId,
            String reportId,
            String title,
            String description,
            String query,
            List<String> parameters,
            List<ReportColumn> columns,
            Integer maxRows,
            Map<String, Object> defaultParameters
    ) {
        String dataSourcePath = dataSourceObjectService.pathForNodeName(appId);
        dataSourceObjectService.ensureDataSource(appId, appId, inferSchemaForApp(appId), "Legacy app data source");
        deploy(dataSourcePath, reportId, title, description, query, parameters, columns, maxRows, defaultParameters);
    }

    public ReportView getReport(String path) {
        String resolved = resolvePath(path);
        PlatformObject node = objectManager.require(resolved);
        if (node.type() != ObjectType.REPORT) {
            throw new IllegalArgumentException("Not a report object: " + resolved);
        }
        String canonical = node.path() != null ? node.path() : resolved;
        return toView(canonical, node);
    }

    @Transactional
    public ReportView saveDefinition(String path, SaveReportDefinitionRequest request) {
        ReportView draft = prepareSql(path, request);
        validatePresentation(draft);
        ReportView current = getReport(draft.path());
        if (REPORT_TYPE_TREE_VARIABLES.equals(current.reportType())) {
            structureService.ensureSqlReportStructure(draft.path());
        }
        saveDefinitionInternal(draft.path(), new ReportDefinition(
                draft.title(), draft.dataSourcePath(), draft.query(), draft.parameters(), draft.columns(),
                draft.defaultParameters(), draft.maxRows(), draft.refreshIntervalMs(), draft.layout()));
        if (REPORT_TYPE_TREE_VARIABLES.equals(current.reportType())) {
            setString(draft.path(), "reportType", "");
        }
        return getReport(draft.path());
    }

    private void validatePresentation(ReportView draft) {
        ReportSummary.rule(objectMapper, draft);
        ReportPage.checkFields(ReportPage.read(objectMapper, draft.layout()), draft.columns());
        if (draft.strictTemplate()) {
            var template = templateStore.find(draft.path()).orElseThrow(
                    () -> new IllegalArgumentException("Report template changed. Reload the report."));
            PoiSpreadsheetTemplateEngine.validateFields(template.content(), draft.columns());
        }
    }

    private ReportView prepareSql(String path, SaveReportDefinitionRequest request) {
        String title = requireReportTitle(request.title());
        requireColumnFields(request.columns());
        List<String> parameterNames = requireParameterNames(request.parameters());
        ReportSqlQuery.requireScalarDefaults(request.defaultParameters());
        requirePositiveRefreshInterval(request.refreshIntervalMs());
        String resolved = resolvePath(path);
        PlatformObject node = objectManager.require(resolved);
        if (node.type() != ObjectType.REPORT) {
            throw new IllegalArgumentException("Not a report object: " + resolved);
        }
        String canonical = node.path() != null ? node.path() : resolved;
        String normalizedQuery = ReportSqlQuery.validateSelectQuery(request.query());
        ReportView current = toView(canonical, node);
        String dataSourcePath = requireExistingDataSourceForSave(resolveDataSourcePathForSave(request, current));
        int maxRows = request.maxRows() != null ? request.maxRows() : current.maxRows();
        requirePositiveMaxRows(maxRows);
        return new ReportView(canonical, title != null ? title : current.title(),
                dataSourcePath, "", normalizedQuery, "", "", "",
                parameterNames != null ? parameterNames : current.parameters(),
                request.columns() != null ? request.columns() : current.columns(),
                request.defaultParameters() != null ? request.defaultParameters() : current.defaultParameters(),
                maxRows,
                request.refreshIntervalMs() != null ? request.refreshIntervalMs() : current.refreshIntervalMs(),
                current.templateFormat(), request.layout() != null ? request.layout() : current.layout(),
                current.hasTemplate(), current.strictTemplate()
        );
    }

    @Transactional
    public ReportView saveTreeVariablesDefinition(
            String path,
            SaveTreeVariablesDefinitionRequest request
    ) {
        requireReportTitle(request.title());
        requireColumnFields(request.columns());
        requirePositiveRefreshInterval(request.refreshIntervalMs());
        String resolved = resolvePath(path);
        PlatformObject node = objectManager.require(resolved);
        if (node.type() != ObjectType.REPORT) {
            throw new IllegalArgumentException("Not a report object: " + resolved);
        }
        String canonical = node.path() != null ? node.path() : resolved;
        ensureTreeVariablesReportStructure(canonical);
        ReportView draft = prepareTree(getReport(canonical), request);
        validatePresentation(draft);
        saveTreeVariablesDefinitionInternal(canonical, draft.title(), draft.devicePathPattern(), draft.variableName(),
                draft.columns(), draft.maxRows(), draft.refreshIntervalMs(), draft.layout());
        return getReport(canonical);
    }

    private ReportView prepareTree(ReportView current, SaveTreeVariablesDefinitionRequest request) {
        String title = requireReportTitle(request.title());
        requireColumnFields(request.columns());
        requirePositiveRefreshInterval(request.refreshIntervalMs());
        String devicePathPattern = request.devicePathPattern() != null
                ? request.devicePathPattern().trim()
                : "";
        String variableName = request.variableName() != null ? request.variableName().trim() : "";
        if (devicePathPattern.isBlank()) {
            throw new IllegalArgumentException("Report devicePathPattern is required for tree-variables reports");
        }
        if (variableName.isBlank()) {
            throw new IllegalArgumentException("Report variableName is required for tree-variables reports");
        }
        List<ReportColumn> columns = request.columns() != null && !request.columns().isEmpty()
                ? request.columns()
                : current.columns();
        int maxRows = request.maxRows() != null ? request.maxRows() : current.maxRows();
        requirePositiveMaxRows(maxRows);
        return new ReportView(current.path(), title != null ? title : current.title(), "", "", "",
                REPORT_TYPE_TREE_VARIABLES, devicePathPattern, variableName, List.of(), columns, Map.of(), maxRows,
                request.refreshIntervalMs() != null ? request.refreshIntervalMs() : current.refreshIntervalMs(),
                current.templateFormat(), request.layout() != null ? request.layout() : current.layout(), current.hasTemplate(), current.strictTemplate());
    }

    /** Preview uses the normal query/binding path and never installs a blueprint or writes the draft. */
    @Transactional(readOnly = true)
    public Map<String, Object> preview(
            String path, SaveReportDefinitionRequest sql, SaveTreeVariablesDefinitionRequest tree,
            Map<String, Object> parameters, java.util.function.Consumer<String> requireSourceRead
    ) {
        if ((sql == null) == (tree == null)) {
            throw new IllegalArgumentException("Specify exactly one SQL or tree report definition");
        }
        ReportView draft = sql != null ? prepareSql(path, sql) : prepareTree(getReport(path), tree);
        if (sql != null) requireSourceRead.accept(draft.dataSourcePath());
        ReportView limited = new ReportView(draft.path(), draft.title(), draft.dataSourcePath(), draft.legacyAppId(),
                draft.query(), draft.reportType(), draft.devicePathPattern(), draft.variableName(),
                draft.parameters(), draft.columns(), draft.defaultParameters(), Math.min(100, draft.maxRows()),
                draft.refreshIntervalMs(), draft.templateFormat(), draft.layout(), draft.hasTemplate(), draft.strictTemplate());
        return runDefinition(limited, parameters);
    }

    @Transactional
    public ReportView saveLayout(String path, String layoutJson) {
        String stored = layoutJson != null ? layoutJson : "";
        JsonNode parsed = null;
        List<Map<String, String>> blocks = List.of();
        if (!stored.isBlank()) {
            try {
                parsed = objectMapper.readTree(stored);
                blocks = ReportPage.validate(parsed);
            } catch (JacksonException ex) {
                throw new IllegalArgumentException("Invalid layout JSON", ex);
            }
        }
        String resolved = resolvePath(path);
        var current = getReport(resolved);
        ReportPage.checkFields(blocks, current.columns());
        ReportSummary.validate(objectMapper, parsed, current.columns());
        String canonical = current.path();
        setString(canonical, "layout", stored);
        return getReport(canonical);
    }

    /** A display title is required when the caller sends one. A null title keeps the stored title. */
    static String requireReportTitle(String title) {
        if (title == null) {
            return null;
        }
        String trimmed = title.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Report title is required");
        }
        return trimmed;
    }

    /** A column field names the value to read. A blank field is rejected. A blank label stays allowed. */
    static void requireColumnFields(List<ReportColumn> columns) {
        if (columns == null) {
            return;
        }
        for (ReportColumn column : columns) {
            if (column == null || column.field() == null || column.field().isBlank()) {
                throw new IllegalArgumentException("Report column field is required");
            }
        }
    }

    /**
     * A sent parameter list may omit nothing: each entry is a positional name.
     * Names are trimmed; null keeps the stored list.
     */
    static List<String> requireParameterNames(List<String> parameters) {
        if (parameters == null) {
            return null;
        }
        List<String> cleaned = new ArrayList<>(parameters.size());
        for (String name : parameters) {
            if (name == null) {
                throw new IllegalArgumentException("Report parameter name is required");
            }
            String trimmed = name.trim();
            if (trimmed.isEmpty()) {
                throw new IllegalArgumentException("Report parameter name is required");
            }
            cleaned.add(trimmed);
        }
        return cleaned;
    }

    /**
     * Direct write of one report variable. The returned record is what gets stored.
     * Title, data source, tree selectors, and parameter names are trimmed, and template
     * format is lower case, the same as definition save and template save.
     * A blank data source, layout, or template format stays allowed: those are the unset defaults.
     * A layout equal to the value already stored is kept, even when it is not JSON, so definition
     * save can rewrite that layout while updating other fields.
     */
    public DataRecord validateExternalReportField(PlatformObject node, String name, DataRecord value) {
        if (node == null || node.type() != ObjectType.REPORT || !isExternalReportField(name)
                || value == null || value.rowCount() == 0) {
            return value;
        }
        Object raw = value.firstRow().get("value");
        String text = raw == null ? "" : String.valueOf(raw);
        String stored = switch (name) {
            case "title" -> requireReportTitle(text);
            case "columns" -> normalizedColumns(node, text);
            case "parameters" -> normalizedParameters(text);
            case "defaultParameters" -> normalizedDefaults(text);
            case "layout" -> normalizedLayout(node, text);
            case "templateFormat" -> normalizedTemplateFormat(text);
            case "dataSourcePath" -> normalizedDataSource(text);
            case "devicePathPattern", "variableName" -> normalizedTreeSelector(node, name, text);
            case "reportType" -> normalizedReportType(node, text);
            default -> text;
        };
        return withText(value, stored);
    }

    public static boolean isExternalReportField(String name) {
        return name != null && EXTERNAL_REPORT_FIELDS.contains(name);
    }

    // A definition can rename a column and update its summary in the same save.
    // The synchronous constraint must then check the incoming layout, not the previous one.
    private record ColumnWrite(String path, String json, String layout) {}
    private static final ScopedValue<ColumnWrite> COLUMN_WRITE = ScopedValue.newInstance();

    private void writeColumns(String path, String json, String layout) {
        ScopedValue.where(COLUMN_WRITE, new ColumnWrite(path, json, layout))
                .run(() -> setString(path, "columns", json));
    }

    private String normalizedColumns(PlatformObject node, String json) {
        List<Map<String, String>> raw;
        try {
            raw = deserializeColumns(json);
        } catch (IllegalStateException ex) {
            throw new IllegalArgumentException("Invalid report columns JSON", ex);
        }
        if (raw == null || raw.stream().anyMatch(column -> column == null)) {
            throw new IllegalArgumentException("Invalid report columns JSON");
        }
        List<ReportColumn> columns = raw.stream()
                .map(column -> new ReportColumn(column.get("field"), column.get("label")))
                .toList();
        requireColumnFields(columns);
        var write = COLUMN_WRITE.isBound() ? COLUMN_WRITE.get() : null;
        String layout = write != null && write.path().equals(node.path()) && write.json().equals(json)
                ? write.layout() : readString(node, "layout").orElse("");
        if (layout != null && !layout.isBlank()) {
            try {
                var parsed = objectMapper.readTree(layout);
                ReportPage.checkFields(ReportPage.validate(parsed), columns);
                ReportSummary.validate(objectMapper, parsed, columns);
            } catch (JacksonException ex) {
                // Older reports may contain opaque designer text rather than a JSON layout.
                if (layout.contains("ispfSummaryV1")) throw new IllegalArgumentException("Invalid layout JSON", ex);
            }
        }
        return json;
    }

    private String normalizedParameters(String json) {
        if (json == null || json.isBlank()) {
            return "";
        }
        List<String> names;
        try {
            names = objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid report parameters JSON", ex);
        }
        if (names == null || names.stream().anyMatch(name -> name == null)) {
            throw new IllegalArgumentException("Invalid report parameters JSON");
        }
        return serialize(requireParameterNames(names));
    }

    private String normalizedDefaults(String json) {
        if (json == null || json.isBlank()) {
            return "";
        }
        Map<String, Object> defaults;
        try {
            defaults = objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid defaultParameters JSON", ex);
        }
        if (defaults == null) {
            throw new IllegalArgumentException("Invalid defaultParameters JSON");
        }
        ReportSqlQuery.requireScalarDefaults(defaults);
        return json;
    }

    /**
     * Definition save writes {@code layout} on every update, using the request value or the
     * layout already stored. A value that is already stored is not parsed again.
     */
    private String normalizedLayout(PlatformObject node, String json) {
        String text = json == null ? "" : json;
        if (text.isBlank() || text.equals(readString(node, "layout").orElse(""))) {
            return text;
        }
        try {
            var parsed = objectMapper.readTree(text);
            var blocks = ReportPage.validate(parsed);
            if (parsed.has("ispfSummaryV1") || blocks.stream().anyMatch(b -> b.containsKey("field"))) {
                var columns = deserializeReportColumns(readString(node, "columns").orElse("[]"));
                ReportPage.checkFields(blocks, columns);
                ReportSummary.validate(objectMapper, parsed, columns);
            }
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("Invalid layout JSON", ex);
        }
        return text;
    }

    private static String normalizedTemplateFormat(String format) {
        if (format == null || format.isBlank()) {
            return "";
        }
        ReportTemplateStore.validateFormat(format);
        return format.trim().toLowerCase(Locale.ROOT);
    }

    private String normalizedDataSource(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        return requireExistingDataSourceForSave(text);
    }

    private static String normalizedTreeSelector(PlatformObject node, String name, String text) {
        String trimmed = text == null ? "" : text.trim();
        requireTreeSelector(node, name, trimmed);
        return trimmed;
    }

    /**
     * A direct write can switch a report to tree-variables without going through definition save.
     * The selectors already stored on the report have to be usable, the same as that save.
     */
    private static String normalizedReportType(PlatformObject node, String text) {
        String trimmed = text == null ? "" : text.trim();
        if (REPORT_TYPE_TREE_VARIABLES.equals(trimmed)) {
            String pattern = readString(node, "devicePathPattern").orElse("");
            String variableName = readString(node, "variableName").orElse("");
            if (pattern.isBlank()) {
                throw new IllegalArgumentException(
                        "Report devicePathPattern is required for tree-variables reports");
            }
            if (variableName.isBlank()) {
                throw new IllegalArgumentException(
                        "Report variableName is required for tree-variables reports");
            }
        }
        return trimmed;
    }

    private static DataRecord withText(DataRecord value, String text) {
        Object raw = value.firstRow().get("value");
        if (text.equals(raw)) {
            return value;
        }
        DataSchema schema = value.schema() != null ? value.schema() : STRING_SCHEMA;
        return DataRecord.single(schema, Map.of("value", text));
    }

    private static void requireTreeSelector(PlatformObject node, String name, String text) {
        String reportType = node.getVariable("reportType")
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString)
                .orElse("");
        if (!REPORT_TYPE_TREE_VARIABLES.equals(reportType)) {
            return;
        }
        if (text != null && !text.isBlank()) {
            return;
        }
        if ("devicePathPattern".equals(name)) {
            throw new IllegalArgumentException("Report devicePathPattern is required for tree-variables reports");
        }
        throw new IllegalArgumentException("Report variableName is required for tree-variables reports");
    }

    /**
     * The same SELECT/WITH check as definition save.
     * Callers that allow a blank blueprint default must skip blank values before invoking this.
     */
    public static void requireSelectQuery(String query) {
        ReportSqlQuery.validateSelectQuery(query);
    }

    /** A stored row limit is a positive page size. Zero and negative values are rejected. */
    public static void requirePositiveMaxRows(int maxRows) {
        if (maxRows < 1) {
            throw new IllegalArgumentException("Report maxRows must be at least 1");
        }
    }

    /** A stored refresh interval is a positive period. Zero and negative values are rejected. */
    static void requirePositiveRefreshInterval(Integer refreshIntervalMs) {
        if (refreshIntervalMs != null && refreshIntervalMs <= 0) {
            throw new IllegalArgumentException("refreshIntervalMs must be positive");
        }
    }

    @Transactional(readOnly = true)
    public Map<String, Object> run(String path, Map<String, Object> parameters) {
        ReportView report = getReport(path);
        return runDefinition(report, parameters);
    }

    /**
     * Rejects missing or non-bindable SQL parameters before an async job is queued.
     * Tree-variable reports have no SQL parameters.
     */
    @Transactional(readOnly = true)
    public void validateRunParameters(String path, Map<String, Object> parameters) {
        ReportView report = getReport(path);
        if (REPORT_TYPE_TREE_VARIABLES.equals(report.reportType())) {
            return;
        }
        boundSqlParameters(report, parameters);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> runByApp(String appId, String reportId, Map<String, Object> parameters) {
        String path = reportPath(reportId);
        if (objectManager.tree().findByPath(path).isEmpty()) {
            return runLegacy(appId, reportId, parameters);
        }
        ReportView report = getReport(path);
        if (!reportBelongsToApplication(
                appId,
                report.dataSourcePath(),
                report.legacyAppId(),
                dataSourceObjectService.pathForNodeName(appId)
        )) {
            throw new ObjectNotFoundException("applications." + appId + ".reports." + reportId);
        }
        return runDefinition(report, parameters);
    }

    /** Tree report is visible to an application route only when that application owns it. */
    static boolean reportBelongsToApplication(
            String appId,
            String dataSourcePath,
            String legacyAppId,
            String applicationDataSourcePath
    ) {
        if (appId == null || appId.isBlank()) {
            return false;
        }
        if (appId.equals(legacyAppId)) {
            return true;
        }
        return applicationDataSourcePath != null
                && !applicationDataSourcePath.isBlank()
                && applicationDataSourcePath.equals(dataSourcePath);
    }

    public void requireApplicationReport(String appId, String reportId) {
        String path = reportPath(reportId);
        if (objectManager.tree().findByPath(path).isEmpty()) {
            return;
        }
        ReportView report = getReport(path);
        if (!reportBelongsToApplication(
                appId,
                report.dataSourcePath(),
                report.legacyAppId(),
                dataSourceObjectService.pathForNodeName(appId)
        )) {
            throw new ObjectNotFoundException("applications." + appId + ".reports." + reportId);
        }
    }

    @Transactional(readOnly = true)
    public byte[] exportCsv(String path, Map<String, Object> parameters) {
        Map<String, Object> result = run(path, parameters);
        return ReportTableExport.toCsv(result);
    }

    @Transactional(readOnly = true)
    public byte[] exportHtmlTable(String path, Map<String, Object> parameters) {
        Map<String, Object> result = run(path, parameters);
        return ReportTableExport.toHtmlTable(result);
    }

    @Transactional(readOnly = true)
    public byte[] exportXlsxTable(String path, Map<String, Object> parameters) {
        Map<String, Object> result = run(path, parameters);
        return ReportTableExport.toXlsxTable(result);
    }

    @Transactional(readOnly = true)
    public byte[] exportXlsTable(String path, Map<String, Object> parameters) {
        Map<String, Object> result = run(path, parameters);
        return ReportTableExport.toXlsTable(result);
    }

    @Transactional(readOnly = true)
    public boolean hasTemplate(String path) {
        String resolved = resolvePath(path);
        String canonical = getReport(resolved).path();
        return templateStore.exists(canonical);
    }

    @Transactional(readOnly = true)
    public byte[] exportCsvByApp(String appId, String reportId, Map<String, Object> parameters) {
        Map<String, Object> result = runByApp(appId, reportId, parameters);
        return ReportTableExport.toCsv(result);
    }

    @Transactional
    public ReportView saveTemplate(String path, String format, byte[] content, Boolean strict) {
        String resolved = resolvePath(path);
        PlatformObject node = objectManager.require(resolved);
        if (node.type() != ObjectType.REPORT) {
            throw new IllegalArgumentException("Not a report object: " + resolved);
        }
        String canonical = node.path() != null ? node.path() : resolved;
        ReportTemplateStore.validateFormat(format);
        templateStore.save(canonical, format, content, strict, toView(canonical, node));
        setString(canonical, "templateFormat", format.trim().toLowerCase(Locale.ROOT));
        return getReport(canonical);
    }

    @Transactional(readOnly = true)
    public Optional<ReportTemplateStore.StoredTemplate> getTemplate(String path) {
        String resolved = resolvePath(path);
        String canonical = getReport(resolved).path();
        return templateStore.find(canonical);
    }

    @Transactional
    public ReportView deleteTemplate(String path) {
        String resolved = resolvePath(path);
        PlatformObject node = objectManager.require(resolved);
        if (node.type() != ObjectType.REPORT) {
            throw new IllegalArgumentException("Not a report object: " + resolved);
        }
        String canonical = node.path() != null ? node.path() : resolved;
        templateStore.delete(canonical);
        setString(canonical, "templateFormat", "");
        return getReport(canonical);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listByDataSource(String dataSourcePath) {
        if (dataSourcePath == null || dataSourcePath.isBlank()) {
            throw new IllegalArgumentException(
                    "Report dataSourcePath is required — e.g. root.platform.data-sources.demo"
            );
        }
        String trimmed = dataSourcePath.trim();
        validateDataSourcePath(trimmed);
        ensureReportsCatalogInternal();
        List<Map<String, Object>> summaries = new ArrayList<>();
        if (objectManager.tree().findByPath(REPORTS_ROOT).isPresent()) {
            for (PlatformObject child : objectManager.tree().childrenOf(REPORTS_ROOT)) {
                if (child.type() != ObjectType.REPORT) {
                    continue;
                }
                ReportView view = toView(child.path(), child);
                if (trimmed.equals(view.dataSourcePath())) {
                    summaries.add(toSummary(view));
                }
            }
        }
        return summaries;
    }

    private List<Object> boundSqlParameters(ReportView report, Map<String, Object> parameters) {
        Map<String, Object> effective = ReportSqlQuery.effectiveParameters(
                report.defaultParameters(),
                calendarParameterEnricher.enrich(parameters)
        );
        return ReportSqlQuery.bindQueryParameters(report.query(), report.parameters(), effective);
    }

    private Map<String, Object> runDefinition(ReportView report, Map<String, Object> parameters) {
        if (REPORT_TYPE_TREE_VARIABLES.equals(report.reportType())) {
            return runTreeVariablesDefinition(report);
        }

        List<Object> paramValues = boundSqlParameters(report, parameters);

        String query = ReportSqlQuery.validateSelectQuery(report.query());
        validateDataSourcePath(report.dataSourcePath());
        requirePositiveMaxRows(report.maxRows());
        List<Map<String, Object>>[] result = new List[1];
        int rowCap;
        if (report.dataSourcePath() != null && !report.dataSourcePath().isBlank()
                && dataSourcePathResolver.isExternal(report.dataSourcePath())) {
            rowCap = report.maxRows();
            dataSourceSqlSession.runWithDataSource(report.dataSourcePath(), jdbc ->
                    result[0] = queryRows(jdbc, query, paramValues, rowCap));
        } else {
            tenantLocalDataAccessGuard.requireExternalDataAccess();
            String schemaName = dataSourcePathResolver.resolveSchemaForReport(
                    report.dataSourcePath(),
                    report.legacyAppId()
            );
            rowCap = applicationRowCap(report.maxRows());
            sqlSandbox.run(schemaName, jdbc ->
                    result[0] = queryRows(jdbc, query, paramValues, rowCap));
        }

        List<Map<String, Object>> rows = result[0];
        boolean truncated = rows.size() > rowCap;
        if (truncated) {
            rows = new ArrayList<>(rows.subList(0, rowCap));
        }
        rows = ReportSqlQuery.normalizeRowKeys(rows);
        return ReportSummary.present(objectMapper, report, rows, Map.of(
                "path", report.path(),
                "reportId", reportIdFromPath(report.path()),
                "title", report.title(),
                "columns", columnMaps(report.columns()),
                "rows", rows,
                "rowCount", rows.size(),
                "truncated", truncated
        ));
    }

    private Map<String, Object> runLegacy(String appId, String reportId, Map<String, Object> parameters) {
        tenantLocalDataAccessGuard.requireExternalDataAccess();
        ApplicationReportStore.DeployedReport report = reportStore.find(appId, reportId)
                .orElseThrow(() -> new IllegalArgumentException("Report not found: " + reportId));
        List<String> paramNames = deserializeStringList(report.parametersJson());
        Map<String, Object> effective = ReportSqlQuery.effectiveParameters(
                Map.of(),
                calendarParameterEnricher.enrich(parameters)
        );
        List<Object> paramValues = ReportSqlQuery.bindQueryParameters(report.querySql(), paramNames, effective);
        String schemaName = dataSourcePathResolver.resolveSchemaForReport(null, appId);

        String query = ReportSqlQuery.validateSelectQuery(report.querySql());
        requirePositiveMaxRows(report.maxRows());
        int rowCap = applicationRowCap(report.maxRows());
        List<Map<String, Object>>[] result = new List[1];
        sqlSandbox.run(schemaName, jdbc ->
                result[0] = queryRows(jdbc, query, paramValues, rowCap)
        );

        List<Map<String, Object>> rows = result[0];
        boolean truncated = rows.size() > rowCap;
        if (truncated) {
            rows = new ArrayList<>(rows.subList(0, rowCap));
        }
        List<Map<String, String>> columns = deserializeColumns(report.columnsJson());
        rows = ReportSqlQuery.normalizeRowKeys(rows);
        return Map.of(
                "reportId", report.reportId(),
                "title", report.title(),
                "columns", columns,
                "rows", rows,
                "rowCount", rows.size(),
                "truncated", truncated
        );
    }

    /** {@code maxRows}, lowered to the application row budget in enforce mode so the report truncates instead. */
    private int applicationRowCap(int maxRows) {
        return executionBudgets != null ? executionBudgets.truncatingRowCap(maxRows) : maxRows;
    }

    /** Reads at most {@code rowCap} rows plus one, which tells the caller the result was truncated. */
    private static List<Map<String, Object>> queryRows(
            JdbcTemplate jdbc,
            String query,
            List<Object> paramValues,
            int rowCap
    ) {
        return jdbc.query(connection -> {
            PreparedStatement statement = connection.prepareStatement(query);
            try {
                statement.setMaxRows((int) Math.min(Integer.MAX_VALUE, rowCap + 1L));
                new ArgumentPreparedStatementSetter(paramValues.toArray()).setValues(statement);
                return statement;
            } catch (SQLException | RuntimeException ex) {
                statement.close();
                throw ex;
            }
        }, new ColumnMapRowMapper());
    }

    private Map<String, Object> runTreeVariablesDefinition(ReportView report) {
        return runTreeVariablesDefinition(report, null);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> runForArchive(ReportView report, Map<String, Object> parameters,
                                              java.util.function.Consumer<String> source) {
        return REPORT_TYPE_TREE_VARIABLES.equals(report.reportType())
                ? runTreeVariablesDefinition(report, source) : runDefinition(report, parameters);
    }

    private Map<String, Object> runTreeVariablesDefinition(ReportView report, java.util.function.Consumer<String> source) {
        requirePositiveMaxRows(report.maxRows());
        var page = source == null
                ? treeVariablesReportRows.collect(report.devicePathPattern(), report.variableName(), report.maxRows())
                : treeVariablesReportRows.collect(report.devicePathPattern(), report.variableName(), report.maxRows(), source);
        boolean truncated = page.truncated();
        var rows = ReportSqlQuery.normalizeRowKeys(page.rows());
        return ReportSummary.present(objectMapper, report, rows, Map.of(
                "path", report.path(),
                "reportId", reportIdFromPath(report.path()),
                "title", report.title(),
                "reportType", REPORT_TYPE_TREE_VARIABLES,
                "columns", columnMaps(report.columns()),
                "rows", rows,
                "rowCount", rows.size(),
                "truncated", truncated
        ));
    }

    private String ensureReportNode(String path, String title, String description, String templateId) {
        Optional<PlatformObject> existing = objectManager.tree().findByPath(path);
        if (existing.isPresent()) {
            String canonical = existing.get().path() != null ? existing.get().path() : path;
            objectManager.updateInfo(canonical, title, description != null ? description : "");
            objectManager.reconcileType(canonical, ObjectType.REPORT);
            return canonical;
        }
        int lastDot = path.lastIndexOf('.');
        String parentPath = path.substring(0, lastDot);
        String name = path.substring(lastDot + 1);
        if (objectManager.tree().findByPath(parentPath).isEmpty()) {
            ensureReportsCatalogInternal();
        }
        PlatformObject created = objectManager.create(
                parentPath,
                name,
                ObjectType.REPORT,
                title,
                description != null ? description : "",
                templateId
        );
        return created != null && created.path() != null ? created.path() : path;
    }

    private void saveTreeVariablesDefinitionInternal(
            String path,
            String title,
            String devicePathPattern,
            String variableName,
            List<ReportColumn> columns,
            int maxRows,
            int refreshIntervalMs,
            String layout
    ) {
        setString(path, "title", title);
        // Selectors first. A direct write of reportType tree-variables checks the selectors
        // already stored on the report, and this save does the same after these two writes.
        setString(path, "devicePathPattern", devicePathPattern);
        setString(path, "variableName", variableName);
        setString(path, "reportType", REPORT_TYPE_TREE_VARIABLES);
        writeColumns(path, serialize(columns), layout);
        setString(path, "defaultParameters", "{}");
        setInteger(path, "maxRows", maxRows);
        setInteger(path, "refreshIntervalMs", refreshIntervalMs);
        setString(path, "layout", layout);
    }

    private void saveDefinitionInternal(String path, ReportDefinition definition) {
        setString(path, "title", definition.title());
        setString(path, "dataSourcePath", definition.dataSourcePath());
        setString(path, "query", definition.query());
        setString(path, "parameters", serialize(definition.parameters()));
        writeColumns(path, serialize(definition.columns()), definition.layout());
        setString(path, "defaultParameters", serialize(definition.defaultParameters()));
        setInteger(path, "maxRows", definition.maxRows());
        setInteger(path, "refreshIntervalMs", definition.refreshIntervalMs());
        setString(path, "layout", definition.layout());
    }

    private ReportView toView(String path, PlatformObject node) {
        String dataSourcePath = readString(node, "dataSourcePath").orElse("");
        String legacyAppId = readString(node, "appId").orElse("");
        if (dataSourcePath.isBlank() && !legacyAppId.isBlank()) {
            dataSourcePath = dataSourceObjectService.pathForNodeName(legacyAppId);
        }
        var mode = templateStore.strictMode(path);
        return new ReportView(
                path,
                readString(node, "title").orElse(node.displayName()),
                dataSourcePath,
                legacyAppId,
                readString(node, "query").orElse(""),
                readString(node, "reportType").orElse(""),
                readString(node, "devicePathPattern").orElse(""),
                readString(node, "variableName").orElse(""),
                deserializeStringList(readString(node, "parameters").orElse("[]")),
                deserializeReportColumns(readString(node, "columns").orElse("[]")),
                deserializeObjectMap(readString(node, "defaultParameters").orElse("{}")),
                readInteger(node, "maxRows").orElse(1000),
                readInteger(node, "refreshIntervalMs").orElse(30000),
                readString(node, "templateFormat").orElse(""),
                readString(node, "layout").orElse(""),
                mode.isPresent(), mode.orElse(false)
        );
    }

    private String resolveDataSourcePathForSave(SaveReportDefinitionRequest request, ReportView current) {
        if (request.dataSourcePath() != null && !request.dataSourcePath().isBlank()) {
            return request.dataSourcePath();
        }
        if (request.appId() != null && !request.appId().isBlank()) {
            return dataSourceObjectService.pathForNodeName(request.appId());
        }
        if (current.dataSourcePath() != null && !current.dataSourcePath().isBlank()) {
            return current.dataSourcePath();
        }
        if (current.legacyAppId() != null && !current.legacyAppId().isBlank()) {
            return dataSourceObjectService.pathForNodeName(current.legacyAppId());
        }
        throw new IllegalArgumentException("Report dataSourcePath is required");
    }

    /** Tenant allow only — used by run/list so a missing node does not break existing reports. */
    private void validateDataSourcePath(String dataSourcePath) {
        if (dataSourcePath == null || dataSourcePath.isBlank()) {
            throw new IllegalArgumentException(
                    "Report dataSourcePath is required — e.g. root.platform.data-sources.demo"
            );
        }
        tenantLocalDataAccessGuard.requireAllowedDataSourcePath(dataSourcePath.trim());
    }

    /**
     * Save/deploy only: tenant allow, then the path must name an existing {@link ObjectType#DATA_SOURCE}.
     * Returns the trimmed client path to store (list compares by exact equals).
     */
    private String requireExistingDataSourceForSave(String dataSourcePath) {
        if (dataSourcePath == null || dataSourcePath.isBlank()) {
            throw new IllegalArgumentException(
                    "Report dataSourcePath is required — e.g. root.platform.data-sources.demo"
            );
        }
        String trimmed = dataSourcePath.trim();
        String lookupPath = tenantLocalDataAccessGuard.requireAllowedDataSourceLookupPath(trimmed);
        PlatformObject source = objectManager.tree().findByPath(lookupPath)
                .or(() -> lookupPath.equals(trimmed)
                        ? Optional.empty()
                        : objectManager.tree().findByPath(trimmed))
                .orElseThrow(() -> new IllegalArgumentException("Unknown data source: " + trimmed));
        if (source.type() != ObjectType.DATA_SOURCE) {
            throw new IllegalArgumentException("Unknown data source: " + trimmed);
        }
        return trimmed;
    }

    private String inferSchemaForApp(String appId) {
        return dataSourcePathResolver.resolveSchemaForReport(
                dataSourceObjectService.pathForNodeName(appId),
                appId
        );
    }

    private Map<String, Object> toSummary(ReportView view) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("reportId", reportIdFromPath(view.path()));
        summary.put("path", view.path());
        summary.put("title", view.title());
        summary.put("dataSourcePath", view.dataSourcePath());
        summary.put("parameters", view.parameters());
        summary.put("columns", columnMaps(view.columns()));
        summary.put("maxRows", view.maxRows());
        return summary;
    }

    private static List<Map<String, String>> columnMaps(List<ReportColumn> columns) {
        return columns.stream()
                .map(col -> Map.of("field", col.field(), "label", col.label()))
                .toList();
    }

    private void setString(String path, String variable, String value) {
        objectManager.setVariableValue(
                path,
                variable,
                DataRecord.single(STRING_SCHEMA, Map.of("value", value != null ? value : ""))
        );
    }

    private void setInteger(String path, String variable, int value) {
        objectManager.setVariableValue(
                path,
                variable,
                DataRecord.single(INTEGER_SCHEMA, Map.of("value", value))
        );
    }

    private String serialize(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize report metadata", ex);
        }
    }

    private List<String> deserializeStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception ex) {
            throw new IllegalStateException("Invalid report parameters JSON", ex);
        }
    }

    private List<Map<String, String>> deserializeColumns(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception ex) {
            throw new IllegalStateException("Invalid report columns JSON", ex);
        }
    }

    private List<ReportColumn> deserializeReportColumns(String json) {
        List<Map<String, String>> raw = deserializeColumns(json);
        return raw.stream()
                .map(col -> new ReportColumn(col.get("field"), col.get("label")))
                .toList();
    }

    private Map<String, Object> deserializeObjectMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception ex) {
            throw new IllegalStateException("Invalid defaultParameters JSON", ex);
        }
    }

    private static Optional<String> readString(PlatformObject node, String variableName) {
        return node.getVariable(variableName)
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(Object::toString);
    }

    private static Optional<Integer> readInteger(PlatformObject node, String variableName) {
        return node.getVariable(variableName)
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(value -> {
                    if (value instanceof Number number) {
                        return number.intValue();
                    }
                    return Integer.parseInt(String.valueOf(value));
                });
    }

    public record ReportColumn(String field, String label) {
    }

    public record ReportDefinition(
            String title,
            String dataSourcePath,
            String query,
            List<String> parameters,
            List<ReportColumn> columns,
            Map<String, Object> defaultParameters,
            int maxRows,
            int refreshIntervalMs,
            String layout
    ) {
    }

    public record ReportView(
            String path,
            String title,
            String dataSourcePath,
            String legacyAppId,
            String query,
            String reportType,
            String devicePathPattern,
            String variableName,
            List<String> parameters,
            List<ReportColumn> columns,
            Map<String, Object> defaultParameters,
            int maxRows,
            int refreshIntervalMs,
            String templateFormat,
            String layout,
            boolean hasTemplate,
            boolean strictTemplate
    ) {
        public ReportView(String path, String title, String dataSourcePath, String legacyAppId, String query,
                          String reportType, String devicePathPattern, String variableName, List<String> parameters,
                          List<ReportColumn> columns, Map<String, Object> defaultParameters, int maxRows,
                          int refreshIntervalMs, String templateFormat, String layout, boolean hasTemplate) {
            this(path, title, dataSourcePath, legacyAppId, query, reportType, devicePathPattern, variableName,
                    parameters, columns, defaultParameters, maxRows, refreshIntervalMs, templateFormat, layout,
                    hasTemplate, false);
        }
    }

    public record SaveReportDefinitionRequest(
            String title,
            String dataSourcePath,
            String appId,
            String query,
            List<String> parameters,
            List<ReportColumn> columns,
            Map<String, Object> defaultParameters,
            Integer maxRows,
            Integer refreshIntervalMs,
            String layout
    ) {
    }

    public record SaveTreeVariablesDefinitionRequest(
            String title,
            String devicePathPattern,
            String variableName,
            List<ReportColumn> columns,
            Integer maxRows,
            Integer refreshIntervalMs,
            String layout
    ) {
        public SaveTreeVariablesDefinitionRequest(String title, String devicePathPattern, String variableName,
                List<ReportColumn> columns, Integer maxRows, Integer refreshIntervalMs) {
            this(title, devicePathPattern, variableName, columns, maxRows, refreshIntervalMs, null);
        }
    }
}
