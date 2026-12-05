package com.ispf.server.application.bundle;

import com.ispf.server.application.bundle.ApplicationBundleDeployService;
import com.ispf.server.application.data.ApplicationDataStore;
import com.ispf.server.migration.MigrationLedger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
class BundleManifestValidatorTest {

    @Autowired
    private BundleManifestValidator validator;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ApplicationDataStore applicationDataStore;

    @Test
    void acceptsWarehouseReferenceBundle() throws Exception {
        ApplicationBundleDeployService.BundleManifest manifest = readBundle("warehouse-bundle.json");
        BundleValidationResult result = validator.validate("warehouse", manifest);
        assertEquals(BundleValidationResult.OK, result.status());
    }

    @Test
    void acceptsMesReferenceBundle() throws Exception {
        ApplicationBundleDeployService.BundleManifest manifest = readBundle("mes-reference-bundle.json");
        BundleValidationResult result = validator.validate("mes-reference", manifest);
        assertEquals(BundleValidationResult.OK, result.status());
    }

    @Test
    void acceptsMesDefectDemoBundle() throws Exception {
        ApplicationBundleDeployService.BundleManifest manifest = readBundle("mes-defect-demo-bundle.json");
        BundleValidationResult result = validator.validate("mes-defect-demo", manifest);
        assertEquals(BundleValidationResult.OK, result.status());
    }

    @Test
    void acceptsMesOgpEventsBundle() throws Exception {
        ApplicationBundleDeployService.BundleManifest manifest = readBundle("mes-ogp-events-bundle.json");
        BundleValidationResult result = validator.validate("mes-ogp-events", manifest);
        assertEquals(BundleValidationResult.OK, result.status(), String.join("; ", result.errors()));
    }

    @Test
    void rejectsInvalidFunctionScript() {
        ApplicationBundleDeployService.BundleManifest manifest = new ApplicationBundleDeployService.BundleManifest(
                "1.0.0",
                "Invalid",
                "wh_",
                "app_invalid",
                null,
                null,
                null,
                null,
                null,
                java.util.List.of(new ApplicationBundleDeployService.BundleFunction(
                        "root.platform.applications.invalid.functions.demo",
                        "badFn",
                        "1.0.0",
                        new com.ispf.server.application.api.ApplicationController.FunctionDescriptorDto(
                                com.ispf.core.model.DataSchema.builder("in").build(),
                                com.ispf.core.model.DataSchema.builder("out").build()
                        ),
                        new com.ispf.server.application.api.ApplicationController.FunctionSourceDto(
                                "script",
                                "{\"steps\":[{\"type\":\"unknown_step\"}]}"
                        )
                )),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
        BundleValidationResult result = validator.validate("invalid", manifest);
        assertEquals(BundleValidationResult.ERROR, result.status());
    }

    @Test
    void acceptsJavaFunctionSourceWithoutScriptValidation() {
        String javaBody = """
                import com.ispf.core.function.ObjectJavaFunction;
                import com.ispf.core.function.JavaFunctionContext;
                import com.ispf.core.model.DataRecord;
                public class BundleJavaEcho implements ObjectJavaFunction {
                    public DataRecord invoke(DataRecord input, JavaFunctionContext context) {
                        return input;
                    }
                }
                """;
        ApplicationBundleDeployService.BundleManifest manifest = new ApplicationBundleDeployService.BundleManifest(
                "1.0.0",
                "JavaFn",
                "jf_",
                "app_java_fn",
                null,
                null,
                null,
                null,
                null,
                java.util.List.of(new ApplicationBundleDeployService.BundleFunction(
                        "root.platform.singleton-blueprints.demo-hub-v1",
                        "echoJava",
                        "1",
                        new com.ispf.server.application.api.ApplicationController.FunctionDescriptorDto(
                                com.ispf.core.model.DataSchema.builder("in").build(),
                                com.ispf.core.model.DataSchema.builder("out").build()
                        ),
                        new com.ispf.server.application.api.ApplicationController.FunctionSourceDto(
                                "java",
                                javaBody
                        )
                )),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
        BundleValidationResult result = validator.validate("java-fn", manifest);
        assertEquals(BundleValidationResult.OK, result.status(), String.join("; ", result.errors()));
    }

    @Test
    void rejectsVersionOnlyManifest() {
        ApplicationBundleDeployService.BundleManifest manifest = new ApplicationBundleDeployService.BundleManifest(
                "1",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
        BundleValidationResult result = validator.validate("ai-generated", manifest);
        assertEquals(BundleValidationResult.ERROR, result.status());
    }

    @Test
    void acceptsDashboardWithSubDashboardAndObjectTable() {
        String layout = """
                {"columns":84,"rowHeight":8,"widgets":[
                  {"id":"t1","type":"object-table","title":"Devices","x":0,"y":0,"w":42,"h":28,"parentPath":"root.platform.devices"},
                  {"id":"s1","type":"sub-dashboard","title":"Detail","x":42,"y":0,"w":42,"h":28,"targetDashboardPath":"root.platform.dashboards.demo-sensor"}
                ]}
                """;
        ApplicationBundleDeployService.BundleManifest manifest = manifestWithDashboard(layout);
        BundleValidationResult result = validator.validate("widgets-test", manifest);
        assertEquals(BundleValidationResult.OK, result.status());
    }

    private ApplicationBundleDeployService.BundleManifest manifestWithDashboard(String layoutJson) {
        return new ApplicationBundleDeployService.BundleManifest(
                "1.0.0",
                "Widget test",
                "wt_",
                "wt_schema",
                null,
                java.util.List.of(new ApplicationBundleDeployService.BundleDashboard(
                        "root.platform.dashboards.widget-test",
                        "Widget Test",
                        layoutJson,
                        5000
                )),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
    }

    @Test
    void newApplicationDoesNotFlagMigrationChecksum() throws Exception {
        String appId = "mig-new-" + suffix();
        BundleValidationResult result = validator.validate(appId, migrationManifest("SELECT 1"));
        assertFalse(hasCode(result, "MIGRATION_EDITED"));
        assertEquals(BundleValidationResult.OK, result.status(), String.join("; ", result.errors()));
    }

    @Test
    void sameSqlAndNewScriptIdPassEditedSqlDoesNot() throws Exception {
        String appId = "mig-edit-" + suffix();
        String original = "SELECT 1";
        applicationDataStore.registerApp(appId, appId, "", "app_" + appId.replace('-', '_'));
        applicationDataStore.recordMigration(appId, "1.0.0", "init", original);

        BundleValidationResult same = validator.validate(appId, migrationManifest(original));
        assertFalse(hasCode(same, "MIGRATION_EDITED"), String.join("; ", same.errors()));
        assertEquals(BundleValidationResult.OK, same.status(), String.join("; ", same.errors()));

        BundleValidationResult dryRun = validator.dryRun(appId, migrationManifest("SELECT 2"));
        assertEquals(BundleValidationResult.ERROR, dryRun.status());
        assertTrue(hasCode(dryRun, "MIGRATION_EDITED"));
        assertTrue(dryRun.errors().stream().anyMatch(error -> error.contains(
                "Applied migration init was edited; add a new script id instead of changing it")));
        assertEquals(MigrationLedger.checksum(original), applicationDataStore.appliedMigrationChecksum(appId, "init"));

        BundleValidationResult added = validator.validate(appId, migrationManifest(original, "v2", "SELECT 2"));
        assertFalse(hasCode(added, "MIGRATION_EDITED"), String.join("; ", added.errors()));
        assertEquals(BundleValidationResult.OK, added.status(), String.join("; ", added.errors()));
    }

    @Test
    void manualBindingRefreshIsAWarningAndStrictDoesNotPromoteIt() throws Exception {
        assertFalse(BundleManifestValidator.SHIP_CANON_CODES.contains("BINDING_REFRESH_MANUAL"));

        BundleValidationResult omitted = validator.validate("bind-manual", bindingManifest(null, null));
        assertEquals(BundleValidationResult.OK, omitted.status(), String.join("; ", omitted.errors()));
        assertTrue(hasCode(omitted, "BINDING_REFRESH_MANUAL"));
        assertTrue(omitted.issues().stream().anyMatch(issue ->
                "BINDING_REFRESH_MANUAL".equals(issue.code())
                        && BundleValidationIssue.WARNING.equals(issue.severity())
                        && issue.message().contains("refresh=manual")
                        && !issue.message().contains("(default)")));

        BundleValidationResult explicit = validator.validate("bind-manual", bindingManifest("manual", ""));
        assertTrue(hasCode(explicit, "BINDING_REFRESH_MANUAL"));

        BundleValidationResult strict = validator.validate("bind-manual", bindingManifest(null, null), true);
        assertEquals(BundleValidationResult.OK, strict.status(), String.join("; ", strict.errors()));
        assertTrue(strict.issues().stream().anyMatch(issue ->
                "BINDING_REFRESH_MANUAL".equals(issue.code())
                        && BundleValidationIssue.WARNING.equals(issue.severity())));

        assertFalse(hasCode(validator.validate("bind-sched", bindingManifest("on_schedule", null)), "BINDING_REFRESH_MANUAL"));
        BundleValidationResult triggerOnly = validator.validate("bind-trigger", bindingManifest("manual", "recalc"));
        assertTrue(hasCode(triggerOnly, "BINDING_REFRESH_MANUAL"));
        assertTrue(triggerOnly.issues().stream().anyMatch(issue ->
                "BINDING_REFRESH_MANUAL".equals(issue.code())
                        && issue.message().contains("on_function_success")));
        BundleValidationResult omittedTrigger = validator.validate("bind-trigger-blank", bindingManifest(null, "recalc"));
        assertTrue(omittedTrigger.issues().stream().anyMatch(issue ->
                "BINDING_REFRESH_MANUAL".equals(issue.code())
                        && issue.message().contains("on_function_success")));
        assertFalse(hasCode(
                validator.validate("bind-fn", bindingManifest("on_function_success", "recalc")),
                "BINDING_REFRESH_MANUAL"));
        assertFalse(hasCode(validator.validate("bind-bp", blueprintSqlBindingManifest()), "BINDING_REFRESH_MANUAL"));
    }

    @Test
    void bindingRefreshManualWarningMatchesStoredMode() throws Exception {
        assertTrue(warnsManual(null));
        assertTrue(warnsManual("manual"));
        assertFalse(warnsManual(""));
        assertFalse(warnsManual("  "));
        assertFalse(warnsManual("on_schedule"));
        // requireRefreshMode accepts only the exact token "manual".
        assertFalse(warnsManual("MANUAL"));
        assertFalse(warnsManual("Manual"));

        BundleValidationResult blankTrigger = validator.validate(
                "bind-blank-trigger", bindingManifest("", "recalc"));
        assertEquals(BundleValidationResult.OK, blankTrigger.status(), String.join("; ", blankTrigger.errors()));
        assertFalse(hasCode(blankTrigger, "BINDING_REFRESH_MANUAL"));

        BundleValidationResult whitespaceTrigger = validator.validate(
                "bind-ws-trigger", bindingManifest("  ", "recalc"));
        assertFalse(hasCode(whitespaceTrigger, "BINDING_REFRESH_MANUAL"));
    }

    private boolean warnsManual(String refresh) throws Exception {
        BundleValidationResult result = validator.validate("bind-refresh-mode", bindingManifest(refresh, null));
        assertEquals(BundleValidationResult.OK, result.status(), String.join("; ", result.errors()));
        return hasCode(result, "BINDING_REFRESH_MANUAL");
    }

    private ApplicationBundleDeployService.BundleManifest migrationManifest(String sql) throws Exception {
        return migrationManifest(sql, null, null);
    }

    private ApplicationBundleDeployService.BundleManifest migrationManifest(
            String sql,
            String extraId,
            String extraSql
    ) throws Exception {
        String extra = extraId == null
                ? ""
                : ", {\"id\": \"" + extraId + "\", \"sql\": \"" + extraSql + "\"}";
        return objectMapper.readValue("""
                {
                  "version": "1.0.0",
                  "displayName": "Migrations",
                  "schemaName": "app_mig_check",
                  "migrations": [
                    {"id": "init", "sql": "%s"}%s
                  ]
                }
                """.formatted(sql, extra), ApplicationBundleDeployService.BundleManifest.class);
    }

    private ApplicationBundleDeployService.BundleManifest bindingManifest(String refresh, String trigger)
            throws Exception {
        String refreshField = refresh == null ? "" : ", \"refresh\": \"" + refresh + "\"";
        String triggerField = trigger == null ? "" : ", \"triggerFunctionName\": \"" + trigger + "\"";
        return objectMapper.readValue("""
                {
                  "version": "1.0.0",
                  "displayName": "Bindings",
                  "schemaName": "app_bind_check",
                  "bindings": [{
                    "objectPath": "root.platform.devices.demo",
                    "variable": "value",
                    "query": "SELECT 1 AS value"%s%s
                  }]
                }
                """.formatted(refreshField, triggerField), ApplicationBundleDeployService.BundleManifest.class);
    }

    private ApplicationBundleDeployService.BundleManifest blueprintSqlBindingManifest() throws Exception {
        return objectMapper.readValue("""
                {
                  "version": "1.0.0",
                  "displayName": "Blueprint bindings",
                  "schemaName": "app_bp_bind",
                  "blueprints": [{
                    "name": "tank-v1",
                    "type": "INSTANCE",
                    "targetObjectType": "CUSTOM",
                    "sqlBindings": [{
                      "variable": "level",
                      "query": "SELECT 1 AS value",
                      "dataSourcePath": "root.platform.data-sources.app",
                      "refreshIntervalMs": 5000,
                      "valueField": "value"
                    }]
                  }]
                }
                """, ApplicationBundleDeployService.BundleManifest.class);
    }

    private static boolean hasCode(BundleValidationResult result, String code) {
        return result.issues() != null && result.issues().stream().anyMatch(issue -> code.equals(issue.code()));
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private ApplicationBundleDeployService.BundleManifest readBundle(String resource) throws Exception {
        String json = new ClassPathResource(resource).getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, ApplicationBundleDeployService.BundleManifest.class);
    }
}
