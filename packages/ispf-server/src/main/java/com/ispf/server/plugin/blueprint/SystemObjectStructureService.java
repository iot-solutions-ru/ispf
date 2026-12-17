package com.ispf.server.plugin.blueprint;

import com.ispf.core.object.PlatformObject;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.Variable;
import com.ispf.server.datasource.DataSourceFunctionSupport;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.plugin.blueprint.SystemIntrinsicBlueprints;
import com.ispf.server.bootstrap.FixtureBlueprintDefinitions;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.AuthorPrincipalResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies built-in variable schemas for platform system object types (embedded structure, not relative-model mixins).
 */
@Service
public class SystemObjectStructureService {

    private final ObjectManager objectManager;
    private final BlueprintRegistry blueprintRegistry;
    private final BlueprintEngine blueprintEngine;
    private ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver;

    public SystemObjectStructureService(
            ObjectManager objectManager,
            BlueprintRegistry blueprintRegistry,
            BlueprintEngine blueprintEngine
    ) {
        this.objectManager = objectManager;
        this.blueprintRegistry = blueprintRegistry;
        this.blueprintEngine = blueprintEngine;
    }

    @Autowired(required = false)
    void setAuthorPrincipalResolver(ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver) {
        this.authorPrincipalResolver = authorPrincipalResolver;
    }

    @Transactional
    public void ensureDataSourceStructure(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.getVariable("schemaName").isEmpty()) {
            applyIntrinsic("data-source-v1", path);
        }
        ensureExecuteQueryFunction(path);
    }

    private void ensureExecuteQueryFunction(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.functions().containsKey(DataSourceFunctionSupport.EXECUTE_QUERY_FUNCTION_NAME)) {
            return;
        }
        node.addFunction(DataSourceFunctionSupport.EXECUTE_QUERY_FUNCTION);
        objectManager.persistNodeTree(path);
    }

    @Transactional
    public void ensureScheduleStructure(String path) {
        if (objectManager.require(path).getVariable("scheduleId").isEmpty()) {
            applyIntrinsic("schedule-v1", path);
        }
        ensureStringVariable(path, "cronExpression", "");
        ensureStringVariable(path, "timeZone", "UTC");
        ensureOwnerVariable(path);
    }

    @Transactional
    public void ensureBindingStructure(String path) {
        if (objectManager.require(path).getVariable("query").isPresent()) {
            return;
        }
        applyIntrinsic("sql-binding-v1", path);
    }

    @Transactional
    public void ensureMigrationStructure(String path) {
        if (objectManager.require(path).getVariable("scriptId").isPresent()) {
            return;
        }
        applyIntrinsic("migration-v1", path);
    }

    @Transactional
    public void ensureDashboardStructure(String path) {
        if (objectManager.require(path).getVariable("layout").isPresent()) {
            return;
        }
        applyIntrinsic("dashboard-v1", path);
    }

    @Transactional
    public void ensureMimicStructure(String path) {
        if (objectManager.require(path).getVariable("diagram").isPresent()) {
            return;
        }
        applyIntrinsic("mimic-v1", path);
    }

    @Transactional
    public void ensureReportStructure(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.getVariable("query").isPresent() || node.getVariable("reportType").isPresent()) {
            return;
        }
        applyIntrinsic("report-v1", path);
    }

    /** Explicit conversion only. Reading a tree report must not install SQL variables. */
    @Transactional
    public void ensureSqlReportStructure(String path) {
        if (objectManager.require(path).getVariable("query").isEmpty()) {
            applyIntrinsic("report-v1", path);
        }
    }

    @Transactional
    public void ensureWorkflowStructure(String path) {
        if (objectManager.require(path).getVariable("bpmnXml").isEmpty()) {
            applyIntrinsic("workflow-v1", path);
        }
        ensureWorkflowExcellenceVariables(path);
        ensureOwnerVariable(path);
    }

    @Transactional
    public void ensureSimModelStructure(String path) {
        if (objectManager.require(path).getVariable("modelJson").isEmpty()) {
            applyIntrinsic("sim-model-v1", path);
        }
        ensureStringVariable(path, "runProgressPct", "0");
        ensureStringVariable(path, "runProgressMessage", "");
        // Platform-visible run mirrors (always written by SimRunResultMirror; sim_* tables remain SoR).
        ensureStringVariable(path, "simLastRunStatus", "");
        ensureStringVariable(path, "simKpiJson", "{}");
        ensureStringVariable(path, "simLastRunId", "");
        ensureStringVariable(path, "simLastResultsHash", "");
        ensureDoubleVariable(path, "simForecastValue", 0.0);
        ensureStringVariable(path, "simForecastMetaJson", "{}");
        ensureOwnerVariable(path);
    }

    private void ensureWorkflowExcellenceVariables(String path) {
        ensureStringVariable(path, "inputSchemaJson", "{}");
        ensureStringVariable(path, "outputSchemaJson", "{}");
        ensureStringVariable(path, "toolDescription", "");
        ensureStringVariable(path, "sideEffectClass", "WRITE");
        ensureStringVariable(path, "retryMaxAttempts", "0");
        ensureStringVariable(path, "retryBackoffSeconds", "30");
        ensureStringVariable(path, "errorWorkflowPath", "");
        ensureStringVariable(path, "webhookSlug", "");
        ensureStringVariable(path, "cronExpression", "");
    }

    /**
     * Creates the {@code owner} variable the first time the structure is ensured (object creation). An existing
     * value, even blank, is never replaced here: ensure also runs on run/invoke paths, and ownership must not pass
     * to whoever happens to trigger it.
     */
    private void ensureOwnerVariable(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.getVariable("owner").isPresent()) {
            return;
        }
        AuthorPrincipalResolver resolver = authorPrincipalResolver != null ? authorPrincipalResolver.getIfAvailable() : null;
        String owner = resolver != null ? resolver.ownerForWrite(null) : null;
        DataSchema schema = DataSchema.builder("owner").field("value", FieldType.STRING).build();
        DataRecord record = DataRecord.single(schema, java.util.Map.of("value", owner != null ? owner : ""));
        node.addVariable(new Variable("owner", schema, true, false, record));
        objectManager.persistNodeTree(path);
    }

    /** Sets {@code owner} when it is missing or blank; used by the one-time upgrade backfill. */
    @Transactional
    public boolean assignOwnerIfBlank(String path, String owner) {
        PlatformObject node = objectManager.require(path);
        var existing = node.getVariable("owner");
        if (existing.isEmpty()) {
            DataSchema schema = DataSchema.builder("owner").field("value", FieldType.STRING).build();
            node.addVariable(new Variable("owner", schema, true, false,
                    DataRecord.single(schema, java.util.Map.of("value", owner))));
            objectManager.persistNodeTree(path);
            return true;
        }
        String current = existing.get().value()
                .map(r -> r.firstRow().get("value"))
                .map(Object::toString)
                .orElse("");
        if (!current.isBlank()) {
            return false;
        }
        DataSchema schema = existing.get().schema() != null
                ? existing.get().schema()
                : DataSchema.builder("owner").field("value", FieldType.STRING).build();
        objectManager.setSystemVariableValue(path, "owner", DataRecord.single(schema, java.util.Map.of("value", owner)));
        return true;
    }

    private void ensureStringVariable(String path, String name, String defaultValue) {
        if (objectManager.require(path).getVariable(name).isPresent()) {
            return;
        }
        DataSchema schema = DataSchema.builder(name).field("value", FieldType.STRING).build();
        DataRecord record = DataRecord.single(schema, java.util.Map.of("value", defaultValue));
        PlatformObject node = objectManager.require(path);
        node.addVariable(new Variable(name, schema, true, true, record));
        objectManager.persistNodeTree(path);
    }

    private void ensureDoubleVariable(String path, String name, double defaultValue) {
        if (objectManager.require(path).getVariable(name).isPresent()) {
            return;
        }
        DataSchema schema = DataSchema.builder(name).field("value", FieldType.DOUBLE).build();
        DataRecord record = DataRecord.single(schema, java.util.Map.of("value", defaultValue));
        PlatformObject node = objectManager.require(path);
        node.addVariable(new Variable(name, schema, true, true, record));
        objectManager.persistNodeTree(path);
    }

    @Transactional
    public void ensureAlertRuleStructure(String path) {
        if (objectManager.require(path).getVariable("targetObjectPath").isEmpty()) {
            applyIntrinsic("alert-rule-v1", path);
        }
        ensureStringVariable(path, "lastNotificationError", "");
    }

    @Transactional
    public void ensureCorrelatorStructure(String path) {
        if (objectManager.require(path).getVariable("patternType").isEmpty()) {
            applyIntrinsic("correlator-v1", path);
        }
        ensureOwnerVariable(path);
    }

    @Transactional
    public void ensureAnalyticsTemplateStructure(String path) {
        if (objectManager.require(path).getVariable("templateId").isPresent()) {
            return;
        }
        applyIntrinsic("analytics-template-v1", path);
    }

    @Transactional
    public void ensureEventFilterStructure(String path) {
        if (objectManager.require(path).getVariable("filterId").isPresent()) {
            return;
        }
        applyIntrinsic("event-filter-v1", path);
    }

    @Transactional
    public void ensureProcessProgramStructure(String path) {
        if (objectManager.require(path).getVariable("programId").isEmpty()) {
            applyIntrinsic("process-program-v1", path);
        }
        ensureStringVariable(path, "targetObjectPath", "");
        ensureStringVariable(path, "outputVariable", "");
        ensureStringVariable(path, "interlockExpression", "");
        ensureStringVariable(path, "lastOutput", "");
        ensureOwnerVariable(path);
    }

    @Transactional
    public void ensureDeviceDriverStructure(String path) {
        PlatformObject node = objectManager.require(path);
        if (node.getVariable("driverId").isEmpty()) {
            blueprintEngine.applyIntrinsicStructure(FixtureBlueprintDefinitions.buildDeviceDriverModel(), path);
            objectManager.persistNodeTree(path);
            return;
        }
        ensureDeviceTimeZoneVariable(path);
        ensureDriverAutoStartVariable(path);
    }

    private void ensureDeviceTimeZoneVariable(String path) {
        if (objectManager.require(path).getVariable("timeZone").isPresent()) {
            return;
        }
        DataSchema schema = DataSchema.builder("timeZone").field("value", FieldType.STRING).build();
        DataRecord record = DataRecord.single(schema, java.util.Map.of("value", ""));
        PlatformObject node = objectManager.require(path);
        node.addVariable(new Variable("timeZone", schema, true, true, record));
        objectManager.persistNodeTree(path);
    }

    private void ensureDriverAutoStartVariable(String path) {
        if (objectManager.require(path).getVariable("driverAutoStart").isPresent()) {
            return;
        }
        DataSchema schema = DataSchema.builder("booleanValue").field("value", FieldType.BOOLEAN).build();
        DataRecord record = DataRecord.single(schema, java.util.Map.of("value", true));
        PlatformObject node = objectManager.require(path);
        node.addVariable(new Variable("driverAutoStart", schema, true, true, record));
        objectManager.persistNodeTree(path);
    }

    private void applyIntrinsic(String blueprintName, String path) {
        blueprintRegistry.findByName(blueprintName).ifPresent(model -> {
            blueprintEngine.applyIntrinsicStructure(model, path);
            objectManager.persistNodeTree(path);
        });
    }
}
