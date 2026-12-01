package com.ispf.plugin.blueprint;

import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.EventLevel;
import com.ispf.core.object.FunctionDescriptor;
import com.ispf.core.object.Variable;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.expression.ExpressionEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BlueprintEngineTest {

    private ObjectTree objectTree;
    private BlueprintEngine engine;

    @BeforeEach
    void setUp() {
        objectTree = new ObjectTree();
        objectTree.register(new PlatformObject(
                UUID.randomUUID().toString(),
                "root.platform",
                ObjectType.CUSTOM,
                "Platform",
                null,
                null
        ));
        objectTree.register(new PlatformObject(
                UUID.randomUUID().toString(),
                "root.platform.devices",
                ObjectType.CUSTOM,
                "Devices",
                null,
                null
        ));

        engine = new BlueprintEngine(
                new BlueprintRegistry(),
                objectTree,
                new ExpressionEngine()
        );
    }

    @Test
    void createReplacesADefinitionWhoseCatalogNodeWasDeleted() {
        BlueprintRegistry registry = new BlueprintRegistry();
        BlueprintEngine local = new BlueprintEngine(registry, objectTree, new ExpressionEngine());
        BlueprintDefinition first = instanceBlueprint("migrationss");
        local.createBlueprint(first);
        objectTree.delete(first.catalogObjectPath());

        BlueprintDefinition second = local.createBlueprint(instanceBlueprint("migrationss"));

        assertThat(registry.findByName("migrationss")).contains(second);
        assertThat(second.id()).isNotEqualTo(first.id());
    }

    @Test
    void createRejectsANameWhileTheCatalogNodeExists() {
        BlueprintEngine local = new BlueprintEngine(new BlueprintRegistry(), objectTree, new ExpressionEngine());
        local.createBlueprint(instanceBlueprint("migrationss"));

        assertThatThrownBy(() -> local.createBlueprint(instanceBlueprint("migrationss")))
                .isInstanceOf(BlueprintException.class)
                .hasMessageContaining("migrationss");
    }

    @Test
    void deletingACatalogNodeReleasesNestedBlueprintDefinitions() {
        BlueprintRegistry registry = new BlueprintRegistry();
        BlueprintEngine local = new BlueprintEngine(registry, objectTree, new ExpressionEngine());
        local.createBlueprint(instanceBlueprint("migrationss"));

        assertThat(local.removeDefinitionsForDeletedPath("root.platform.instance-types"))
                .extracting(BlueprintDefinition::name)
                .containsExactly("migrationss");
        assertThat(registry.findByName("migrationss")).isEmpty();
    }

    @Test
    void createsAndAppliesRelativeModel() {
        DataSchema temperatureSchema = DataSchema.builder("temperature")
                .field("value", FieldType.DOUBLE)
                .field("unit", FieldType.STRING)
                .build();

        BlueprintDefinition model = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "mqtt-sensor-v1",
                "MQTT temperature sensor",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(BlueprintVariableDefinition.withHistory(
                        "temperature",
                        "Current temperature",
                        "telemetry",
                        temperatureSchema,
                        true,
                        true, DataRecord.single(temperatureSchema, Map.of("value", 0.0, "unit", "C"))
                )),
                List.of(new EventDescriptor(
                        "thresholdExceeded",
                        "Threshold exceeded",
                        temperatureSchema,
                        EventLevel.WARNING
                )),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(model);

        PlatformObject device = new PlatformObject(
                UUID.randomUUID().toString(),
                "root.platform.devices.sensor-1",
                ObjectType.DEVICE,
                "sensor-1",
                null,
                null
        );
        objectTree.register(device);

        BlueprintApplyResult result = engine.applyBlueprint(model.id(), device.path());

        assertThat(result.attachment().blueprintName()).isEqualTo("mqtt-sensor-v1");
        assertThat(device.getVariable("temperature")).isPresent();
        assertThat(device.events()).containsKey("thresholdExceeded");
    }

    @Test
    void applyMixinModelsSkipsBlankApplicabilityExpression() {
        DataSchema temperatureSchema = DataSchema.builder("temperature")
                .field("value", FieldType.DOUBLE)
                .build();

        BlueprintDefinition model = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "auto-skip-sensor",
                "Sensor without applicability CEL",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(BlueprintVariableDefinition.of(
                        "temperature",
                        "Current temperature",
                        "telemetry",
                        temperatureSchema,
                        true,
                        true, DataRecord.single(temperatureSchema, Map.of("value", 0.0))
                )),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(model);

        PlatformObject device = new PlatformObject(
                UUID.randomUUID().toString(),
                "root.platform.devices.auto-skip",
                ObjectType.DEVICE,
                "auto-skip",
                null,
                null
        );
        objectTree.register(device);

        List<BlueprintApplyResult> applied = engine.applyMixinBlueprints(device.path());

        assertThat(applied).isEmpty();
        assertThat(device.getVariable("temperature")).isEmpty();
    }

    @Test
    void applyMixinModelsUsesApplicabilityExpression() {
        DataSchema flagSchema = DataSchema.builder("flag")
                .field("value", FieldType.BOOLEAN)
                .build();

        BlueprintDefinition matching = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "cel-match",
                "Applies when flag is true",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "self.flag.value == true",
                List.of(BlueprintVariableDefinition.of(
                        "matched",
                        "Matched marker",
                        "meta",
                        flagSchema,
                        true,
                        false,
                        DataRecord.single(flagSchema, Map.of("value", true))
                )),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        BlueprintDefinition nonMatching = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "cel-no-match",
                "Applies when flag is false",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "self.flag.value == false",
                List.of(BlueprintVariableDefinition.of(
                        "nonMatched",
                        "Non-matched marker",
                        "meta",
                        flagSchema,
                        true,
                        false,
                        DataRecord.single(flagSchema, Map.of("value", false))
                )),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(matching);
        engine.createBlueprint(nonMatching);

        PlatformObject device = new PlatformObject(
                UUID.randomUUID().toString(),
                "root.platform.devices.cel-device",
                ObjectType.DEVICE,
                "cel-device",
                null,
                null
        );
        objectTree.register(device);
        device.addVariable(new Variable(
                "flag",
                flagSchema,
                true,
                false,
                DataRecord.single(flagSchema, Map.of("value", true))
        ));

        List<BlueprintApplyResult> applied = engine.applyMixinBlueprints(device.path());

        assertThat(applied).hasSize(1);
        assertThat(applied.getFirst().attachment().blueprintName()).isEqualTo("cel-match");
        assertThat(device.getVariable("matched")).isPresent();
        assertThat(device.getVariable("nonMatched")).isEmpty();
    }

    @Test
    void intrinsicModelsSkipCatalogAndappliedBlueprintIds() {
        objectTree.register(new PlatformObject(
                UUID.randomUUID().toString(),
                BlueprintCatalogRoots.MIXIN,
                ObjectType.BLUEPRINT,
                "Mixin Blueprints",
                null,
                null
        ));
        objectTree.register(new PlatformObject(
                UUID.randomUUID().toString(),
                "root.platform.data-sources",
                ObjectType.DATA_SOURCES,
                "Data Sources",
                null,
                null
        ));

        BlueprintDefinition intrinsic = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "data-source-v1",
                "Data source schema",
                BlueprintType.MIXIN,
                ObjectType.DATA_SOURCE,
                "",
                List.of(BlueprintVariableDefinition.of(
                        "schemaName",
                        "Schema",
                        "config",
                        DataSchema.builder("stringValue").field("value", FieldType.STRING).build(),
                        true,
                        true,
                        DataRecord.single(
                                DataSchema.builder("stringValue").field("value", FieldType.STRING).build(),
                                Map.of("value", "public")
                        )
                )),
                List.of(),
                List.of(),
                List.of(),
                SystemIntrinsicBlueprints.parameters(),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(intrinsic);

        assertThat(objectTree.findByPath("root.platform.mixin-blueprints.data-source-v1")).isEmpty();

        PlatformObject dataSource = new PlatformObject(
                UUID.randomUUID().toString(),
                "root.platform.data-sources.app1",
                ObjectType.DATA_SOURCE,
                "app1",
                null,
                null
        );
        objectTree.register(dataSource);

        BlueprintApplyResult result = engine.applyIntrinsicStructure(intrinsic, dataSource.path());

        assertThat(result.attachment()).isNull();
        assertThat(dataSource.getVariable("schemaName")).isPresent();
        assertThat(dataSource.appliedBlueprintIds()).isEmpty();
    }

    @Test
    void instantiatesInstanceModel() {
        BlueprintDefinition model = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "pump-controller",
                "Pump controller",
                BlueprintType.INSTANCE,
                ObjectType.DEVICE,
                "",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(model);

        BlueprintApplyResult result = engine.instantiateBlueprint(
                model.id(),
                "root.platform.devices",
                "pump-01",
                Map.of()
        );
        PlatformObject instance = objectTree.require("root.platform.devices.pump-01");

        assertThat(instance.path()).isEqualTo("root.platform.devices.pump-01");
        assertThat(instance.templateId()).contains(model.id());
        assertThat(result.attachment().blueprintId()).isEqualTo(model.id());
    }

    @Test
    void rejectsRelativeInstantiation() {
        BlueprintDefinition model = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "relative-only",
                "",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(model);

        assertThatThrownBy(() -> engine.instantiateBlueprint(
                model.id(),
                "root.platform.devices",
                "x",
                Map.of()
        )).isInstanceOf(BlueprintException.class);
    }

    @Test
    void bindingRulesStoredOnModel() {
        DataSchema alarmSchema = DataSchema.builder("alarmActive")
                .field("value", FieldType.BOOLEAN)
                .build();
        DataSchema thresholdSchema = DataSchema.builder("threshold")
                .field("value", FieldType.DOUBLE)
                .build();

        BlueprintDefinition model = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "sensor",
                "",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(
                        BlueprintVariableDefinition.of(
                                "alarmActive",
                                "",
                                "status",
                                alarmSchema,
                                true,
                                false,
                                DataRecord.single(alarmSchema, Map.of("value", false))
                        ),
                        BlueprintVariableDefinition.of(
                                "temperaturePercent",
                                "",
                                "telemetry",
                                thresholdSchema,
                                true,
                                false,
                                DataRecord.single(thresholdSchema, Map.of("value", 0.0))
                        )
                ),
                List.of(),
                List.of(),
                List.of(
                        BlueprintBindingRule.of("alarm-active", "alarmActive", "self.temperature.value > self.threshold.value"),
                        BlueprintBindingRule.of("temperature-percent", "temperaturePercent", "scale(temperature, 0, 100, 0, 1)")
                ),
                Map.of(),
                Instant.now(),
                Instant.now()
        );

        assertThat(model.bindingRules()).hasSize(2);
        assertThat(model.bindingRules().getFirst().targetVariable()).isEqualTo("alarmActive");
    }

    @Test
    void appliesModelInheritanceChain() {
        DataSchema baseSchema = DataSchema.builder("temperature")
                .field("value", FieldType.DOUBLE)
                .build();
        BlueprintDefinition base = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "sensor-base-v1",
                "Base sensor",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(BlueprintVariableDefinition.of(
                        "temperature",
                        "Temperature",
                        "telemetry",
                        baseSchema,
                        true,
                        true, DataRecord.single(baseSchema, Map.of("value", 0.0))
                )),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        BlueprintDefinition extension = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "sensor-vendor-v1",
                "Vendor extension",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(BlueprintVariableDefinition.of(
                        "vendorId",
                        "Vendor id",
                        "meta",
                        DataSchema.builder("vendorId").field("value", FieldType.STRING).build(),
                        true,
                        true, DataRecord.single(
                                DataSchema.builder("vendorId").field("value", FieldType.STRING).build(),
                                Map.of("value", "ACME")
                        )
                )),
                List.of(),
                List.of(),
                List.of(),
                Map.of("extendsBlueprintId", base.id()),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(base);
        engine.createBlueprint(extension);

        PlatformObject device = new PlatformObject(
                UUID.randomUUID().toString(),
                "root.platform.devices.vendor-sensor",
                ObjectType.DEVICE,
                "vendor-sensor",
                null,
                null
        );
        objectTree.register(device);

        engine.applyBlueprint(extension.id(), device.path());

        assertThat(device.getVariable("temperature")).isPresent();
        assertThat(device.getVariable("vendorId")).isPresent();
    }

    @Test
    void applyRecordsOwnershipAndDetachRemovesOwnedVariables() {
        DataSchema schema = DataSchema.builder("stringValue").field("value", FieldType.STRING).build();
        BlueprintDefinition model = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "owned-mixin",
                "Owned mixin",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(BlueprintVariableDefinition.of(
                        "sysName", "name", "telemetry", schema, true, true,
                        DataRecord.single(schema, Map.of("value", ""))
                )),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(model);
        PlatformObject device = new PlatformObject(
                UUID.randomUUID().toString(),
                "root.platform.devices.host-1",
                ObjectType.DEVICE,
                "host-1",
                null,
                null
        );
        objectTree.register(device);

        engine.applyBlueprint(model.id(), device.path());
        assertThat(device.blueprintContribution(model.id())).isPresent();
        assertThat(device.ownerOfVariable("sysName")).contains(model.id());

        BlueprintDetachResult detach = engine.detachBlueprint(model.id(), device.path());
        assertThat(detach.detached()).isTrue();
        assertThat(detach.removedVariables()).contains("sysName");
        assertThat(device.getVariable("sysName")).isEmpty();
        assertThat(device.appliedBlueprintIds()).doesNotContain(model.id());
    }

    @Test
    void detachSkipsVariableStolenByLaterMixin() {
        DataSchema schema = DataSchema.builder("stringValue").field("value", FieldType.STRING).build();
        BlueprintDefinition first = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "first-mixin",
                "",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(BlueprintVariableDefinition.of(
                        "shared", "shared", "telemetry", schema, true, true,
                        DataRecord.single(schema, Map.of("value", "a"))
                )),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        BlueprintDefinition second = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "second-mixin",
                "",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(BlueprintVariableDefinition.of(
                        "shared", "shared", "telemetry", schema, true, true,
                        DataRecord.single(schema, Map.of("value", "b"))
                )),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(first);
        engine.createBlueprint(second);
        PlatformObject device = new PlatformObject(
                UUID.randomUUID().toString(),
                "root.platform.devices.host-2",
                ObjectType.DEVICE,
                "host-2",
                null,
                null
        );
        objectTree.register(device);

        engine.applyBlueprint(first.id(), device.path());
        engine.applyBlueprint(second.id(), device.path());
        assertThat(device.ownerOfVariable("shared")).contains(second.id());
        assertThat(device.blueprintContribution(first.id()).orElseThrow().variables()).doesNotContain("shared");

        BlueprintDetachResult detach = engine.detachBlueprint(first.id(), device.path());
        assertThat(detach.detached()).isTrue();
        assertThat(detach.removedVariables()).doesNotContain("shared");
        assertThat(device.getVariable("shared")).isPresent();
        assertThat(device.ownerOfVariable("shared")).contains(second.id());
    }

    @Test
    void legacyDetachWithoutOwnershipSkipsHardDelete() {
        DataSchema schema = DataSchema.builder("stringValue").field("value", FieldType.STRING).build();
        BlueprintDefinition model = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "legacy-mixin",
                "",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(BlueprintVariableDefinition.of(
                        "legacyVar", "legacy", "telemetry", schema, true, true,
                        DataRecord.single(schema, Map.of("value", "x"))
                )),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(model);
        PlatformObject device = new PlatformObject(
                UUID.randomUUID().toString(),
                "root.platform.devices.host-legacy",
                ObjectType.DEVICE,
                "host-legacy",
                null,
                null
        );
        objectTree.register(device);
        device.addVariable(new Variable(
                "legacyVar",
                schema,
                true,
                true,
                DataRecord.single(schema, Map.of("value", "x"))
        ));
        device.addAppliedBlueprintId(model.id());

        BlueprintDetachResult detach = engine.detachBlueprint(model.id(), device.path());
        assertThat(detach.detached()).isTrue();
        assertThat(detach.removedVariables()).isEmpty();
        assertThat(detach.skippedNames()).anyMatch(s -> s.contains("legacyVar") && s.contains("no-ownership"));
        assertThat(device.getVariable("legacyVar")).isPresent();
        assertThat(device.appliedBlueprintIds()).doesNotContain(model.id());
    }

    @Test
    void ensureSingletonPreservesRuntimeAuditFlags() {
        BlueprintDefinition model = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "audit-hub-v1",
                "hub",
                BlueprintType.SINGLETON,
                ObjectType.CUSTOM,
                "",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(model);
        PlatformObject hub = objectTree.require(BlueprintEngine.singletonInstancePath(model));
        hub.setBindingAuditEnabled(true);
        hub.setFunctionAuditEnabled(true);
        hub.setEventJournalEnabled(true);

        engine.updateBlueprint(model);
        engine.refreshBlueprintCatalogNodes();
        PlatformObject after = objectTree.require(BlueprintEngine.singletonInstancePath(model));

        assertThat(after.bindingAuditEnabled()).isTrue();
        assertThat(after.functionAuditEnabled()).isTrue();
        assertThat(after.eventJournalEnabled()).isTrue();
    }

    @Test
    void updateSingletonPreservesExistingFunctionInvokeRolesWhenBlueprintOmitsRoles() {
        DataSchema inSchema = DataSchema.builder("in").field("x", FieldType.STRING).build();
        DataSchema outSchema = DataSchema.builder("out").field("error_code", FieldType.STRING).build();
        FunctionDescriptor fnV1 = new FunctionDescriptor(
                "adminOp",
                "v1",
                inSchema,
                outSchema,
                "expression",
                "'v1'",
                null,
                "1",
                List.of()
        );
        BlueprintDefinition v1 = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "roles-hub-v1",
                "hub",
                BlueprintType.SINGLETON,
                ObjectType.CUSTOM,
                "",
                List.of(),
                List.of(),
                List.of(fnV1),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(v1);

        String hubPath = BlueprintEngine.singletonInstancePath(v1);
        PlatformObject hub = objectTree.require(hubPath);
        hub.addFunction(new FunctionDescriptor(
                "adminOp",
                "v1",
                inSchema,
                outSchema,
                "expression",
                "'v1'",
                null,
                "1",
                List.of("admin")
        ));

        FunctionDescriptor fnV2 = new FunctionDescriptor(
                "adminOp",
                "v2",
                inSchema,
                outSchema,
                "expression",
                "'v2'",
                null,
                "2",
                List.of()
        );
        BlueprintDefinition v2 = new BlueprintDefinition(
                v1.id(),
                v1.name(),
                "hub",
                BlueprintType.SINGLETON,
                ObjectType.CUSTOM,
                "",
                List.of(),
                List.of(),
                List.of(fnV2),
                List.of(),
                Map.of(),
                v1.createdAt(),
                Instant.now()
        );
        engine.updateBlueprint(v2);

        FunctionDescriptor merged = objectTree.require(hubPath).functions().get("adminOp");
        assertThat(merged).isNotNull();
        assertThat(merged.sourceBody()).isEqualTo("'v2'");
        assertThat(merged.invokeRoles()).containsExactly("admin");
    }

    @Test
    void inheritanceChildOverridesParentDefaultValueAndRecordsFullOwnership() {
        DataSchema doubleSchema = DataSchema.builder("doubleValue").field("value", FieldType.DOUBLE).build();
        BlueprintDefinition base = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "base-sensor-test",
                "",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(
                        BlueprintVariableDefinition.of(
                                "temperature", "", "telemetry", doubleSchema, true, true,
                                DataRecord.single(doubleSchema, Map.of("value", 20.0))
                        ),
                        BlueprintVariableDefinition.of(
                                "threshold", "", "config", doubleSchema, true, true,
                                DataRecord.single(doubleSchema, Map.of("value", 35.0))
                        )
                ),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        BlueprintDefinition child = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "vendor-sensor-test",
                "",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(
                        BlueprintVariableDefinition.of(
                                "threshold", "", "config", doubleSchema, true, true,
                                DataRecord.single(doubleSchema, Map.of("value", 40.0))
                        )
                ),
                List.of(),
                List.of(),
                List.of(),
                Map.of("extendsBlueprintId", base.id()),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(base);
        engine.createBlueprint(child);

        PlatformObject device = new PlatformObject(
                UUID.randomUUID().toString(),
                "root.platform.devices.inherited-dev",
                ObjectType.DEVICE,
                "inherited-dev",
                null,
                null
        );
        objectTree.register(device);

        engine.applyBlueprint(child.id(), device.path());

        assertThat(device.getVariable("threshold").orElseThrow().value().orElseThrow().firstRow().get("value"))
                .isEqualTo(40.0);
        assertThat(device.blueprintContribution(child.id()).orElseThrow().variables())
                .containsExactlyInAnyOrder("temperature", "threshold");

        BlueprintDetachResult detach = engine.detachBlueprint(child.id(), device.path());
        assertThat(detach.removedVariables()).containsExactlyInAnyOrder("temperature", "threshold");
        assertThat(device.getVariable("temperature")).isEmpty();
        assertThat(device.getVariable("threshold")).isEmpty();
    }

    @Test
    void inheritanceCycleIsRejected() {
        BlueprintDefinition a = new BlueprintDefinition(
                "cycle-a-id",
                "cycle-a",
                "",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Map.of("extendsBlueprintId", "cycle-b"),
                Instant.now(),
                Instant.now()
        );
        BlueprintDefinition b = new BlueprintDefinition(
                "cycle-b-id",
                "cycle-b",
                "",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Map.of("extendsBlueprintId", "cycle-a-id"),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(a);

        assertThatThrownBy(() -> engine.createBlueprint(b))
                .isInstanceOf(BlueprintException.class)
                .hasMessageContaining("cycle");
    }

    @Test
    void updateSingletonPreservesLiveVariableValueRolesPolicyAndEventInvokeRoles() {
        DataSchema doubleSchema = DataSchema.builder("doubleValue").field("value", FieldType.DOUBLE).build();
        BlueprintDefinition v1 = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "stateful-hub-v1",
                "hub",
                BlueprintType.SINGLETON,
                ObjectType.CUSTOM,
                "",
                List.of(BlueprintVariableDefinition.of(
                        "setpoint", "v1", "config", doubleSchema, true, true,
                        DataRecord.single(doubleSchema, Map.of("value", 10.0))
                )),
                List.of(new EventDescriptor("alarm", "v1", doubleSchema, EventLevel.WARNING, List.of())),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(v1);

        String hubPath = BlueprintEngine.singletonInstancePath(v1);
        PlatformObject hub = objectTree.require(hubPath);
        Variable liveVar = hub.getVariable("setpoint").orElseThrow()
                .withDefinition(
                        true,
                        true,
                        false,
                        null,
                        com.ispf.core.object.HistorySampleMode.ALL_VALUES,
                        true,
                        com.ispf.core.object.VariableStorageMode.TRANSIENT,
                        "ON_CHANGE",
                        List.of("operator"),
                        List.of("admin")
                );
        liveVar.setValue(DataRecord.single(doubleSchema, Map.of("value", 77.5)));
        Instant stampedAt = liveVar.updatedAt().orElseThrow();
        hub.addVariable(liveVar);
        hub.addEvent(new EventDescriptor("alarm", "v1", doubleSchema, EventLevel.WARNING, List.of("operator")));

        BlueprintDefinition v2 = new BlueprintDefinition(
                v1.id(),
                v1.name(),
                "hub",
                BlueprintType.SINGLETON,
                ObjectType.CUSTOM,
                "",
                List.of(BlueprintVariableDefinition.withHistory(
                        "setpoint", "v2", "config", doubleSchema, true, true,
                        DataRecord.single(doubleSchema, Map.of("value", 10.0)), 30
                )),
                List.of(new EventDescriptor("alarm", "v2", doubleSchema, EventLevel.CRITICAL, List.of())),
                List.of(),
                List.of(),
                Map.of(),
                v1.createdAt(),
                Instant.now()
        );
        engine.updateBlueprint(v2);

        Variable afterVar = objectTree.require(hubPath).getVariable("setpoint").orElseThrow();
        assertThat(afterVar.value().orElseThrow().firstRow().get("value")).isEqualTo(77.5);
        assertThat(afterVar.updatedAt()).contains(stampedAt);
        assertThat(afterVar.readRoles()).containsExactly("operator");
        assertThat(afterVar.writeRoles()).containsExactly("admin");
        assertThat(afterVar.storageMode()).isEqualTo(com.ispf.core.object.VariableStorageMode.TRANSIENT);
        assertThat(afterVar.historySampleMode()).isEqualTo(com.ispf.core.object.HistorySampleMode.ALL_VALUES);
        assertThat(afterVar.includePreviousValueInEvent()).isTrue();
        assertThat(afterVar.telemetryPublishModeOverride()).contains("ON_CHANGE");
        assertThat(afterVar.historyEnabled()).isTrue();
        assertThat(afterVar.historyRetentionDays()).contains(30);

        EventDescriptor afterEvt = objectTree.require(hubPath).events().get("alarm");
        assertThat(afterEvt.level()).isEqualTo(EventLevel.CRITICAL);
        assertThat(afterEvt.invokeRoles()).containsExactly("operator");
    }

    @Test
    void mixinRejectsSqlBindingsAndAlertRules() {
        BlueprintDefinition withSql = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "bad-sql-mixin",
                "",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(new BlueprintSqlBindingTemplate("v", "SELECT 1 AS value", "root.platform.data-sources.x", 1000L, "value")),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        assertThatThrownBy(() -> engine.createBlueprint(withSql))
                .isInstanceOf(BlueprintException.class)
                .hasMessageContaining("sqlBindings");
    }

    @Test
    void removeAttachmentsForDeletedSubtreeDropsDescendantsOnly() {
        BlueprintDefinition mixin = new BlueprintDefinition(
                UUID.randomUUID().toString(),
                "subtree-mixin",
                "",
                BlueprintType.MIXIN,
                ObjectType.DEVICE,
                "",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Instant.now(),
                Instant.now()
        );
        engine.createBlueprint(mixin);
        PlatformObject line1 = new PlatformObject("l1", "root.platform.devices.line-1", ObjectType.DEVICE, "l1", "", null);
        PlatformObject child = new PlatformObject("c1", "root.platform.devices.line-1.dev-1", ObjectType.DEVICE, "c1", "", null);
        PlatformObject line10 = new PlatformObject("l10", "root.platform.devices.line-10", ObjectType.DEVICE, "l10", "", null);
        objectTree.register(line1);
        objectTree.register(child);
        objectTree.register(line10);
        engine.applyBlueprint(mixin.id(), line1.path());
        engine.applyBlueprint(mixin.id(), child.path());
        engine.applyBlueprint(mixin.id(), line10.path());

        engine.removeAttachmentsForDeletedSubtree("root.platform.devices.line-1");

        assertThat(engine.attachments())
                .extracting(BlueprintAttachment::objectPath)
                .containsExactly("root.platform.devices.line-10");
    }

    @Test
    void blueprintsInheritOnlyFromPlatformOrSameTenantParents() {
        BlueprintRegistry registry = new BlueprintRegistry();
        BlueprintEngine local = new BlueprintEngine(registry, objectTree, new ExpressionEngine());
        BlueprintDefinition platformBase = local.createBlueprint(instanceBlueprint("platformbase", Map.of()));
        BlueprintDefinition alphaBase = local.createBlueprint(instanceBlueprint("alphabase",
                Map.of(BlueprintEngine.OWNER_TENANT_PARAM, "alpha", "extendsBlueprintId", platformBase.id())));

        BlueprintDefinition alphaChild = local.createBlueprint(instanceBlueprint("alphachild",
                Map.of(BlueprintEngine.OWNER_TENANT_PARAM, "alpha", "extendsBlueprintId", alphaBase.id())));
        assertThat(local.resolveInheritanceChain(alphaChild)).extracting(BlueprintDefinition::name)
                .containsExactly("platformbase", "alphabase", "alphachild");

        for (String ref : List.of(alphaBase.id(), alphaBase.name())) {
            assertThatThrownBy(() -> local.createBlueprint(instanceBlueprint("betachild",
                    Map.of(BlueprintEngine.OWNER_TENANT_PARAM, "beta", "extendsBlueprintId", ref))))
                    .isInstanceOf(BlueprintException.class)
                    .hasMessageContaining("Parent model not found");
            assertThatThrownBy(() -> local.createBlueprint(instanceBlueprint("platformchild",
                    Map.of("extendsBlueprintId", ref))))
                    .isInstanceOf(BlueprintException.class)
                    .hasMessageContaining("Parent model not found");
        }
        assertThat(registry.findByName("betachild")).isEmpty();

        BlueprintDefinition betaShadow = instanceBlueprint("betashadow",
                Map.of(BlueprintEngine.OWNER_TENANT_PARAM, "beta", "extendsBlueprintId", alphaChild.id()));
        assertThatThrownBy(() -> BlueprintEngine.resolveInheritanceChain(betaShadow, registry))
                .isInstanceOf(BlueprintException.class)
                .hasMessageContaining("Parent model not found");
    }

    private static BlueprintDefinition instanceBlueprint(String name) {
        return instanceBlueprint(name, Map.of());
    }

    private static BlueprintDefinition instanceBlueprint(String name, Map<String, String> parameters) {
        return new BlueprintDefinition(
                UUID.randomUUID().toString(),
                name,
                "",
                BlueprintType.INSTANCE,
                ObjectType.CUSTOM,
                "",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                parameters,
                Instant.now(),
                Instant.now()
        );
    }
}
