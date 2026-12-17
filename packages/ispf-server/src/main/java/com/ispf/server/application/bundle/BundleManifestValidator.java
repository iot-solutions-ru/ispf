package com.ispf.server.application.bundle;

import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.blueprint.BlueprintCatalogRoots;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.server.application.data.ApplicationDataStore;
import com.ispf.server.application.data.ApplicationSchemaSupport;
import com.ispf.server.application.script.FunctionScriptValidator;
import com.ispf.server.binding.SqlBindingObjectService;
import com.ispf.server.license.CommercialBundleLicenseVerifier;
import com.ispf.server.license.CommercialLicenseException;
import com.ispf.server.migration.MigrationLedger;
import com.ispf.server.object.ObjectManager;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class BundleManifestValidator {

    /** Ship / catalog / {@code --strict}: these WARNING codes become ERROR (ADR-0060 Wave 1A). */
    public static final Set<String> SHIP_CANON_CODES = Set.of("LOGIC_HOST_DEVICE");

    private static final Pattern BPMN_SERVICE_TASK_OPEN_TAG = Pattern.compile(
            "<serviceTask\\b[^>]*>",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern BPMN_ISPF_ACTION_ATTR = Pattern.compile("ispf:action=\"([^\"]+)\"");
    private static final Pattern BPMN_ISPF_OBJECT_PATH_ATTR = Pattern.compile("ispf:objectPath=\"([^\"]+)\"");
    private static final Pattern BPMN_ISPF_FUNCTION_NAME_ATTR = Pattern.compile("ispf:functionName=\"([^\"]+)\"");

    private static final Set<String> KNOWN_WIDGET_TYPES = Set.of(
            "value", "indicator", "toggle", "chart", "sparkline", "progress", "gauge", "status-badge",
            "function", "function-form", "pie-chart", "history-table", "variable-editor",
            "svg-widget", "composite-widget", "dashboard-link", "event-feed",
            "object-table", "work-queue", "card-grid", "report",
            "sub-dashboard", "panel", "tab-panel", "map",
            "label", "image", "html-snippet", "object-tree", "breadcrumbs", "timer", "context-list",
            "linear-gauge", "input-form", "drawer-panel", "carousel", "steps-panel",
            "gantt-chart", "network-graph", "spreadsheet", "liquid-gauge", "nav-menu",
            "scada-mimic"
    );

    public static Set<String> knownWidgetTypes() {
        return KNOWN_WIDGET_TYPES;
    }

    private final FunctionScriptValidator scriptValidator;
    private final BundleDependencyVerifier dependencyVerifier;
    private final CommercialBundleLicenseVerifier licenseVerifier;
    private final ApplicationBundleSnapshotStore snapshotStore;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<ObjectManager> objectManagerProvider;
    private final ObjectProvider<BundleSchemaValidator> schemaValidatorProvider;
    private final ObjectProvider<ApplicationDataStore> applicationDataStoreProvider;

    public BundleManifestValidator(
            FunctionScriptValidator scriptValidator,
            BundleDependencyVerifier dependencyVerifier,
            CommercialBundleLicenseVerifier licenseVerifier,
            ApplicationBundleSnapshotStore snapshotStore,
            ObjectMapper objectMapper,
            ObjectProvider<ObjectManager> objectManagerProvider,
            ObjectProvider<BundleSchemaValidator> schemaValidatorProvider,
            ObjectProvider<ApplicationDataStore> applicationDataStoreProvider
    ) {
        this.scriptValidator = scriptValidator;
        this.dependencyVerifier = dependencyVerifier;
        this.licenseVerifier = licenseVerifier;
        this.snapshotStore = snapshotStore;
        this.objectMapper = objectMapper;
        this.objectManagerProvider = objectManagerProvider;
        this.schemaValidatorProvider = schemaValidatorProvider;
        this.applicationDataStoreProvider = applicationDataStoreProvider;
    }

    public BundleValidationResult validate(String appId, ApplicationBundleDeployService.BundleManifest manifest) {
        return validate(appId, manifest, false, false, true);
    }

    /**
     * @param strict when true, {@link #SHIP_CANON_CODES} issues are ERROR (ship / catalog / CLI {@code --strict})
     */
    public BundleValidationResult validate(
            String appId,
            ApplicationBundleDeployService.BundleManifest manifest,
            boolean strict
    ) {
        return validate(appId, manifest, false, strict, true);
    }

    /**
     * @param checkLicense when false, the caller already checked the license on the raw JSON map.
     *                     The typed DTO drops unknown nested fields and must not be hashed again.
     */
    public BundleValidationResult validate(
            String appId,
            ApplicationBundleDeployService.BundleManifest manifest,
            boolean strict,
            boolean checkLicense
    ) {
        return validate(appId, manifest, false, strict, checkLicense);
    }

    public BundleValidationResult dryRun(String appId, ApplicationBundleDeployService.BundleManifest manifest) {
        return validate(appId, manifest, true, false, true);
    }

    private BundleValidationResult validate(
            String appId,
            ApplicationBundleDeployService.BundleManifest manifest,
            boolean dryRun,
            boolean strict,
            boolean checkLicense
    ) {
        BundleValidationResult.Builder builder = BundleValidationResult.builder();

        BundleSchemaValidator schemaValidator = schemaValidatorProvider.getIfAvailable();
        if (schemaValidator != null) {
            schemaValidator.validate(manifest, builder);
        }

        if (appId == null || appId.isBlank()) {
            builder.addError("appId is required");
        } else if (!ApplicationSchemaSupport.isValidAppId(appId)) {
            builder.addError("appId must match [A-Za-z0-9._:-]{1,"
                    + ApplicationSchemaSupport.MAX_APP_ID_LENGTH + "}");
        }
        int formatVersion = BundleFormatVersions.resolve(manifest.formatVersion());
        if (!BundleFormatVersions.isSupported(formatVersion)) {
            builder.addError(
                    "manifest.formatVersion " + formatVersion
                            + " is not supported (supported "
                            + BundleFormatVersions.MIN_SUPPORTED
                            + "…"
                            + BundleFormatVersions.MAX_SUPPORTED
                            + "; current "
                            + BundleFormatVersions.CURRENT
                            + ")"
            );
        }
        if (manifest.version() == null || manifest.version().isBlank()) {
            builder.addError("manifest.version is required");
        } else if (!BundleSemverSupport.isValid(manifest.version())) {
            builder.addError("manifest.version must be semver MAJOR.MINOR.PATCH (e.g. \"1.0.0\")");
        }
        snapshotStore.findActive(appId).ifPresent(active ->
                BundleSemverSupport.majorBumpWarning(active.bundleVersion(), manifest.version())
                        .ifPresent(builder::addWarning)
        );
        if (manifest.displayName() == null || manifest.displayName().isBlank()) {
            builder.addError("manifest.displayName is required");
        }
        if (manifest.schemaName() == null || manifest.schemaName().isBlank()) {
            builder.addError("manifest.schemaName is required");
        }
        validateMinimumContent(manifest, builder);

        String tablePrefix = manifest.tablePrefix() != null ? manifest.tablePrefix() : "";
        validateMigrations(appId, manifest, tablePrefix, builder);
        validateFunctions(manifest, builder);
        validateBindings(manifest, builder);
        validateEvents(manifest, builder);
        validateTests(manifest, builder);
        validateDashboards(manifest, builder);
        validateObjects(manifest, builder);
        validateLogicHosts(manifest, builder);
        validateReports(manifest, builder);
        validateDependencies(appId, manifest, builder);
        if (checkLicense) {
            validateLicense(appId, manifest, builder);
        }

        if (dryRun) {
            collectWouldApply(manifest, builder);
        }

        BundleValidationResult result = builder.build();
        return strict ? promoteShipCanon(result) : result;
    }

    /**
     * Reclassify ship-canon WARNING issues as ERROR so status becomes ERROR (ADR-0060 / tension Wave 1A).
     */
    public static BundleValidationResult promoteShipCanon(BundleValidationResult result) {
        if (result == null || result.issues() == null || result.issues().isEmpty()) {
            return result;
        }
        boolean needsPromote = false;
        for (BundleValidationIssue issue : result.issues()) {
            if (SHIP_CANON_CODES.contains(issue.code())
                    && BundleValidationIssue.WARNING.equals(issue.severity())) {
                needsPromote = true;
                break;
            }
        }
        if (!needsPromote) {
            return result;
        }
        java.util.HashSet<String> originalIssueTexts = new java.util.HashSet<>();
        for (BundleValidationIssue issue : result.issues()) {
            originalIssueTexts.add(formatIssueText(issue));
        }
        BundleValidationResult.Builder builder = BundleValidationResult.builder();
        for (BundleValidationIssue issue : result.issues()) {
            if (SHIP_CANON_CODES.contains(issue.code())
                    && BundleValidationIssue.WARNING.equals(issue.severity())) {
                builder.addIssue(BundleValidationIssue.error(
                        issue.code(), issue.path(), issue.message(), issue.hint(), issue.docRef()));
            } else {
                builder.addIssue(issue);
            }
        }
        for (String err : result.errors()) {
            if (!originalIssueTexts.contains(err)) {
                builder.addError(err);
            }
        }
        for (String warning : result.warnings()) {
            if (!originalIssueTexts.contains(warning)) {
                builder.addWarning(warning);
            }
        }
        for (String section : result.wouldApply()) {
            builder.addWouldApply(section);
        }
        return builder.build();
    }

    private static String formatIssueText(BundleValidationIssue issue) {
        StringBuilder sb = new StringBuilder();
        if (issue.code() != null && !issue.code().isBlank()) {
            sb.append('[').append(issue.code()).append("] ");
        }
        if (issue.path() != null && !issue.path().isBlank()) {
            sb.append(issue.path()).append(": ");
        }
        sb.append(issue.message() != null ? issue.message() : "");
        return sb.toString();
    }

    private void validateMinimumContent(
            ApplicationBundleDeployService.BundleManifest manifest,
            BundleValidationResult.Builder builder
    ) {
        if (hasNonEmptyList(manifest.migrations())
                || hasNonEmptyList(manifest.functions())
                || hasNonEmptyList(manifest.dashboards())
                || hasNonEmptyList(manifest.objects())
                || hasNonEmptyList(manifest.workflows())
                || hasNonEmptyList(manifest.simModels())
                || hasNonEmptyList(manifest.blueprints())
                || hasNonEmptyList(manifest.bindings())
                || hasNonEmptyList(manifest.reports())
                || hasNonEmptyList(manifest.alertRules())
                || hasNonEmptyList(manifest.correlators())
                || hasNonEmptyList(manifest.schedules())
                || hasNonEmptyList(manifest.events())
                || hasNonEmptyMap(manifest.operatorUi())
                || hasNonEmptyMap(manifest.operatorManifest())) {
            return;
        }
        builder.addError(
                "manifest must include at least one deployable section "
                        + "(migrations, functions, dashboards, operatorUi, objects, workflows, simModels, blueprints, reports, events, ...)"
        );
    }

    private static boolean hasNonEmptyList(List<?> values) {
        return values != null && !values.isEmpty();
    }

    private static boolean hasNonEmptyMap(Map<?, ?> values) {
        return values != null && !values.isEmpty();
    }

    private void validateMigrations(
            String appId,
            ApplicationBundleDeployService.BundleManifest manifest,
            String tablePrefix,
            BundleValidationResult.Builder builder
    ) {
        if (manifest.migrations() == null) {
            return;
        }
        ApplicationDataStore dataStore = applicationDataStore();
        boolean appExists = dataStore != null
                && appId != null
                && !appId.isBlank()
                && dataStore.findApp(appId).isPresent();
        int index = 0;
        for (ApplicationBundleDeployService.BundleMigration migration : manifest.migrations()) {
            String path = "migrations[" + index + "]";
            index++;
            if (migration.id() == null || migration.id().isBlank()) {
                builder.addError("migration: id is required (use {id, sql} objects, not declarative column schemas)");
                continue;
            }
            if (migration.sql() == null || migration.sql().isBlank()) {
                builder.addError("migration " + migration.id() + ": sql is required");
                continue;
            }
            try {
                ApplicationSchemaSupport.validateMigrationSql(migration.sql(), tablePrefix);
            } catch (Exception ex) {
                builder.addError("migration " + migration.id() + ": " + ex.getMessage());
            }
            if (!appExists) {
                continue;
            }
            String stored = dataStore.appliedMigrationChecksum(appId, migration.id());
            try {
                MigrationLedger.requireUnchanged(migration.id(), stored, migration.sql());
            } catch (IllegalStateException ex) {
                builder.addIssue(BundleValidationIssue.error(
                        "MIGRATION_EDITED",
                        path,
                        ex.getMessage(),
                        "Add a new migration id. Sending the same id with the same SQL again is safe.",
                        BundleValidationIssue.DOC_BUNDLE
                ));
            }
        }
    }

    private ApplicationDataStore applicationDataStore() {
        return applicationDataStoreProvider != null ? applicationDataStoreProvider.getIfAvailable() : null;
    }

    private void validateFunctions(
            ApplicationBundleDeployService.BundleManifest manifest,
            BundleValidationResult.Builder builder
    ) {
        if (manifest.functions() == null) {
            return;
        }
        for (ApplicationBundleDeployService.BundleFunction function : manifest.functions()) {
            String label = function.functionName() != null ? function.functionName() : function.objectPath();
            if (function.objectPath() == null || function.objectPath().isBlank()) {
                builder.addError("function " + label + ": objectPath is required");
            }
            if (function.functionName() == null || function.functionName().isBlank()) {
                builder.addError("function at " + function.objectPath() + ": functionName is required");
            }
            if (function.source() == null || function.source().body() == null || function.source().body().isBlank()) {
                builder.addError("function " + label + ": source.body is required");
                continue;
            }
            String sourceType = function.source().type() == null
                    ? ""
                    : function.source().type().trim().toLowerCase(Locale.ROOT);
            // Only JSON script bodies are validated here. Java / pulse / expression bodies
            // are compiled or checked on object-tree upsert (see ObjectVariableService).
            if (sourceType.isEmpty() || "script".equals(sourceType)) {
                try {
                    scriptValidator.validate(function.source().body());
                } catch (Exception ex) {
                    builder.addError("function " + label + ": " + ex.getMessage());
                }
            }
        }
    }

    private void validateEvents(
            ApplicationBundleDeployService.BundleManifest manifest,
            BundleValidationResult.Builder builder
    ) {
        if (manifest.events() == null) {
            return;
        }
        for (ApplicationBundleDeployService.BundleEvent event : manifest.events()) {
            if (event.id() == null || event.id().isBlank()) {
                builder.addError("events[]: id is required");
            }
            if (event.payloadSchema() != null) {
                try {
                    objectMapper.writeValueAsString(event.payloadSchema());
                } catch (Exception ex) {
                    builder.addError("event " + event.id() + ": payloadSchema must be JSON-serializable");
                }
            }
        }
    }

    private void validateTests(
            ApplicationBundleDeployService.BundleManifest manifest,
            BundleValidationResult.Builder builder
    ) {
        if (manifest.tests() == null) {
            return;
        }
        int index = 0;
        for (ApplicationBundleDeployService.BundleTest test : manifest.tests()) {
            String path = "tests[" + index + "]";
            if (test.id() == null || test.id().isBlank()) {
                builder.addError(path + ": id is required");
            }
            String kind = test.kind() != null ? test.kind().trim().toLowerCase(java.util.Locale.ROOT) : "";
            if (!"function".equals(kind) && !"telemetry".equals(kind)) {
                builder.addError(path + ": kind must be function or telemetry");
            }
            if ("function".equals(kind)
                    && (isBlank(test.objectPath()) || isBlank(test.functionName()))) {
                builder.addError(path + ": function tests require objectPath and functionName");
            }
            if ("telemetry".equals(kind)
                    && (isBlank(test.objectPath()) || isBlank(test.variable()))) {
                builder.addError(path + ": telemetry tests require objectPath and variable");
            }
            index++;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private void validateBindings(
            ApplicationBundleDeployService.BundleManifest manifest,
            BundleValidationResult.Builder builder
    ) {
        if (manifest.bindings() == null) {
            return;
        }
        int index = 0;
        for (ApplicationBundleDeployService.BundleSqlBinding binding : manifest.bindings()) {
            String path = "bindings[" + index + "]";
            if (isBlank(binding.objectPath())) {
                builder.addIssue(BundleValidationIssue.error(
                        "BINDING_OBJECT_PATH_REQUIRED", path, "objectPath is required",
                        "Set bindings[].objectPath to the target object.", BundleValidationIssue.DOC_BUNDLE));
            }
            if (isBlank(binding.variable())) {
                builder.addIssue(BundleValidationIssue.error(
                        "BINDING_VARIABLE_REQUIRED", path, "variable is required",
                        "Set bindings[].variable.", BundleValidationIssue.DOC_BUNDLE));
            }
            if (isBlank(binding.query())) {
                builder.addIssue(BundleValidationIssue.error(
                        "BINDING_QUERY_REQUIRED", path, "query is required",
                        "Set bindings[].query to a SELECT.", BundleValidationIssue.DOC_BUNDLE));
            }
            validateBindingRefresh(binding, path, index, builder);
            index++;
        }
    }

    /**
     * Refresh checks for one bundle {@code bindings[]} entry, using the same token deploy passes to save.
     * {@link SqlBindingObjectService#bundleRefreshArgument} is that token.
     * {@link SqlBindingObjectService#refreshModeRejection} is {@link SqlBindingObjectService#requireRefreshMode}:
     * an unknown token is an error, save throws, and nothing is stored.
     * {@link SqlBindingObjectService#bundleBindingRefreshMode} is the mode save stores when the token is accepted.
     * An omitted field is {@code manual} ({@code BINDING_REFRESH_MANUAL}).
     * A blank or whitespace token is {@code on_schedule}; with {@code triggerFunctionName} that name is ignored,
     * so the check warns {@code BINDING_REFRESH_BLANK_TRIGGER} and points at {@code on_function_success}.
     * Blueprint {@code sqlBindings} have no refresh field and are applied as {@code on_schedule},
     * so they are not checked here. Neither warning is a ship-canon code.
     */
    private static void validateBindingRefresh(
            ApplicationBundleDeployService.BundleSqlBinding binding,
            String path,
            int index,
            BundleValidationResult.Builder builder
    ) {
        String argument = SqlBindingObjectService.bundleRefreshArgument(binding.refresh());
        String rejection = SqlBindingObjectService.refreshModeRejection(argument);
        if (rejection != null) {
            builder.addIssue(BundleValidationIssue.error(
                    "BINDING_REFRESH_UNKNOWN",
                    path,
                    "bindings[" + index + "] refresh '" + argument + "' is rejected on save: " + rejection,
                    "Use an exact token: " + String.join(", ", SqlBindingObjectService.acceptedRefreshModes())
                            + ". The check is case-sensitive and does not trim. Blank is stored as on_schedule.",
                    BundleValidationIssue.DOC_BUNDLE
            ));
            return;
        }
        if ("manual".equals(SqlBindingObjectService.bundleBindingRefreshMode(binding.refresh()))) {
            boolean triggerNamed = !isBlank(binding.triggerFunctionName());
            String message = triggerNamed
                    ? "bindings[" + index + "] sets triggerFunctionName but refresh is manual: "
                            + "the variable will not refresh when that function succeeds. "
                            + "Set refresh=on_function_success."
                    : "bindings[" + index + "] has refresh=manual: the variable will not refresh by itself. "
                            + "Set refresh=on_schedule (+refreshIntervalMs), on_event or on_function_success.";
            String hint = triggerNamed
                    ? "Only refresh=on_function_success runs after the named function. "
                            + "A trigger name on a manual binding is ignored."
                    : "POST /api/v1/sql-bindings/by-path/refresh updates it once.";
            builder.addIssue(BundleValidationIssue.warning(
                    "BINDING_REFRESH_MANUAL",
                    path,
                    message,
                    hint,
                    BundleValidationIssue.DOC_BUNDLE
            ));
            return;
        }
        if (argument.isBlank() && !isBlank(binding.triggerFunctionName())) {
            builder.addIssue(BundleValidationIssue.warning(
                    "BINDING_REFRESH_BLANK_TRIGGER",
                    path,
                    "bindings[" + index + "] sets triggerFunctionName but refresh is blank: "
                            + "the binding is stored as on_schedule and will not refresh when that function succeeds. "
                            + "Set refresh=on_function_success.",
                    "Only refresh=on_function_success runs after the named function. "
                            + "A blank or whitespace refresh is stored as on_schedule; the trigger name is ignored.",
                    BundleValidationIssue.DOC_BUNDLE
            ));
        }
    }

    /**
     * ADR-0060: script functions and blueprint-hosted functions belong on a SINGLETON hub or INSTANCE twin.
     * A DEVICE host is a solution-logic warning, never a deploy blocker. SQL bindings[] on DEVICE telemetry
     * remain allowed. A function on an objects[] host that has neither blueprints[] nor templateId is the
     * same kind of warning ({@code LOGIC_HOST_NO_SHAPE}): the issue is reported, deploy is not blocked.
     * {@code metadata.allowLogicWithoutShape=true} silences it for a lab manifest.
     */
    private void validateLogicHosts(
            ApplicationBundleDeployService.BundleManifest manifest,
            BundleValidationResult.Builder builder
    ) {
        Map<String, String> pathTypes = buildPathTypeMap(manifest);
        if (manifest.functions() != null) {
            int index = 0;
            for (ApplicationBundleDeployService.BundleFunction function : manifest.functions()) {
                String objectPath = function.objectPath();
                String issuePath = "functions[" + index + "].objectPath";
                if (!isBlank(objectPath)) {
                    Optional<String> resolved = resolveType(objectPath, pathTypes);
                    if (resolved.isEmpty()) {
                        builder.addIssue(BundleValidationIssue.warning(
                                "LOGIC_HOST_UNKNOWN",
                                issuePath,
                                "Function host path '" + objectPath + "' is not declared in objects[]/blueprints[] "
                                        + "and was not found in the live tree",
                                "Declare a SINGLETON hub blueprint or objects[] entry for the host.",
                                BundleValidationIssue.DOC_LOGIC_HOST
                        ));
                    } else if (ObjectType.DEVICE.name().equalsIgnoreCase(resolved.get())) {
                        builder.addIssue(BundleValidationIssue.warning(
                                "LOGIC_HOST_DEVICE",
                                issuePath,
                                "Function '" + function.functionName() + "' is hosted on DEVICE path '" + objectPath
                                        + "': solution logic outside the canon (deploy is not blocked)",
                                "Move functions to root.platform.singleton-blueprints.{name} (SINGLETON) "
                                        + "or an INSTANCE twin; DEVICE is for drivers and telemetry.",
                                BundleValidationIssue.DOC_LOGIC_HOST
                        ));
                    } else if (functionHostLacksShape(objectPath, manifest)) {
                        builder.addIssue(BundleValidationIssue.warning(
                                "LOGIC_HOST_NO_SHAPE",
                                issuePath,
                                "Function '" + function.functionName() + "' is hosted on '" + objectPath
                                        + "' without a model: no blueprints[] and no templateId "
                                        + "(deploy is not blocked)",
                                "Add blueprints[] or objects[].templateId. "
                                        + "A lab manifest may set metadata.allowLogicWithoutShape=true.",
                                BundleValidationIssue.DOC_LOGIC_HOST
                        ));
                    }
                }
                index++;
            }
        }
        if (manifest.blueprints() != null) {
            int index = 0;
            for (ApplicationBundleDeployService.BundleBlueprint blueprint : manifest.blueprints()) {
                if (blueprint.type() == BlueprintType.MIXIN) {
                    if (blueprint.sqlBindings() != null && !blueprint.sqlBindings().isEmpty()) {
                        builder.addIssue(BundleValidationIssue.error(
                                "MIXIN_SQL_BINDINGS_FORBIDDEN",
                                "blueprints[" + index + "].sqlBindings",
                                "MIXIN blueprint '" + blueprint.name() + "' cannot declare sqlBindings",
                                "Move sqlBindings to an INSTANCE or SINGLETON blueprint, or declare bundle-level bindings.",
                                ""
                        ));
                    }
                    if (blueprint.alertRules() != null && !blueprint.alertRules().isEmpty()) {
                        builder.addIssue(BundleValidationIssue.error(
                                "MIXIN_ALERT_RULES_FORBIDDEN",
                                "blueprints[" + index + "].alertRules",
                                "MIXIN blueprint '" + blueprint.name() + "' cannot declare alertRules",
                                "Move alertRules to an INSTANCE or SINGLETON blueprint, or declare bundle-level alertRules.",
                                ""
                        ));
                    }
                }
                if (blueprint.targetObjectType() == ObjectType.DEVICE
                        && blueprintViolatesLogicHostCanon(blueprint)) {
                    builder.addIssue(BundleValidationIssue.warning(
                            "LOGIC_HOST_DEVICE",
                            "blueprints[" + index + "].targetObjectType",
                            blueprint.type() + " blueprint '" + blueprint.name() + "' uses targetObjectType=DEVICE: "
                                    + "solution logic outside the canon (deploy is not blocked)",
                            "Use CUSTOM/APPLICATION for logic hubs; DEVICE mixins are for telemetry only.",
                            BundleValidationIssue.DOC_LOGIC_HOST
                    ));
                }
                index++;
            }
        }
        validateManifestFunctionInvokes(manifest, pathTypes, builder);
    }

    private static boolean blueprintViolatesLogicHostCanon(ApplicationBundleDeployService.BundleBlueprint blueprint) {
        if (blueprint.targetObjectType() != ObjectType.DEVICE) {
            return false;
        }
        if (blueprint.type() == BlueprintType.SINGLETON) {
            return true;
        }
        return blueprint.type() == BlueprintType.INSTANCE
                && blueprint.functions() != null
                && !blueprint.functions().isEmpty();
    }

    private void validateManifestFunctionInvokes(
            ApplicationBundleDeployService.BundleManifest manifest,
            Map<String, String> pathTypes,
            BundleValidationResult.Builder builder
    ) {
        Map<String, String> declaredFunctionHosts = buildDeclaredFunctionHosts(manifest);
        if (manifest.dashboards() != null) {
            int index = 0;
            for (ApplicationBundleDeployService.BundleDashboard dashboard : manifest.dashboards()) {
                String layoutJson = dashboard.layoutJson();
                if (layoutJson == null || layoutJson.isBlank()) {
                    index++;
                    continue;
                }
                try {
                    JsonNode layout = objectMapper.readTree(layoutJson);
                    JsonNode widgets = layout.get("widgets");
                    if (widgets != null && widgets.isArray()) {
                        int widgetIndex = 0;
                        for (JsonNode widget : widgets) {
                            String type = widget.hasNonNull("type") ? widget.get("type").asText() : "";
                            if ("function".equals(type) || "function-form".equals(type)) {
                                String objectPath = widget.hasNonNull("objectPath") ? widget.get("objectPath").asText() : "";
                                String functionName = widget.hasNonNull("functionName") ? widget.get("functionName").asText() : "?";
                                warnSplitBrainFunctionInvoke(
                                        declaredFunctionHosts,
                                        pathTypes,
                                        objectPath,
                                        functionName,
                                        "dashboards[" + index + "].widgets[" + widgetIndex + "].objectPath",
                                        "Dashboard widget",
                                        builder
                                );
                            }
                            widgetIndex++;
                        }
                    }
                } catch (Exception ignored) {
                    // layoutJson syntax errors are reported in validateDashboards
                }
                index++;
            }
        }
        if (manifest.schedules() != null) {
            int index = 0;
            for (ApplicationBundleDeployService.BundleSchedule schedule : manifest.schedules()) {
                if ("invoke_function".equalsIgnoreCase(schedule.actionType()) && schedule.action() != null) {
                    Object objectPathObj = schedule.action().get("objectPath");
                    Object functionNameObj = schedule.action().get("functionName");
                    String objectPath = objectPathObj != null ? String.valueOf(objectPathObj).trim() : "";
                    String functionName = functionNameObj != null ? String.valueOf(functionNameObj).trim() : "?";
                    warnSplitBrainFunctionInvoke(
                            declaredFunctionHosts,
                            pathTypes,
                            objectPath,
                            functionName,
                            "schedules[" + index + "].action.objectPath",
                            "Schedule '" + schedule.scheduleId() + "'",
                            builder
                    );
                }
                index++;
            }
        }
        if (manifest.workflows() != null) {
            int index = 0;
            for (ApplicationBundleDeployService.BundleWorkflow workflow : manifest.workflows()) {
                String bpmnXml = workflow.bpmnXml();
                if (bpmnXml != null && !bpmnXml.isBlank()) {
                    int taskIndex = 0;
                    for (BpmnInvokeFunctionRef invoke : extractBpmnInvokeFunctionRefs(bpmnXml)) {
                        warnSplitBrainFunctionInvoke(
                                declaredFunctionHosts,
                                pathTypes,
                                invoke.objectPath(),
                                invoke.functionName(),
                                "workflows[" + index + "].bpmnXml.serviceTask[" + taskIndex + "].objectPath",
                                "Workflow BPMN",
                                builder
                        );
                        taskIndex++;
                    }
                }
                index++;
            }
        }
    }

    private static Map<String, String> buildDeclaredFunctionHosts(
            ApplicationBundleDeployService.BundleManifest manifest
    ) {
        Map<String, String> hosts = new HashMap<>();
        if (manifest.functions() == null) {
            return hosts;
        }
        for (ApplicationBundleDeployService.BundleFunction function : manifest.functions()) {
            if (isBlank(function.functionName()) || isBlank(function.objectPath())) {
                continue;
            }
            hosts.putIfAbsent(function.functionName().trim(), function.objectPath().trim());
        }
        return hosts;
    }

    /**
     * Detect split-brain: functions[] declare a canonical host but dashboards / schedules / BPMN
     * still invoke the same function on a different DEVICE path.
     */
    private void warnSplitBrainFunctionInvoke(
            Map<String, String> declaredFunctionHosts,
            Map<String, String> pathTypes,
            String invokePath,
            String functionName,
            String issuePath,
            String siteLabel,
            BundleValidationResult.Builder builder
    ) {
        if (isBlank(invokePath) || isBlank(functionName)) {
            return;
        }
        String canonicalHost = declaredFunctionHosts.get(functionName.trim());
        if (canonicalHost == null || canonicalHost.equals(invokePath)) {
            return;
        }
        Optional<String> invokeType = resolveType(invokePath, pathTypes);
        if (invokeType.isEmpty() || !ObjectType.DEVICE.name().equalsIgnoreCase(invokeType.get())) {
            return;
        }
        builder.addIssue(BundleValidationIssue.warning(
                "LOGIC_HOST_DEVICE",
                issuePath,
                siteLabel + " invokes function '" + functionName + "' on DEVICE path '" + invokePath
                        + "' but functions[] declares it on '" + canonicalHost
                        + "' (deploy is not blocked)",
                "Align invoke objectPath with functions[] or move logic to the canonical SINGLETON/INSTANCE host.",
                BundleValidationIssue.DOC_LOGIC_HOST
        ));
    }

    record BpmnInvokeFunctionRef(String objectPath, String functionName) {}

    static List<BpmnInvokeFunctionRef> extractBpmnInvokeFunctionRefs(String bpmnXml) {
        List<BpmnInvokeFunctionRef> refs = new ArrayList<>();
        Matcher tagMatcher = BPMN_SERVICE_TASK_OPEN_TAG.matcher(bpmnXml);
        while (tagMatcher.find()) {
            String tag = tagMatcher.group();
            Matcher actionMatcher = BPMN_ISPF_ACTION_ATTR.matcher(tag);
            if (!actionMatcher.find() || !"invoke_function".equalsIgnoreCase(actionMatcher.group(1).trim())) {
                continue;
            }
            Matcher pathMatcher = BPMN_ISPF_OBJECT_PATH_ATTR.matcher(tag);
            Matcher nameMatcher = BPMN_ISPF_FUNCTION_NAME_ATTR.matcher(tag);
            if (!pathMatcher.find() || !nameMatcher.find()) {
                continue;
            }
            refs.add(new BpmnInvokeFunctionRef(pathMatcher.group(1), nameMatcher.group(1)));
        }
        return refs;
    }

    /**
     * Shape is present when the host is a SINGLETON hub, the bundle ships blueprints[], the object has
     * templateId, or the manifest opts out. Absence is reported; it does not fail validation.
     */
    private boolean functionHostLacksShape(
            String objectPath,
            ApplicationBundleDeployService.BundleManifest manifest
    ) {
        if (allowLogicWithoutShape(manifest)) {
            return false;
        }
        if (objectPath.startsWith(BlueprintCatalogRoots.SINGLETON + ".")) {
            return false;
        }
        if (manifest.blueprints() != null && !manifest.blueprints().isEmpty()) {
            return false;
        }
        if (manifest.objects() == null) {
            return false;
        }
        for (ApplicationBundleDeployService.BundleObject object : manifest.objects()) {
            if (isBlank(object.parentPath()) || isBlank(object.name())) {
                continue;
            }
            if (!objectPath.equals(object.parentPath() + "." + object.name())) {
                continue;
            }
            return isBlank(object.templateId());
        }
        return false;
    }

    private static boolean allowLogicWithoutShape(ApplicationBundleDeployService.BundleManifest manifest) {
        if (manifest.metadata() == null) {
            return false;
        }
        Object flag = manifest.metadata().get("allowLogicWithoutShape");
        return Boolean.TRUE.equals(flag) || "true".equalsIgnoreCase(String.valueOf(flag));
    }

    private Map<String, String> buildPathTypeMap(ApplicationBundleDeployService.BundleManifest manifest) {
        Map<String, String> pathTypes = new HashMap<>();
        if (manifest.objects() != null) {
            for (ApplicationBundleDeployService.BundleObject object : manifest.objects()) {
                if (isBlank(object.parentPath()) || isBlank(object.name()) || isBlank(object.type())) {
                    continue;
                }
                pathTypes.put(object.parentPath() + "." + object.name(), object.type().trim().toUpperCase(Locale.ROOT));
            }
        }
        if (manifest.blueprints() != null) {
            for (ApplicationBundleDeployService.BundleBlueprint blueprint : manifest.blueprints()) {
                if (blueprint.type() != BlueprintType.SINGLETON || isBlank(blueprint.name())) {
                    continue;
                }
                String singletonPath = BlueprintCatalogRoots.SINGLETON + "." + blueprint.name();
                ObjectType target = blueprint.targetObjectType() != null ? blueprint.targetObjectType() : ObjectType.CUSTOM;
                pathTypes.putIfAbsent(singletonPath, target.name());
            }
        }
        return pathTypes;
    }

    private Optional<String> resolveType(String objectPath, Map<String, String> pathTypes) {
        // Catalog placement under singleton-blueprints.* is a logic hub by definition (ADR-0060).
        if (objectPath.startsWith(BlueprintCatalogRoots.SINGLETON + ".")) {
            String mapped = pathTypes.get(objectPath);
            if (mapped != null && !ObjectType.DEVICE.name().equalsIgnoreCase(mapped)) {
                return Optional.of(mapped);
            }
            return Optional.of(ObjectType.CUSTOM.name());
        }
        String fromManifest = pathTypes.get(objectPath);
        if (fromManifest != null) {
            return Optional.of(fromManifest);
        }
        ObjectManager objectManager = objectManagerProvider.getIfAvailable();
        if (objectManager == null) {
            return Optional.empty();
        }
        try {
            return objectManager.tree().findByPath(objectPath).map(PlatformObject::type).map(Enum::name);
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private void validateDashboards(
            ApplicationBundleDeployService.BundleManifest manifest,
            BundleValidationResult.Builder builder
    ) {
        if (manifest.dashboards() == null) {
            return;
        }
        for (ApplicationBundleDeployService.BundleDashboard dashboard : manifest.dashboards()) {
            String path = dashboard.path() != null ? dashboard.path() : "(unknown)";
            if (dashboard.path() == null || dashboard.path().isBlank()) {
                builder.addError("dashboard: path is required");
            }
            if (dashboard.layoutJson() == null || dashboard.layoutJson().isBlank()) {
                builder.addError("dashboard " + path + ": layoutJson is required");
                continue;
            }
            try {
                JsonNode layout = objectMapper.readTree(dashboard.layoutJson());
                validateWidgetTypes(layout, path, builder);
            } catch (Exception ex) {
                builder.addError("dashboard " + path + ": invalid layoutJson — " + ex.getMessage());
            }
        }
    }

    private void validateWidgetTypes(JsonNode layout, String dashboardPath, BundleValidationResult.Builder builder) {
        JsonNode widgets = layout.path("widgets");
        if (!widgets.isArray()) {
            return;
        }
        int widgetIndex = 0;
        for (JsonNode widget : widgets) {
            String type = widget.path("type").asText("");
            if (!type.isBlank() && !KNOWN_WIDGET_TYPES.contains(type)) {
                builder.addWarning("dashboard " + dashboardPath + ": unknown widget type '" + type + "'");
            }
            warnHeavyWidgetExpressions(widget, dashboardPath, widgetIndex, builder);
            widgetIndex++;
        }
    }

    /**
     * Field pain: oversized logic in dashboard widgets is hard to reuse/test and belongs on the hub.
     * ISPF has no desktop calc client — warn when a widget embeds oversized CEL/scripts.
     */
    private void warnHeavyWidgetExpressions(
            JsonNode widget,
            String dashboardPath,
            int widgetIndex,
            BundleValidationResult.Builder builder
    ) {
        final int limit = 400;
        walkExpressionFields(widget, "", (fieldPath, text) -> {
            if (text != null && text.length() >= limit) {
                builder.addIssue(BundleValidationIssue.warning(
                        "HEAVY_WIDGET_EXPRESSION",
                        "dashboards[" + dashboardPath + "].widgets[" + widgetIndex + "]" + fieldPath,
                        "Widget expression is ≥" + limit + " chars — put logic on the hub, not in HMI fields",
                        "Move branching/queries to a SINGLETON/INSTANCE hub function or binding rule; "
                                + "keep the widget as a thin binding to a variable.",
                        BundleValidationIssue.DOC_ANTI_PATTERNS
                ));
            }
        });
    }

    private interface ExpressionFieldConsumer {
        void accept(String fieldPath, String text);
    }

    private void walkExpressionFields(JsonNode node, String path, ExpressionFieldConsumer consumer) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isObject()) {
            for (String name : node.propertyNames()) {
                JsonNode child = node.get(name);
                String childPath = path + "." + name;
                if (isExpressionishField(name) && child != null && child.isTextual()) {
                    consumer.accept(childPath, child.asText());
                } else {
                    walkExpressionFields(child, childPath, consumer);
                }
            }
            return;
        }
        if (node.isArray()) {
            int i = 0;
            for (JsonNode child : node) {
                walkExpressionFields(child, path + "[" + i + "]", consumer);
                i++;
            }
        }
    }

    private static boolean isExpressionishField(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("expression")
                || lower.contains("condition")
                || "visibility".equals(lower)
                || "formula".equals(lower)
                || "script".equals(lower);
    }

    private void validateObjects(
            ApplicationBundleDeployService.BundleManifest manifest,
            BundleValidationResult.Builder builder
    ) {
        if (manifest.objects() == null) {
            return;
        }
        for (ApplicationBundleDeployService.BundleObject object : manifest.objects()) {
            if (object.parentPath() == null || object.parentPath().isBlank()) {
                builder.addError("object " + object.name() + ": parentPath is required");
            }
            if (object.name() == null || object.name().isBlank()) {
                builder.addError("object: name is required");
            }
            if (object.type() == null || object.type().isBlank()) {
                builder.addError("object " + object.name() + ": type is required");
            }
        }
    }

    private void validateReports(
            ApplicationBundleDeployService.BundleManifest manifest,
            BundleValidationResult.Builder builder
    ) {
        if (manifest.reports() == null) {
            return;
        }
        for (ApplicationBundleDeployService.BundleReport report : manifest.reports()) {
            if (report.reportId() == null || report.reportId().isBlank()) {
                builder.addError("report: reportId is required");
            }
            if (report.title() == null || report.title().isBlank()) {
                builder.addError("report " + report.reportId() + ": title is required");
            }
            String reportType = report.reportType() != null ? report.reportType().trim() : "";
            if ("tree-variables".equals(reportType)) {
                if (report.devicePathPattern() == null || report.devicePathPattern().isBlank()) {
                    builder.addError("report " + report.reportId() + ": devicePathPattern is required for tree-variables");
                }
                if (report.variableName() == null || report.variableName().isBlank()) {
                    builder.addError("report " + report.reportId() + ": variableName is required for tree-variables");
                }
            } else if (report.query() == null || report.query().isBlank()) {
                builder.addError("report " + report.reportId() + ": query is required for SQL reports");
            }
            if (report.columns() != null) {
                for (ApplicationBundleDeployService.BundleReportColumn column : report.columns()) {
                    if (column.field() == null || column.field().isBlank()) {
                        builder.addError("report " + report.reportId() + ": column field is required");
                    }
                }
            }
        }
    }

    private void validateDependencies(
            String appId,
            ApplicationBundleDeployService.BundleManifest manifest,
            BundleValidationResult.Builder builder
    ) {
        if (manifest.requires() == null || manifest.requires().isEmpty()) {
            return;
        }
        try {
            dependencyVerifier.verify(appId, manifest.requires());
        } catch (BundleDependencyException ex) {
            builder.addError("requires[]: " + ex.getMessage());
        }
    }

    private void validateLicense(
            String appId,
            ApplicationBundleDeployService.BundleManifest manifest,
            BundleValidationResult.Builder builder
    ) {
        try {
            licenseVerifier.verifyForValidation(appId, manifest);
        } catch (CommercialLicenseException ex) {
            builder.addError("license: " + ex.getMessage());
        }
    }

    private void collectWouldApply(
            ApplicationBundleDeployService.BundleManifest manifest,
            BundleValidationResult.Builder builder
    ) {
        builder.addWouldApply("register");
        if (manifest.migrations() != null && !manifest.migrations().isEmpty()) {
            builder.addWouldApply("migrations");
        }
        if (manifest.functions() != null && !manifest.functions().isEmpty()) {
            builder.addWouldApply("functions");
        }
        if (manifest.bindings() != null && !manifest.bindings().isEmpty()) {
            builder.addWouldApply("bindings");
        }
        if (manifest.reports() != null && !manifest.reports().isEmpty()) {
            builder.addWouldApply("reports");
        }
        if (manifest.objects() != null && !manifest.objects().isEmpty()) {
            builder.addWouldApply("objects");
        }
        if (manifest.dashboards() != null && !manifest.dashboards().isEmpty()) {
            builder.addWouldApply("dashboards");
        }
        if (manifest.workflows() != null && !manifest.workflows().isEmpty()) {
            builder.addWouldApply("workflows");
        }
        if (manifest.simModels() != null && !manifest.simModels().isEmpty()) {
            builder.addWouldApply("simModels");
        }
        if (manifest.blueprints() != null && !manifest.blueprints().isEmpty()) {
            builder.addWouldApply("blueprints");
        }
        if (manifest.alertRules() != null && !manifest.alertRules().isEmpty()) {
            builder.addWouldApply("alertRules");
        }
        if (manifest.correlators() != null && !manifest.correlators().isEmpty()) {
            builder.addWouldApply("correlators");
        }
        if (manifest.schedules() != null && !manifest.schedules().isEmpty()) {
            builder.addWouldApply("schedules");
        }
        if (manifest.events() != null && !manifest.events().isEmpty()) {
            builder.addWouldApply("events");
        }
        if (manifest.operatorUi() != null && !manifest.operatorUi().isEmpty()) {
            builder.addWouldApply("operatorUi");
        }
        if (manifest.operatorManifest() != null && !manifest.operatorManifest().isEmpty()) {
            builder.addWouldApply("operatorManifest");
        }
        builder.addWouldApply("snapshot");
        builder.addWouldApply("objectTreeSync");
    }
}
