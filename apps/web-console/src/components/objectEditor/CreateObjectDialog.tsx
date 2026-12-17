import { useId, useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import DriverConfigurationFields from "../DriverConfigurationFields";
import DeviceSetupResult from "./DeviceSetupResult";
import { useMutation, useQuery } from "@tanstack/react-query";
import { Alert, Button, Checkbox, Form, Steps, Input, InputNumber, Modal, Select, Space, Typography } from "antd";
import { createObject, createEventFilter, fetchVariables, upsertFunction } from "../../api";
import { buildObjectQueryRunFunction } from "../../utils/object/objectQueryDefaults";
import {
  createBlueprint,
  fetchInstanceTypes,
  fetchMixinBlueprints,
  instantiateBlueprint,
} from "../../api/blueprints";
import { registerApplication } from "../../api/applications";
import { saveReportDefinition } from "../../api/reports";
import { createOperatorApp } from "../../api/operatorApps";
import { installVirtClusterPreset } from "../../api/platformPresets";
import {
  applyDashboardLayoutTemplate,
  fetchDashboardLayoutTemplates,
} from "../../api/dashboardsCore";
import { useDataSourceOptions } from "../platform/useDataSourceOptions";
import {
  createDataSource,
  createMigration,
  createSqlBinding,
} from "../../api/platformSql";
import DataSourceConnectionFields from "../platform/DataSourceConnectionFields";
import { isDataSourceConnectionValid } from "../platform/dataSourceConnectionValidation";
import type { DataSourceConnectionMode } from "../platform/dataSourceConnectionValidation";
import { createSchedule } from "../../api/platformSchedules";
import { fetchDrivers } from "../../api/drivers";
import { formatDriverConfigJson, parseDriverConfigJson, validPollInterval } from "../../utils/driverDefaults";
import DriverHonestyBadges from "../DriverHonestyBadges";
import { formatDriverOptionLabel } from "../driverOptionLabel";
import {
  applicationObjectPath,
  BLUEPRINT_TARGET_OBJECT_TYPES,
  blueprintKindForCatalog,
  defaultObjectTypeForParent,
  instanceTypeFilterForParent,
  instanceTypeTargetsForParent,
  platformTypesForParent,
  operatorAppObjectPath,
  resolveCreateDialogMode,
  showsCreateTypeField,
} from "../../utils/object/createObjectMode";
import { ObjectFunctionSelect, ObjectPathField } from "../../ui/index";
import type { BlueprintDto } from "../../types/blueprints";
import type { ObjectType } from "../../types";
import { isTechnicalIdentifier } from "../../utils/ui/technicalIdentifier";

const INSTANCE_TYPE_PREFIX = "instance:";

const DEFAULT_POLL_INTERVAL_MS = 5000;

function mixinOptionsForVirtualDevice(models: BlueprintDto[]): BlueprintDto[] {
  return models
    .filter(
      (model) =>
        model.type === "MIXIN"
        && (!model.targetObjectType
          || model.targetObjectType === "DEVICE"
          || model.targetObjectType === "CUSTOM"),
    )
    .sort((a, b) => a.name.localeCompare(b.name));
}

function defaultVirtualMixinName(models: BlueprintDto[]): string {
  const options = mixinOptionsForVirtualDevice(models);
  const preferred = options.find((model) => model.name === "virtual-lab-v1");
  return preferred?.name ?? options[0]?.name ?? "";
}

interface CreateObjectDialogProps {
  parentPath: string;
  presetType?: ObjectType;
  onClose: () => void;
  onCreated: (path: string) => void;
}

export default function CreateObjectDialog({
  parentPath,
  presetType,
  onClose,
  onCreated,
}: CreateObjectDialogProps) {
  const formId = useId();
  const { t } = useTranslation(["explorer", "common", "platform", "scada"]);
  const mode = resolveCreateDialogMode(parentPath);
  const blueprintKind = blueprintKindForCatalog(parentPath);
  const isMimicCatalog = parentPath.endsWith(".mimics");
  const [name, setName] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [description, setDescription] = useState("");
  const [blueprintTarget, setBlueprintTarget] = useState<ObjectType>("CUSTOM");
  const [type, setType] = useState<ObjectType>(() => defaultObjectTypeForParent(parentPath));
  const [typeSelection, setTypeSelection] = useState<string>(() => defaultObjectTypeForParent(parentPath));

  useEffect(() => {
    const defaultType = presetType ?? defaultObjectTypeForParent(parentPath);
    setType(defaultType);
    setTypeSelection(defaultType);
  }, [parentPath, presetType]);
  const [driverId, setDriverId] = useState("virtual");
  const [virtualMixinTemplateName, setVirtualMixinTemplateName] = useState("");
  const [pollIntervalMs, setPollIntervalMs] = useState<number | null>(DEFAULT_POLL_INTERVAL_MS);
  const [configs, setConfigs] = useState<Record<string, string>>({});
  const [step, setStep] = useState(0);
  const [autoStart, setAutoStart] = useState(true);
  const [createdPath, setCreatedPath] = useState("");
  const advancing = useRef(false);
  const stepHeading = useRef<HTMLDivElement>(null);
  useEffect(() => {
    advancing.current = false;
    if (!stepHeading.current) return;
    stepHeading.current.closest(".ant-modal-body")?.scrollTo(0, 0);
    if (step > 0) stepHeading.current.focus({ preventScroll: true });
  }, [step]);
  const [mixinChosen, setMixinChosen] = useState(false);
  const [reportDataSourcePath, setReportDataSourcePath] = useState("root.platform.data-sources.demo");
  const [schemaName, setSchemaName] = useState("");
  const [dataSourceConnectionMode, setDataSourceConnectionMode] = useState<DataSourceConnectionMode>("internal");
  const [dataSourceJdbcUrl, setDataSourceJdbcUrl] = useState("");
  const [dataSourceJdbcDriverClass, setDataSourceJdbcDriverClass] = useState("");
  const [dataSourceJdbcUsername, setDataSourceJdbcUsername] = useState("");
  const [dataSourceJdbcPassword, setDataSourceJdbcPassword] = useState("");
  const [dataSourcePoolSize, setDataSourcePoolSize] = useState(5);
  const [scriptId, setScriptId] = useState("");
  const [migrationVersion, setMigrationVersion] = useState("1.0.0");
  const [migrationDataSourcePath, setMigrationDataSourcePath] = useState("");
  const [migrationSql, setMigrationSql] = useState("");
  const [bindingTargetPath, setBindingTargetPath] = useState("");
  const [bindingVariable, setBindingVariable] = useState("value");
  const [bindingDataSourcePath, setBindingDataSourcePath] = useState("");
  const [bindingQuery, setBindingQuery] = useState("SELECT 1 AS cnt");
  const [scheduleIntervalMs, setScheduleIntervalMs] = useState(60_000);
  const [scheduleObjectPath, setScheduleObjectPath] = useState("root.platform.devices.demo-sensor-01");
  const [scheduleFunctionName, setScheduleFunctionName] = useState("");
  const [dashboardLayoutTemplate, setDashboardLayoutTemplate] = useState("");
  const nameValid = isTechnicalIdentifier(name, "pathSegment");

  const dataSourcesQuery = useDataSourceOptions(
    mode === "report" || mode === "sql-binding" || mode === "migration",
  );

  const dataSourceSelectOptions = useMemo(
    () => [
      { value: "", label: t("platform:sqlBinding.selectPlaceholder") },
      ...(dataSourcesQuery.data ?? []).map((source) => ({
        value: source.path,
        label: `${source.displayName} (${source.path})`,
      })),
    ],
    [dataSourcesQuery.data, t],
  );

  const bindingTargetPathTrimmed = bindingTargetPath.trim();
  const bindingTargetVariablesQuery = useQuery({
    queryKey: ["variables", bindingTargetPathTrimmed],
    queryFn: () => fetchVariables(bindingTargetPathTrimmed),
    enabled: mode === "sql-binding" && bindingTargetPathTrimmed.length > 0,
  });

  const bindingVariableNames = useMemo(() => {
    const list = bindingTargetVariablesQuery.data ?? [];
    return list
      .filter((variable) => variable.writable)
      .map((variable) => variable.name)
      .sort((left, right) => left.localeCompare(right));
  }, [bindingTargetVariablesQuery.data]);

  const bindingVariableSelectOptions = useMemo(() => {
    const options = bindingVariableNames.map((name) => ({ value: name, label: name }));
    if (bindingVariable && !bindingVariableNames.includes(bindingVariable)) {
      options.unshift({ value: bindingVariable, label: bindingVariable });
    }
    return options;
  }, [bindingVariable, bindingVariableNames]);

  useEffect(() => {
    if (mode !== "sql-binding" || bindingVariableNames.length === 0) {
      return;
    }
    setBindingVariable((current) => {
      if (current && bindingVariableNames.includes(current)) {
        return current;
      }
      if (bindingVariableNames.includes("value")) {
        return "value";
      }
      return bindingVariableNames[0];
    });
  }, [mode, bindingTargetPathTrimmed, bindingVariableNames]);
  const dashboardTemplatesQuery = useQuery({
    queryKey: ["dashboard-layout-templates"],
    queryFn: fetchDashboardLayoutTemplates,
    staleTime: 60_000,
    enabled: mode === "object" && type === "DASHBOARD",
  });

  const dialogTitle = useMemo(() => {
    switch (mode) {
      case "application":
        return t("dialog.newDeployApp");
      case "operator-app":
        return t("dialog.newOperatorApp");
      case "alert-rule":
        return t("dialog.newAlertRule");
      case "correlator":
        return t("dialog.newCorrelator");
      case "report":
        return t("dialog.newReport");
      case "data-source":
        return t("dialog.newDataSource");
      case "migration":
        return t("dialog.newMigration");
      case "sql-binding":
        return t("dialog.newSqlBinding");
      case "schedule":
        return t("dialog.newSchedule");
      case "query":
        return t("dialog.newQuery");
      case "event-filter":
        return t("dialog.newEventFilter");
      case "process-program":
        return t("dialog.newProcessProgram");
      case "blueprint":
        return t("dialog.newBlueprint");
      default:
        return presetType === "VISUAL_GROUP"
          ? t("dialog.newVisualGroup")
          : isMimicCatalog
            ? t("dialog.newMimic")
            : t("dialog.newObject");
    }
  }, [isMimicCatalog, mode, presetType, t]);

  const driversQuery = useQuery({
    queryKey: ["drivers"],
    queryFn: fetchDrivers,
    enabled: mode === "object",
  });

  const instanceTargets = useMemo(
    () => instanceTypeTargetsForParent(parentPath),
    [parentPath],
  );
  const instanceTypeFilter = instanceTypeFilterForParent(parentPath);

  const instanceTypesQuery = useQuery({
    queryKey: ["instance-types", parentPath, instanceTypeFilter ?? instanceTargets?.join(",")],
    queryFn: () => fetchInstanceTypes(instanceTypeFilter, parentPath),
    enabled: mode === "object",
  });

  const mixinBlueprintsQuery = useQuery({
    queryKey: ["mixin-blueprints", "create-virtual-device"],
    queryFn: fetchMixinBlueprints,
    enabled: mode === "object" && type === "DEVICE" && driverId === "virtual",
    staleTime: 60_000,
  });

  const virtualDeviceMixinOptions = useMemo(
    () => mixinOptionsForVirtualDevice(mixinBlueprintsQuery.data ?? []),
    [mixinBlueprintsQuery.data],
  );

  const selectedVirtualMixin = useMemo(
    () => virtualDeviceMixinOptions.find((model) => model.name === virtualMixinTemplateName),
    [virtualDeviceMixinOptions, virtualMixinTemplateName],
  );

  const instanceModels = useMemo(() => {
    const models = instanceTypesQuery.data ?? [];
    if (!instanceTargets) {
      return models;
    }
    return models.filter((model) => instanceTargets.includes(model.targetObjectType ?? "CUSTOM"));
  }, [instanceTargets, instanceTypesQuery.data]);

  useEffect(() => {
    if (mode !== "object" || presetType || !instanceTypeFilter || instanceTypesQuery.isLoading) {
      return;
    }
    const models = instanceModels;
    if (models.length !== 1 || instanceTypeFilter === "DEVICE") {
      return;
    }
    const only = models[0];
    const selection = `${INSTANCE_TYPE_PREFIX}${only.id}`;
    setTypeSelection(selection);
    if (only.targetObjectType) {
      setType(only.targetObjectType);
    }
  }, [mode, presetType, instanceTypeFilter, instanceModels, instanceTypesQuery.isLoading]);

  const selectedInstanceModel = useMemo(() => {
    if (!typeSelection.startsWith(INSTANCE_TYPE_PREFIX)) {
      return null;
    }
    const modelId = typeSelection.slice(INSTANCE_TYPE_PREFIX.length);
    return instanceModels.find((model) => model.id === modelId) ?? null;
  }, [typeSelection, instanceModels]);

  const selectedDriver = useMemo(
    () => driversQuery.data?.find((driver) => driver.id === driverId),
    [driversQuery.data, driverId]
  );

  const deviceSetup = mode === "object" && type === "DEVICE" && !typeSelection.startsWith(INSTANCE_TYPE_PREFIX);
  const configPreview = configs[driverId] ?? formatDriverConfigJson(selectedDriver);
  const intervalValid = validPollInterval(driverId, pollIntervalMs);
  const parameterCount = useMemo(() => {
    try {
      return Object.keys(parseDriverConfigJson(configPreview)).length;
    } catch {
      return null;
    }
  }, [configPreview]);
  const driverReady = selectedDriver && intervalValid && parameterCount !== null
    && !(driverId === "virtual" && mixinBlueprintsQuery.isLoading);

  useEffect(() => {
    if (mixinChosen || driverId !== "virtual" || virtualMixinTemplateName || mixinBlueprintsQuery.isLoading) {
      return;
    }
    const defaultName = defaultVirtualMixinName(mixinBlueprintsQuery.data ?? []);
    if (defaultName) {
      setVirtualMixinTemplateName(defaultName);
    }
  }, [
    driverId,
    mixinChosen,
    virtualMixinTemplateName,
    mixinBlueprintsQuery.data,
    mixinBlueprintsQuery.isLoading,
  ]);

  const mutation = useMutation({
    mutationFn: async () => {
      if (mode === "blueprint") {
        if (!blueprintKind) {
          throw new Error("Not a blueprint catalog");
        }
        const created = await createBlueprint({
          name: name.trim(),
          description: description.trim() || undefined,
          type: blueprintKind,
          ...(blueprintKind === "SINGLETON" ? {} : { targetObjectType: blueprintTarget }),
        });
        return created.objectPath;
      }
      if (mode === "application") {
        await registerApplication({
          appId: name,
          displayName: displayName || name,
          schemaName: schemaName.trim() || undefined,
        });
        return applicationObjectPath(name);
      }
      if (mode === "operator-app") {
        await createOperatorApp(name, displayName || name);
        return operatorAppObjectPath(name);
      }
      if (mode === "alert-rule") {
        const obj = await createObject({
          parentPath,
          name,
          type: "ALERT",
          displayName: displayName || name,
          description,
          templateId: "alert-rule-v1",
        });
        return obj.path;
      }
      if (mode === "correlator") {
        const obj = await createObject({
          parentPath,
          name,
          type: "CORRELATOR",
          displayName: displayName || name,
          description,
          templateId: "correlator-v1",
        });
        return obj.path;
      }
      if (mode === "report") {
        const obj = await createObject({
          parentPath,
          name,
          type: "REPORT",
          displayName: displayName || name,
          description,
          templateId: "report-v1",
        });
        const dataSourcePath = reportDataSourcePath.trim();
        if (dataSourcePath) {
          await saveReportDefinition(obj.path, {
            title: displayName || name,
            dataSourcePath,
            query: "SELECT 1 AS value",
            parameters: [],
            columns: [{ field: "value", label: "Value" }],
          });
        }
        return obj.path;
      }
      if (mode === "data-source") {
        const created = await createDataSource({
          name,
          displayName: displayName || name,
          connectionMode: dataSourceConnectionMode,
          schemaName: schemaName.trim(),
          jdbcUrl: dataSourceJdbcUrl.trim(),
          jdbcDriverClass: dataSourceJdbcDriverClass.trim(),
          jdbcUsername: dataSourceJdbcUsername.trim(),
          jdbcPassword: dataSourceJdbcPassword.trim() || undefined,
          poolSize: dataSourcePoolSize,
          description,
        });
        return created.path;
      }
      if (mode === "migration") {
        const created = await createMigration({
          scriptId: scriptId.trim() || name,
          version: migrationVersion.trim() || "1.0.0",
          dataSourcePath: migrationDataSourcePath.trim(),
          sql: migrationSql,
        });
        return created.path;
      }
      if (mode === "sql-binding") {
        const created = await createSqlBinding({
          bindingId: name,
          targetObjectPath: bindingTargetPath.trim(),
          variable: bindingVariable.trim() || "value",
          dataSourcePath: bindingDataSourcePath.trim(),
          query: bindingQuery,
          refresh: "manual",
          enabled: true,
        });
        return created.path;
      }
      if (mode === "schedule") {
        const created = await createSchedule({
          scheduleId: name,
          displayName: displayName || name,
          description,
          enabled: true,
          intervalMs: scheduleIntervalMs,
          objectPath: scheduleObjectPath.trim(),
          functionName: scheduleFunctionName.trim(),
        });
        return created.path;
      }
      if (mode === "query") {
        const obj = await createObject({
          parentPath,
          name,
          type: "CUSTOM",
          displayName: displayName || name,
          description,
        });
        await upsertFunction(obj.path, buildObjectQueryRunFunction());
        return obj.path;
      }
      if (mode === "event-filter") {
        const created = await createEventFilter({
          filterId: name,
          displayName: displayName || name,
          description,
          eventNamePattern: "*",
          sourceObjectPathPattern: "root.platform.**",
          minSeverity: 0,
          maxSeverity: 100,
          timeWindowMs: 0,
          filterExpression: "",
          enabled: true,
        });
        return created.path;
      }
      if (mode === "process-program") {
        const obj = await createObject({
          parentPath,
          name,
          type: "PROCESS_PROGRAM",
          displayName: displayName || name,
          description,
        });
        return obj.path;
      }
      if (selectedInstanceModel) {
        const obj = await instantiateBlueprint(selectedInstanceModel.id, parentPath, name, {});
        return obj.path;
      }
      let driverConfiguration: Record<string, string> | undefined;
      if (type === "DEVICE") {
        try {
          driverConfiguration = parseDriverConfigJson(configPreview);
        } catch {
          throw new Error(t("dialog.driverConfigInvalid"));
        }
      }
      const obj = await createObject({
        parentPath,
        name,
        type,
        displayName: displayName || name,
        description,
        templateId:
          type === "DASHBOARD"
            ? "dashboard-v1"
            : type === "MIMIC"
              ? "mimic-v1"
              : type === "REPORT"
                ? "report-v1"
                : type === "WORKFLOW"
                  ? "workflow-v1"
                  : type === "DEVICE" && driverId === "virtual" && virtualMixinTemplateName.trim()
                    ? virtualMixinTemplateName.trim()
                    : undefined,
        driverId: type === "DEVICE" ? driverId : undefined,
        driverPollIntervalMs: type === "DEVICE" ? pollIntervalMs ?? undefined : undefined,
        driverConfiguration,
        autoStartDriver: type === "DEVICE" ? autoStart : true,
      });
      if (type === "DASHBOARD" && dashboardLayoutTemplate.trim()) {
        await applyDashboardLayoutTemplate(obj.path, dashboardLayoutTemplate.trim());
      }
      return obj.path;
    },
    onSuccess: (path) => deviceSetup ? setCreatedPath(path) : onCreated(path),
  });

  const virtClusterMutation = useMutation({
    mutationFn: () => installVirtClusterPreset({ wireOperatorApp: true, operatorAppId: "platform" }),
    onSuccess: (result) => onCreated(result.overviewDashboard || result.folder),
  });

  const handleDriverChange = (nextDriverId: string) => {
    setDriverId(nextDriverId);
    setEdited(true);
  };

  const [edited, setEdited] = useState(false);
  const requestClose = () => {
    if (createdPath) return onCreated(createdPath);
    if (mutation.isPending || virtClusterMutation.isPending) return;
    if (!edited || window.confirm(t("system:discardDraft"))) onClose();
  };

  const showVirtClusterPreset = mode === "object" && parentPath === "root.platform.devices";

  return (
    <Modal
      title={deviceSetup ? t("setup.title") : dialogTitle}
      open
      onCancel={requestClose}
      destroyOnHidden
      width={820}
      className="modal-create-object"
      footer={null}
    >
      {createdPath ? <DeviceSetupResult path={createdPath} onOpen={() => onCreated(createdPath)} /> : (
      <Space onChangeCapture={() => setEdited(true)} orientation="vertical" size="middle" style={{ width: "100%" }}>
          <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
            {t("dialog.parent")} <Typography.Text code>{parentPath}</Typography.Text>
          </Typography.Paragraph>
          {deviceSetup && (
            <div ref={stepHeading} tabIndex={-1} aria-live="polite">
            <Steps size="small" current={step} responsive={false} className="device-steps"
              items={["identity", "connection", "review"].map(key => ({ title: t(`setup.${key}`) }))} />
            </div>
          )}
          {showVirtClusterPreset && step === 0 && (
            <Space orientation="vertical" size="small" style={{ width: "100%" }}>
              <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
                {t("dialog.virtClusterHint")}
              </Typography.Paragraph>
              <Button
                disabled={virtClusterMutation.isPending || mutation.isPending}
                loading={virtClusterMutation.isPending}
                onClick={() => virtClusterMutation.mutate()}
              >
                {virtClusterMutation.isPending
                  ? t("dialog.virtClusterInstalling")
                  : t("dialog.virtClusterInstall")}
              </Button>
              {virtClusterMutation.error && (
                <Alert type="error" showIcon title={(virtClusterMutation.error as Error).message} />
              )}
            </Space>
          )}
          {mode === "application" && (
            <>
              <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>{t("dialog.deployAppHint")}</Typography.Paragraph>
              <Form layout="vertical">
                <Form.Item htmlFor={`${formId}-1`} label="PostgreSQL schema" style={{ marginBottom: 0 }}>
                <Input id={`${formId}-1`}
                  value={schemaName}
                  onChange={(e) => setSchemaName(e.target.value)}
                  placeholder={`app_${name || "myapp"}`}
                />
                </Form.Item>
              </Form>
            </>
          )}
          {mode === "operator-app" && (
            <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>{t("dialog.operatorAppHint")}</Typography.Paragraph>
          )}
          {(mode === "alert-rule" || mode === "correlator") && (
            <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>{t("dialog.alertCorrelatorHint")}</Typography.Paragraph>
          )}
          {mode === "report" && (
            <>
              <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>{t("dialog.reportHint", { path: parentPath })}</Typography.Paragraph>
              <Form layout="vertical">
                <Form.Item htmlFor={`${formId}-2`} label="Data source *" required style={{ marginBottom: 0 }}>
                <Select id={`${formId}-2`}
                  value={reportDataSourcePath}
                  onChange={(value) => { setEdited(true); setReportDataSourcePath(value); }}
                  options={dataSourceSelectOptions}
                  loading={dataSourcesQuery.isLoading}
                />
                </Form.Item>
              </Form>
            </>
          )}
          {mode === "object" && isMimicCatalog && (
            <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>{t("dialog.mimicHint", { path: parentPath })}</Typography.Paragraph>
          )}
          {mode === "data-source" && (
            <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>{t("dialog.dataSourceHint", { path: parentPath })}</Typography.Paragraph>
          )}
          {mode === "migration" && (
            <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>{t("dialog.migrationHint", { path: parentPath })}</Typography.Paragraph>
          )}
          {mode === "sql-binding" && (
            <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>{t("dialog.sqlBindingHint")}</Typography.Paragraph>
          )}
          {mode === "schedule" && (
            <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>{t("dialog.scheduleHint")}</Typography.Paragraph>
          )}
          {(mode === "query" || mode === "event-filter" || mode === "process-program") && (
            <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>{t(`dialog.${mode}Hint`, { path: parentPath })}</Typography.Paragraph>
          )}
          {mode === "blueprint" && blueprintKind && (
            <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
              {t("dialog.blueprintHint", { type: blueprintKind })}
            </Typography.Paragraph>
          )}
          <Form
            layout="vertical"
            className="antd-control-grid"
            onKeyDownCapture={event => {
              if (deviceSetup && event.key === "Enter" && event.repeat) event.preventDefault();
            }}
            onClickCapture={event => {
              if (deviceSetup && event.detail > 1 && (event.target as Element).closest('button[type="submit"]')) {
                event.preventDefault();
                event.stopPropagation();
              }
            }}
            onFinish={() => {
              if (advancing.current) return;
              if (!nameValid || (typeSelection.startsWith(INSTANCE_TYPE_PREFIX) && !selectedInstanceModel) || mutation.isPending || virtClusterMutation.isPending) return;
              if (deviceSetup) {
                if (step > 0 && !driverReady) return;
                if (step < 2) {
                  advancing.current = true;
                  setStep(step + 1);
                  return;
                }
              }
              mutation.mutate();
            }}
          >
            {step === 0 && <>
            <Form.Item htmlFor={`${formId}-3`}
              label={mode === "object" || mode === "blueprint" ? t("dialog.namePathSegment") : t("dialog.nameOrId")}
              validateStatus={name && !nameValid ? "error" : undefined}
              help={name && !nameValid ? t("common:error.invalidPathSegment") : undefined}
              required
            >
              <Input id={`${formId}-3`}
                autoFocus
                value={name}
                onChange={(e) => setName(e.target.value)}
                required
                pattern="[a-zA-Z0-9_\-]+"
                aria-invalid={Boolean(name) && !nameValid}
              />
            </Form.Item>
            {mode !== "blueprint" && (
              <Form.Item htmlFor={`${formId}-4`} label={t("common:field.displayName")}>
                <Input id={`${formId}-4`} value={displayName} onChange={(e) => setDisplayName(e.target.value)} />
              </Form.Item>
            )}
            {mode === "blueprint" && blueprintKind && blueprintKind !== "SINGLETON" && (
              <Form.Item htmlFor={`${formId}-5`} label={t("dialog.blueprintTarget")}>
                <Select id={`${formId}-5`}
                  value={blueprintTarget}
                  onChange={(next) => { setEdited(true); setBlueprintTarget(next as ObjectType); }}
                  options={BLUEPRINT_TARGET_OBJECT_TYPES.map((objectType) => ({
                    value: objectType,
                    label: objectType,
                  }))}
                />
              </Form.Item>
            )}

            {mode === "data-source" && (
              <DataSourceConnectionFields
                connectionMode={dataSourceConnectionMode}
                schemaName={schemaName}
                jdbcUrl={dataSourceJdbcUrl}
                jdbcDriverClass={dataSourceJdbcDriverClass}
                jdbcUsername={dataSourceJdbcUsername}
                jdbcPassword={dataSourceJdbcPassword}
                poolSize={dataSourcePoolSize}
                onConnectionModeChange={setDataSourceConnectionMode}
                onSchemaNameChange={setSchemaName}
                onJdbcUrlChange={setDataSourceJdbcUrl}
                onJdbcDriverClassChange={setDataSourceJdbcDriverClass}
                onJdbcUsernameChange={setDataSourceJdbcUsername}
                onJdbcPasswordChange={setDataSourceJdbcPassword}
                onPoolSizeChange={setDataSourcePoolSize}
              />
            )}

            {mode === "migration" && (
              <>
                <Form.Item htmlFor={`${formId}-6`} label="Script ID">
                  <Input id={`${formId}-6`}
                    value={scriptId}
                    onChange={(e) => setScriptId(e.target.value)}
                    placeholder={t("dialog.scriptIdPlaceholder")}
                  />
                </Form.Item>
                <Form.Item htmlFor={`${formId}-7`} label="Version">
                  <Input id={`${formId}-7`} value={migrationVersion} onChange={(e) => setMigrationVersion(e.target.value)} />
                </Form.Item>
                <Form.Item htmlFor={`${formId}-8`} label="Data source path" required>
                  <Select id={`${formId}-8`}
                    value={migrationDataSourcePath}
                    onChange={(value) => { setEdited(true); setMigrationDataSourcePath(value); }}
                    options={dataSourceSelectOptions}
                    loading={dataSourcesQuery.isLoading}
                    placeholder={t("platform:sqlBinding.selectPlaceholder")}
                  />
                </Form.Item>
                <Form.Item htmlFor={`${formId}-9`} label={t("dialog.sqlOptional")} className="full">
                  <Input.TextArea id={`${formId}-9`}
                    className="mono"
                    rows={4}
                    value={migrationSql}
                    onChange={(e) => setMigrationSql(e.target.value)}
                    spellCheck={false}
                  />
                </Form.Item>
              </>
            )}

            {mode === "sql-binding" && (
              <>
                <ObjectPathField
                  className="full"
                  label={t("dialog.sqlBindingTargetPath")}
                  pickerTitle={t("dialog.sqlBindingPickTarget")}
                  value={bindingTargetPath}
                  onChange={(value) => { setEdited(true); setBindingTargetPath(value); }}
                  placeholder="root.platform.devices.demo-sensor-01"
                />
                <Form.Item htmlFor={`${formId}-10`}
                  label={t("dialog.sqlBindingVariable")}
                  required
                  validateStatus={
                    bindingTargetPathTrimmed
                    && !bindingTargetVariablesQuery.isLoading
                    && !bindingTargetVariablesQuery.isError
                    && bindingVariableNames.length === 0
                      ? "warning"
                      : undefined
                  }
                  help={
                    !bindingTargetPathTrimmed
                      ? t("scada:props.bindingSelectObjectFirst")
                      : bindingTargetVariablesQuery.isError
                        ? t("scada:props.bindingVariablesError")
                        : bindingTargetPathTrimmed
                          && !bindingTargetVariablesQuery.isLoading
                          && bindingVariableNames.length === 0
                          ? t("scada:props.bindingVariablesEmpty")
                          : undefined
                  }
                >
                  <Select id={`${formId}-10`}
                    value={bindingVariable || undefined}
                    onChange={(value) => { setEdited(true); setBindingVariable(value); }}
                    options={bindingVariableSelectOptions}
                    disabled={!bindingTargetPathTrimmed}
                    loading={bindingTargetVariablesQuery.isLoading}
                    placeholder={
                      bindingTargetPathTrimmed
                        ? t("platform:sqlBinding.selectPlaceholder")
                        : t("scada:props.bindingSelectObjectFirst")
                    }
                    showSearch
                    optionFilterProp="label"
                  />
                </Form.Item>
                <Form.Item htmlFor={`${formId}-11`} label={t("dialog.sqlBindingDataSourcePath")} required>
                  <Select id={`${formId}-11`}
                    value={bindingDataSourcePath}
                    onChange={(value) => { setEdited(true); setBindingDataSourcePath(value); }}
                    options={dataSourceSelectOptions}
                    loading={dataSourcesQuery.isLoading}
                    placeholder={t("platform:sqlBinding.selectPlaceholder")}
                  />
                </Form.Item>
                <Form.Item htmlFor={`${formId}-12`} label={t("dialog.sqlBindingQuery")} className="full">
                  <Input.TextArea id={`${formId}-12`}
                    className="mono"
                    rows={3}
                    value={bindingQuery}
                    onChange={(e) => setBindingQuery(e.target.value)}
                    spellCheck={false}
                  />
                </Form.Item>
              </>
            )}

            {mode === "schedule" && (
              <>
                <Form.Item htmlFor={`${formId}-13`} label={t("platform:schedule.intervalMs")}>
                  <InputNumber id={`${formId}-13`}
                    min={1000}
                    step={1000}
                    value={scheduleIntervalMs}
                    onChange={(value) => { setEdited(true); setScheduleIntervalMs(Number(value) || 60_000); }}
                    required
                    style={{ width: "100%" }}
                  />
                </Form.Item>
                <ObjectPathField
                  className="full"
                  label={t("platform:schedule.objectPath")}
                  value={scheduleObjectPath}
                  onChange={(next) => {
                    setEdited(true);
                    if (next.trim() !== scheduleObjectPath.trim()) {
                      setScheduleFunctionName("");
                    }
                    setScheduleObjectPath(next);
                  }}
                  placeholder="root.platform.devices.demo-sensor-01"
                />
                <ObjectFunctionSelect
                  className="full"
                  label={t("platform:schedule.functionName")}
                  objectPath={scheduleObjectPath}
                  value={scheduleFunctionName}
                  onChange={(value) => { setEdited(true); setScheduleFunctionName(value); }}
                />
              </>
            )}

            {showsCreateTypeField(parentPath, {
              presetType,
              instanceModelCount: instanceModels.length,
              instanceTypesLoading: instanceTypesQuery.isLoading,
            }) && (
              <Form.Item htmlFor={`${formId}-14`} label={t("dialog.type")}>
                <Select id={`${formId}-14`}
                  value={typeSelection}
                  onChange={(next) => {
                    setEdited(true);
                    setTypeSelection(next);
                    if (!next.startsWith(INSTANCE_TYPE_PREFIX)) {
                      setType(next as ObjectType);
                    } else {
                      const model = instanceModels.find(
                        (item) => item.id === next.slice(INSTANCE_TYPE_PREFIX.length)
                      );
                      if (model?.targetObjectType) {
                        setType(model.targetObjectType);
                      }
                    }
                  }}
                  options={[
                    {
                      label: t("setup.types"),
                      options: platformTypesForParent(parentPath).map((objectType) => ({
                        value: objectType,
                        label: objectType,
                      })),
                    },
                    ...(instanceModels.length
                      ? [{
                          label: t("dialog.instanceTypes"),
                          options: instanceModels.map((model: BlueprintDto) => ({
                            value: `${INSTANCE_TYPE_PREFIX}${model.id}`,
                            label: `${model.name}${model.targetObjectType ? ` (${model.targetObjectType})` : ""}`,
                          })),
                        }]
                      : []),
                  ]}
                />
              </Form.Item>
            )}

            {mode === "object" && type === "DASHBOARD" && (
              <Form.Item htmlFor={`${formId}-15`}
                label={t("dialog.dashboardLayoutTemplate")}
                className="full"
                extra={t("dialog.dashboardLayoutTemplateHint")}
              >
                <Select id={`${formId}-15`}
                  value={dashboardLayoutTemplate}
                  onChange={(value) => { setEdited(true); setDashboardLayoutTemplate(value); }}
                  disabled={dashboardTemplatesQuery.isLoading}
                  options={[
                    { value: "", label: t("dialog.dashboardLayoutTemplateNone") },
                    ...(dashboardTemplatesQuery.data ?? []).map((template) => ({
                      value: template,
                      label: template,
                    })),
                  ]}
                />
              </Form.Item>
            )}

            </>}
            {deviceSetup && step === 1 && (
              <>
                {driversQuery.isError && <Alert type="error" showIcon title={t("setup.loadError")}
                  action={<Button onClick={() => driversQuery.refetch()}>{t("common:action.retry")}</Button>} />}
                <Form.Item htmlFor="device-driver" label={t("dialog.driver")}>
                  <div className="inline-badge-wrap">
                    <Select
                      style={{ flex: "1 1 12rem", minWidth: "10rem" }}
                      id="device-driver"
                      showSearch={{ optionFilterProp: "label" }}
                      value={selectedDriver?.id}
                      placeholder={t("setup.select")}
                      onChange={handleDriverChange}
                      disabled={driversQuery.isLoading}
                      options={(driversQuery.data ?? []).map((driver) => ({
                        value: driver.id,
                        label: formatDriverOptionLabel(driver.id, driver.name, driver.maturity),
                      }))}
                    />
                    {selectedDriver && <DriverHonestyBadges driver={selectedDriver} />}
                  </div>
                </Form.Item>
                <Form.Item htmlFor={`${formId}-16`}
                  validateStatus={intervalValid ? undefined : "error"}
                  help={intervalValid ? undefined : t("setup.interval", { min: 1 })}
                  label={t("dialog.pollIntervalMs")}>
                  <InputNumber id={`${formId}-16`}
                    min={1}
                    step={1}
                    value={pollIntervalMs}
                    onChange={(value) => { setEdited(true); setPollIntervalMs(value); }}
                    style={{ width: "100%" }}
                  />
                </Form.Item>
                {driverId === "virtual" && (
                  <Form.Item htmlFor={`${formId}-17`}
                    label={t("dialog.virtualDeviceMixinTemplate")}
                    className="full"
                    extra={
                      selectedVirtualMixin?.description
                        || t("dialog.virtualDeviceMixinTemplateHint")
                    }
                  >
                    <Select id={`${formId}-17`}
                      value={virtualMixinTemplateName}
                      onChange={value => {
                        setMixinChosen(true);
                        setVirtualMixinTemplateName(value);
                      }}
                      disabled={mixinBlueprintsQuery.isLoading}
                      options={[
                        { value: "", label: t("dialog.virtualDeviceMixinNone") },
                        ...virtualDeviceMixinOptions.map((model) => ({
                          value: model.name,
                          label: model.name,
                        })),
                        ...(virtualMixinTemplateName
                        && !virtualDeviceMixinOptions.some((model) => model.name === virtualMixinTemplateName)
                          ? [{ value: virtualMixinTemplateName, label: virtualMixinTemplateName }]
                          : []),
                      ]}
                    />
                  </Form.Item>
                )}
                {selectedDriver?.description && (
                  <Typography.Paragraph type="secondary" className="full">{selectedDriver.description}</Typography.Paragraph>
                )}
                {selectedDriver && (
                  <DriverConfigurationFields
                    key={driverId}
                    defaults={selectedDriver.configurationSchema}
                    json={configPreview}
                    onChange={json => setConfigs(current => ({ ...current, [driverId]: json }))}
                  />
                )}
                <Checkbox checked={autoStart} onChange={event => setAutoStart(event.target.checked)}>
                  {t("setup.autoStart")}
                </Checkbox>
                <Typography.Paragraph type="secondary" className="full">
                  {t("dialog.deviceDriverHint")}
                </Typography.Paragraph>
              </>
            )}

            {deviceSetup && step === 2 && (
              <div className="device-review full">
                <dl>
                  <dt>{t("setup.identity")}</dt><dd>{parentPath}.{name}</dd>
                  <dt>{t("inspector:driver.driverLabel")}</dt><dd>{selectedDriver?.name} ({driverId})</dd>
                  <dt>{t("dialog.pollIntervalMs")}</dt><dd>{pollIntervalMs}</dd>
                  {driverId === "virtual" && virtualMixinTemplateName && <>
                    <dt>{t("dialog.virtualDeviceMixinTemplate")}</dt><dd>{virtualMixinTemplateName}</dd>
                  </>}
                  <dt>{t("setup.config")}</dt><dd>{t("setup.count", { count: parameterCount ?? 0 })}</dd>
                  <dt>{t("setup.autoStart")}</dt><dd>{t(autoStart ? "common:action.yes" : "common:action.no")}</dd>
                </dl>
                <Alert type="info" showIcon title={t("setup.checkHint")} />
              </div>
            )}
            {step === 0 && (mode === "object" || mode === "blueprint" || mode === "data-source" || mode === "migration" || mode === "sql-binding"
              || mode === "query" || mode === "event-filter" || mode === "process-program") && (
              <Form.Item htmlFor={`${formId}-19`} label={t("common:field.description")} className="full">
                <Input.TextArea id={`${formId}-19`}
                  rows={2}
                  value={description}
                  onChange={(e) => setDescription(e.target.value)}
                />
              </Form.Item>
            )}
            {mutation.error && (
              <Alert className="full" type="error" showIcon title={(mutation.error as Error).message} />
            )}
            <Space wrap className={deviceSetup ? "full device-step-actions" : "full"}>
              {deviceSetup && step > 0 && (
                <Button disabled={mutation.isPending} onClick={() => { mutation.reset(); setStep(step - 1); }}>
                  {t("setup.back")}
                </Button>
              )}
              <Button onClick={requestClose}>
                {t("common:action.cancel")}
              </Button>
              <Button
                htmlType="submit"
                type="primary"
                disabled={
                  mutation.isPending
                  || !nameValid
                  || (typeSelection.startsWith(INSTANCE_TYPE_PREFIX) && !selectedInstanceModel)
                  || (deviceSetup && step > 0 && !driverReady)
                  || (mode === "data-source"
                    && !isDataSourceConnectionValid({
                      connectionMode: dataSourceConnectionMode,
                      schemaName,
                      jdbcUrl: dataSourceJdbcUrl,
                    }))
                  || (mode === "schedule"
                    && (!scheduleObjectPath.trim() || !scheduleFunctionName.trim()))
                  || (mode === "sql-binding"
                    && (
                      !bindingTargetPath.trim()
                      || !bindingDataSourcePath.trim()
                      || !bindingVariable.trim()
                      || bindingTargetVariablesQuery.isLoading
                      || bindingTargetVariablesQuery.isError
                      || bindingVariableNames.length === 0
                    ))
                }
                loading={mutation.isPending}
              >
                {deviceSetup && step < 2 ? t("setup.next") : t("common:action.create")}
              </Button>
            </Space>
          </Form>
      </Space>
      )}
    </Modal>
  );
}
