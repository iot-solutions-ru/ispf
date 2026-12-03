import { Suspense, lazy, useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { useMutation, useQuery } from "@tanstack/react-query";
import { Alert, Button, Form, Input, Modal, Select, Space, Switch, Typography } from "antd";
import { upsertEvent, upsertFunction } from "../../api";
import { fetchSecurityRoles } from "../../api/securityRoles";
import type { BindingFormulaLink, DataSchema, EventDescriptor, FunctionDescriptor, VariableDto } from "../../types";
import DataSchemaEditor from "../schema/DataSchemaEditor";
import BindingExpressionField from "../binding/BindingExpressionField";
import RoleMultiSelect from "../security/RoleMultiSelect";
import { cloneSchema, emptySchema, normalizeFunctionDescriptor } from "../../utils/schema/dataSchema";
import { DEFAULT_JAVA_FUNCTION_TEMPLATE } from "../../utils/functionScript/javaFunctionTemplate";
import { defaultScriptBody, scriptHasSqlStep } from "../../utils/functionScript/functionScriptSteps";
import {
  DEFAULT_OBJECT_QUERY_SPEC,
  defaultQueryCatalogFunction,
} from "../../utils/object/objectQueryDefaults";
import { isQueryPath } from "../../utils/ui/queryPath";
import { prettyObjectQuerySpec, validateObjectQuerySpec } from "../../utils/object/objectQuerySpecUtils";
import ObjectQuerySpecField from "./ObjectQuerySpecField";
import { isTechnicalIdentifier } from "../../utils/ui/technicalIdentifier";
import FunctionScriptStepsEditor from "../functionScript/FunctionScriptStepsEditor";
import { useFunctionExpressionCatalog } from "../../hooks/useAnalyticsCatalog";
import { useDataSourceOptions } from "../platform/useDataSourceOptions";
import {
  parseFunctionExpressionBody,
  serializeFunctionExpressionBody,
} from "../../utils/functionScript/functionExpressionBody";
import { validateFunctionExpression } from "../../utils/binding/bindingExpressionValidation";
import {
  BUILTIN_FUNCTION_PRESETS,
  applyBuiltinPreset,
  builtinPresetKindForSourceType,
  findBuiltinPresetById,
  presetUsesBuiltinSource,
  resolveBuiltinPresetId,
  functionHostIsDataSourceObject,
  isExecuteQueryHandlerFunction,
  type BuiltinFunctionPresetGroup,
} from "../../utils/platform/builtinFunctionPresets";

const JavaFunctionEditor = lazy(() => import("../functionScript/JavaFunctionEditor"));
type DescriptorKind = "function" | "event";

interface EditDescriptorDialogProps {
  objectPath: string;
  kind: DescriptorKind;
  initial?: FunctionDescriptor | EventDescriptor;
  variableNames?: string[];
  functionNames?: string[];
  variables?: VariableDto[];
  onClose: () => void;
  onSaved: () => void;
}

function defaultFunction(name = ""): FunctionDescriptor {
  const base = name || "fn";
  return {
    name: base,
    description: "",
    inputSchema: emptySchema("in"),
    outputSchema: {
      name: "out",
      fields: [{ name: "result", type: "DOUBLE", description: "Result", nullable: false }],
    },
    sourceType: null,
    sourceBody: null,
    dataSourcePath: null,
    version: null,
    invokeRoles: [],
  };
}

const BUILTIN_PRESET_GROUP_ORDER: BuiltinFunctionPresetGroup[] = [
  "virtualLab",
  "alarm",
  "dataSource",
  "mqtt",
  "pulse",
];

function defaultEvent(name = ""): EventDescriptor {
  const base = name || "event";
  return {
    name: base,
    description: "",
    payloadSchema: {
      name: `${base}Payload`,
      fields: [{ name: "message", type: "STRING", description: "Message", nullable: true }],
    },
    level: "INFO",
    invokeRoles: [],
  };
}

export default function EditDescriptorDialog({
  objectPath,
  kind,
  initial,
  variableNames = [],
  functionNames = [],
  variables,
  onClose,
  onSaved,
}: EditDescriptorDialogProps) {
  const { t } = useTranslation(["inspector", "common"]);
  const isFunction = kind === "function";
  const queryCatalogFunction = isFunction && isQueryPath(objectPath);
  const expressionCatalog = useFunctionExpressionCatalog();
  const rolesQuery = useQuery({ queryKey: ["security-roles"], queryFn: fetchSecurityRoles });
  const [name, setName] = useState(initial?.name ?? "");
  const [description, setDescription] = useState(initial?.description ?? "");
  const [level, setLevel] = useState(
    !isFunction && initial ? (initial as EventDescriptor).level : "INFO"
  );
  const [invokeRoles, setInvokeRoles] = useState<string[]>(initial?.invokeRoles ?? []);
  const [inputSchema, setInputSchema] = useState<DataSchema>(emptySchema("in"));
  const [outputSchema, setOutputSchema] = useState<DataSchema>(emptySchema("out"));
  const [payloadSchema, setPayloadSchema] = useState<DataSchema>(emptySchema("payload"));
  const [sourceType, setSourceType] = useState("");
  const [sourceBody, setSourceBody] = useState("");
  const executeQueryHandler = isExecuteQueryHandlerFunction(name, sourceType);
  const dataSourcesQuery = useDataSourceOptions(
    isFunction && (sourceType === "script" || executeQueryHandler),
  );
  const [dataSourcePath, setDataSourcePath] = useState("");
  const [version, setVersion] = useState("");
  const [expressionText, setExpressionText] = useState("");
  const [expressionFormulaLink, setExpressionFormulaLink] = useState<BindingFormulaLink | null>(null);
  const [builtinPresetId, setBuiltinPresetId] = useState("");
  const [showAdvancedJson, setShowAdvancedJson] = useState(false);
  const [schemaJson, setSchemaJson] = useState("{}");
  const [parseError, setParseError] = useState<string | null>(null);
  const nameValid = isTechnicalIdentifier(name, "code");
  const sourceDrafts = useRef<Record<string, string>>({
    handler: "",
    script: "",
    java: "",
    expression: "",
    "object-query": "",
  });
  const initializedRef = useRef(false);
  const inputFieldNames = useMemo(
    () => inputSchema.fields.map((field) => field.name).filter(Boolean),
    [inputSchema.fields]
  );
  const dataSourceActive =
    (sourceType === "script" && scriptHasSqlStep(sourceBody)) || executeQueryHandler;
  const showDataSourcePath =
    isFunction && !showAdvancedJson && (sourceType === "script" || executeQueryHandler);
  const executeQueryNeedsDataSourcePath =
    executeQueryHandler && !functionHostIsDataSourceObject(objectPath) && !dataSourcePath.trim();
  const nameEmpty = !name.trim();
  const effectiveSourceTypeForValidation = queryCatalogFunction ? "object-query" : sourceType;
  const sourceBodyMissing =
    isFunction &&
    !showAdvancedJson &&
    ((effectiveSourceTypeForValidation === "expression" && !expressionText.trim()) ||
      ((effectiveSourceTypeForValidation === "script" ||
        effectiveSourceTypeForValidation === "java" ||
        effectiveSourceTypeForValidation === "object-query") &&
        !sourceBody.trim()));
  const dataSourceOptions = useMemo(() => {
    const options = [
      { value: "", label: t("descriptor.dataSourcePlatformCatalog") },
      ...(dataSourcesQuery.data ?? []).map((source) => ({
        value: source.path,
        label: source.displayName ? `${source.displayName} (${source.path})` : source.path,
      })),
    ];
    if (dataSourcePath && !options.some((option) => option.value === dataSourcePath)) {
      options.push({ value: dataSourcePath, label: dataSourcePath });
    }
    return options;
  }, [dataSourcePath, dataSourcesQuery.data, t]);

  function changeDescriptorName(nextName: string) {
    setName(nextName);
    if (isFunction || initial) {
      return;
    }
    const schemaName = `${nextName.trim() || "event"}Payload`;
    setPayloadSchema((prev) => (prev.name === schemaName ? prev : { ...prev, name: schemaName }));
  }

  useEffect(() => {
    if (initializedRef.current) return;
    initializedRef.current = true;
    setName(initial?.name ?? "");
    setDescription(initial?.description ?? "");
    setLevel(!isFunction && initial ? (initial as EventDescriptor).level : "INFO");
    setInvokeRoles(initial?.invokeRoles ?? []);
    setShowAdvancedJson(false);
    setParseError(null);
    if (isFunction) {
      let fn = (initial as FunctionDescriptor | undefined) ?? (
        queryCatalogFunction ? defaultQueryCatalogFunction() : defaultFunction()
      );
      if (queryCatalogFunction && fn.sourceType !== "object-query") {
        fn = {
          ...defaultQueryCatalogFunction(fn.name),
          description: fn.description,
          invokeRoles: fn.invokeRoles ?? [],
        };
      }
      setInputSchema(cloneSchema(fn.inputSchema));
      setOutputSchema(cloneSchema(fn.outputSchema));
      const parsedExpression =
        fn.sourceType === "expression" ? parseFunctionExpressionBody(fn.sourceBody) : null;
      setExpressionText(parsedExpression?.expression ?? "");
      setExpressionFormulaLink(parsedExpression?.formulaLink ?? null);
      setSourceType(fn.sourceType ?? "");
      setSourceBody(fn.sourceBody ?? "");
      setDataSourcePath(fn.dataSourcePath ?? "");
      setVersion(fn.version ?? "");
      setBuiltinPresetId(resolveBuiltinPresetId(fn));
      sourceDrafts.current = {
        handler: fn.sourceType ? "" : (fn.sourceBody ?? ""),
        pulse: fn.sourceType === "pulse" ? (fn.sourceBody ?? "") : "",
        script: fn.sourceType === "script" ? (fn.sourceBody ?? "") : "",
        java: fn.sourceType === "java" ? (fn.sourceBody ?? "") : "",
        expression: fn.sourceType === "expression" ? (fn.sourceBody ?? "") : "",
        "object-query": fn.sourceType === "object-query" ? (fn.sourceBody ?? "") : "",
      };
      setSchemaJson(
        JSON.stringify(
          {
            inputSchema: fn.inputSchema,
            outputSchema: fn.outputSchema,
            sourceType: fn.sourceType,
            sourceBody: fn.sourceBody,
            dataSourcePath: fn.dataSourcePath,
            version: fn.version,
            invokeRoles: fn.invokeRoles ?? [],
            ...(fn.owner !== undefined ? { owner: fn.owner } : {}),
            ...(fn.runAs !== undefined ? { runAs: fn.runAs } : {}),
          },
          null,
          2
        )
      );
    } else {
      const ev = (initial as EventDescriptor | undefined) ?? defaultEvent();
      setPayloadSchema(cloneSchema(ev.payloadSchema));
      setSchemaJson(
        JSON.stringify(
          {
            payloadSchema: ev.payloadSchema,
            invokeRoles: ev.invokeRoles ?? [],
          },
          null,
          2
        )
      );
    }
  }, [initial, isFunction, queryCatalogFunction]);

  function structuredJson(): string {
    if (!isFunction) {
      return JSON.stringify({ payloadSchema, invokeRoles }, null, 2);
    }
    const existingFn = isFunction ? (initial as FunctionDescriptor | undefined) : undefined;
    return JSON.stringify({
      inputSchema,
      outputSchema,
      sourceType: sourceType || null,
      sourceBody: sourceBody || null,
      dataSourcePath: dataSourcePath || null,
      version: version || null,
      invokeRoles,
      ...(existingFn?.owner !== undefined ? { owner: existingFn.owner } : {}),
      ...(existingFn?.runAs !== undefined ? { runAs: existingFn.runAs } : {}),
    }, null, 2);
  }

  function applyAdvancedJson(): boolean {
    try {
      if (isFunction) {
        const parsed = JSON.parse(schemaJson) as FunctionDescriptor;
        setInputSchema(cloneSchema(parsed.inputSchema));
        setOutputSchema(cloneSchema(parsed.outputSchema));
        const nextType = parsed.sourceType ?? "";
        const nextBody = parsed.sourceBody ?? "";
        setSourceType(nextType);
        setSourceBody(nextBody);
        sourceDrafts.current[nextType || "handler"] = nextBody;
        setDataSourcePath(parsed.dataSourcePath ?? "");
        setVersion(parsed.version ?? "");
        setInvokeRoles(parsed.invokeRoles ?? []);
      } else {
        const parsed = JSON.parse(schemaJson) as {
          payloadSchema?: DataSchema;
          invokeRoles?: string[];
        } & DataSchema;
        // Support legacy advanced JSON that was payload schema only.
        if (parsed.payloadSchema) {
          setPayloadSchema(cloneSchema(parsed.payloadSchema));
          setInvokeRoles(parsed.invokeRoles ?? []);
        } else {
          setPayloadSchema(cloneSchema(parsed as DataSchema));
        }
      }
      setParseError(null);
      return true;
    } catch {
      setParseError(t("descriptor.invalidSchemaJson"));
      return false;
    }
  }

  function setAdvancedMode(next: boolean) {
    if (next) {
      setSchemaJson(structuredJson());
      setParseError(null);
      setShowAdvancedJson(true);
      return;
    }
    if (applyAdvancedJson()) setShowAdvancedJson(false);
  }

  function persistExpressionDraft(expression: string, formulaLink: BindingFormulaLink | null) {
    const serialized = serializeFunctionExpressionBody(expression, formulaLink);
    sourceDrafts.current.expression = serialized;
    setSourceBody(serialized);
  }

  function handleExpressionChange(expression: string, formulaLink?: BindingFormulaLink | null) {
    setExpressionText(expression);
    setExpressionFormulaLink(formulaLink ?? null);
    persistExpressionDraft(expression, formulaLink ?? null);
  }

  const builtinPresetKind = builtinPresetKindForSourceType(sourceType);

  const builtinPresetSelectOptions = useMemo(
    () =>
      BUILTIN_PRESET_GROUP_ORDER.map((group) => ({
        label: t(`descriptor.builtinFunctionGroup.${group}`),
        options: BUILTIN_FUNCTION_PRESETS.filter(
          (preset) => preset.group === group && preset.kind === builtinPresetKind
        ).map((preset) => ({
          value: preset.id,
          label: t(`descriptor.builtinPreset.${preset.id}.label`),
        })),
      })).filter((group) => group.options.length > 0),
    [builtinPresetKind, t]
  );

  function applyBuiltinPresetById(presetId: string) {
    const preset = findBuiltinPresetById(presetId);
    if (!preset) return;
    const applied = applyBuiltinPreset(preset);
    if (!initial) {
      setName(applied.name);
    }
    setDescription(t(`descriptor.builtinPreset.${preset.id}.description`));
    setInputSchema(applied.inputSchema);
    setOutputSchema(applied.outputSchema);
    setSourceType(applied.sourceType);
    setSourceBody(applied.sourceBody);
    sourceDrafts.current[applied.sourceType || "handler"] = applied.sourceBody;
    setBuiltinPresetId(presetId);
  }

  function changeSourceType(next: string) {
    if (sourceType === "expression") {
      persistExpressionDraft(expressionText, expressionFormulaLink);
    } else {
      sourceDrafts.current[sourceType || "handler"] = sourceBody;
    }
    if (!presetUsesBuiltinSource(next)) {
      setBuiltinPresetId("");
    } else {
      const nextKind = builtinPresetKindForSourceType(next);
      setBuiltinPresetId((id) => {
        const preset = id ? findBuiltinPresetById(id) : undefined;
        return preset?.kind === nextKind ? id : "";
      });
    }
    const draftKey = next || "handler";
    let nextBody = sourceDrafts.current[draftKey] ?? "";
    if (!nextBody && next === "java") nextBody = DEFAULT_JAVA_FUNCTION_TEMPLATE;
    if (!nextBody && next === "script") nextBody = defaultScriptBody();
    if (!nextBody && next === "object-query") {
      nextBody = prettyObjectQuerySpec(DEFAULT_OBJECT_QUERY_SPEC);
    }
    if (next === "expression") {
      const parsed = parseFunctionExpressionBody(nextBody);
      setExpressionText(parsed.expression);
      setExpressionFormulaLink(parsed.formulaLink);
      nextBody = nextBody || serializeFunctionExpressionBody("", null);
    }
    sourceDrafts.current[draftKey] = nextBody;
    setSourceType(next);
    setSourceBody(nextBody);
  }

  const mutation = useMutation({
    mutationFn: async () => {
      if (isFunction) {
        let fn: FunctionDescriptor;
        const existingFn = initial as FunctionDescriptor | undefined;
        if (showAdvancedJson) {
          const parsed = JSON.parse(schemaJson) as FunctionDescriptor;
          fn = normalizeFunctionDescriptor({
            name: name.trim(),
            description: description.trim(),
            inputSchema: parsed.inputSchema,
            outputSchema: parsed.outputSchema,
            sourceType: queryCatalogFunction ? "object-query" : parsed.sourceType,
            sourceBody: parsed.sourceBody,
            dataSourcePath: parsed.dataSourcePath,
            version: parsed.version,
            invokeRoles: parsed.invokeRoles ?? invokeRoles,
            owner: parsed.owner !== undefined ? parsed.owner : existingFn?.owner,
            runAs: parsed.runAs !== undefined ? parsed.runAs : existingFn?.runAs,
          });
        } else {
          const effectiveSourceType = queryCatalogFunction ? "object-query" : sourceType || null;
          fn = normalizeFunctionDescriptor({
            name: name.trim(),
            description: description.trim(),
            inputSchema,
            outputSchema,
            sourceType: effectiveSourceType,
            sourceBody:
              effectiveSourceType === "object-query" && sourceBody.trim()
                ? JSON.stringify(JSON.parse(sourceBody))
                : sourceBody || null,
            dataSourcePath: dataSourcePath || null,
            version: version || null,
            invokeRoles,
            owner: existingFn?.owner,
            runAs: existingFn?.runAs,
          });
        }
        return upsertFunction(objectPath, fn);
      }
      let schema = payloadSchema;
      let roles = invokeRoles;
      if (showAdvancedJson) {
        const parsed = JSON.parse(schemaJson) as {
          payloadSchema?: DataSchema;
          invokeRoles?: string[];
        } & DataSchema;
        if (parsed.payloadSchema) {
          schema = parsed.payloadSchema;
          roles = parsed.invokeRoles ?? [];
        } else {
          schema = parsed as DataSchema;
        }
      }
      const ev: EventDescriptor = {
        name: name.trim(),
        description: description.trim(),
        payloadSchema: schema,
        level,
        invokeRoles: roles,
      };
      return upsertEvent(objectPath, ev);
    },
    onSuccess: onSaved,
  });

  function handleSave() {
    if (!nameValid) return;
    try {
      if (showAdvancedJson) {
        JSON.parse(schemaJson);
      }
      if (isFunction && !showAdvancedJson) {
        const st = queryCatalogFunction ? "object-query" : sourceType.trim();
        if ((st === "java" || st === "script" || st === "expression" || st === "object-query") && !sourceBody.trim()) {
          setParseError(t("descriptor.sourceBodyRequired"));
          return;
        }
        if (st === "object-query") {
          const specValidation = validateObjectQuerySpec(sourceBody);
          if (!specValidation.valid) {
            setParseError(t("descriptor.objectQueryInvalid"));
            return;
          }
        }
        if (st === "expression" && !expressionText.trim()) {
          setParseError(t("descriptor.sourceBodyRequired"));
          return;
        }
        if (executeQueryNeedsDataSourcePath) {
          setParseError(t("descriptor.executeQueryDataSourceRequired"));
          return;
        }
        if (st === "expression") {
          persistExpressionDraft(expressionText, expressionFormulaLink);
        }
        if (st === "script") JSON.parse(sourceBody);
      }
      setParseError(null);
      mutation.mutate();
    } catch {
      setParseError(t("descriptor.invalidSchemaJson"));
    }
  }

  const saveRef = useRef(handleSave);
  saveRef.current = handleSave;
  const footer = useMemo(
    () => [
      <Button key="cancel" onClick={onClose}>{t("common:action.cancel")}</Button>,
      <Button
        key="save"
        type="primary"
        disabled={!nameValid || mutation.isPending}
        loading={mutation.isPending}
        onClick={() => saveRef.current()}
      >
        {t("common:action.save")}
      </Button>,
    ],
    [nameValid, mutation.isPending, onClose, t],
  );

  const title = initial
    ? isFunction
      ? t("descriptor.functionTitle", { name: initial.name })
      : t("descriptor.eventTitle", { name: initial.name })
    : isFunction
      ? t("descriptor.newFunction")
      : t("descriptor.newEvent");

  return (
    <Modal
      title={title}
      open
      onCancel={onClose}
      destroyOnHidden
      width={960}
      className="descriptor-editor-modal"
      footer={footer}
    >
      <Space orientation="vertical" size="large" style={{ width: "100%" }}>
        <Form layout="vertical" className="modal-section antd-control-grid">
          <Form.Item
            label={t("common:table.name")}
            validateStatus={nameEmpty || (name && !nameValid) ? "error" : undefined}
            help={
              nameEmpty
                ? t("descriptor.nameRequired")
                : name && !nameValid
                  ? t("common:error.invalidCodeIdentifier")
                  : undefined
            }
            required
          >
            <Input
              value={name}
              onChange={(e) => changeDescriptorName(e.target.value)}
              readOnly={Boolean(initial)}
              pattern="[A-Za-z_][A-Za-z0-9_]*"
              required
              aria-invalid={Boolean(name) && !nameValid}
            />
          </Form.Item>
          {!isFunction && (
            <Form.Item label={t("common:field.level")}>
              <Select
                value={level}
                onChange={setLevel}
                options={[
                  { value: "DEBUG", label: t("common:logLevel.debug") },
                  { value: "INFO", label: t("common:logLevel.info") },
                  { value: "WARNING", label: t("common:logLevel.warning") },
                  { value: "ERROR", label: t("common:logLevel.error") },
                  { value: "CRITICAL", label: t("common:logLevel.critical") },
                ]}
              />
            </Form.Item>
          )}
          <Form.Item label={t("common:field.description")} className="full">
            <Input value={description} onChange={(e) => setDescription(e.target.value)} />
          </Form.Item>
          {!showAdvancedJson && (
            <>
              <RoleMultiSelect
                id={`invoke-roles-${kind}`}
                label={t("descriptor.invokeRoles")}
                roles={rolesQuery.data ?? []}
                selected={invokeRoles}
                onChange={setInvokeRoles}
              />
              <Typography.Paragraph type="secondary" className="full">
                {t("descriptor.invokeRolesHint")}
              </Typography.Paragraph>
            </>
          )}
        </Form>

        {isFunction && !showAdvancedJson && (
          <>
            <section className="modal-section">
              <Typography.Title level={4}>{t("descriptor.inputSchema")}</Typography.Title>
              <DataSchemaEditor
                value={inputSchema}
                onChange={setInputSchema}
                idPrefix="fn-input"
                showSchemaName={false}
              />
            </section>
            <section className="modal-section">
              <Typography.Title level={4}>{t("descriptor.outputSchema")}</Typography.Title>
              <DataSchemaEditor
                value={outputSchema}
                onChange={setOutputSchema}
                idPrefix="fn-output"
                showSchemaName={false}
              />
            </section>
            <Form layout="vertical" className="modal-section antd-control-grid">
              <Typography.Title level={4} className="full">{t("descriptor.scriptSection")}</Typography.Title>
              {queryCatalogFunction ? (
                <Typography.Paragraph type="secondary" className="full">
                  {t("descriptor.queryCatalogFunctionHint")}
                </Typography.Paragraph>
              ) : (
                <Form.Item label={t("descriptor.sourceType")}>
                  <Select
                    aria-label={t("descriptor.sourceType")}
                    value={sourceType}
                    onChange={changeSourceType}
                    // Small fixed option list — disable virtualization so jsdom tests can select options.
                    virtual={false}
                    options={[
                      { value: "", label: t("descriptor.sourceTypeHandler") },
                      { value: "pulse", label: t("descriptor.sourceTypePulse") },
                      { value: "script", label: t("descriptor.sourceTypeScript") },
                      { value: "java", label: t("descriptor.sourceTypeJava") },
                      { value: "expression", label: t("descriptor.sourceTypeExpression") },
                      { value: "object-query", label: t("descriptor.sourceTypeObjectQuery") },
                    ]}
                  />
                </Form.Item>
              )}
              {!queryCatalogFunction && presetUsesBuiltinSource(sourceType) && (
                <>
                  <Form.Item label={t("descriptor.builtinFunctionPreset")} className="full">
                    <Select
                      aria-label={t("descriptor.builtinFunctionPreset")}
                      virtual={false}
                      allowClear
                      placeholder={t("descriptor.builtinFunctionPresetPlaceholder")}
                      value={builtinPresetId || undefined}
                      onChange={(next) => {
                        if (!next) {
                          setBuiltinPresetId("");
                          return;
                        }
                        applyBuiltinPresetById(next);
                      }}
                      options={builtinPresetSelectOptions}
                    />
                  </Form.Item>
                  <Typography.Paragraph type="secondary" className="full">
                    {t("descriptor.builtinFunctionPresetHint")}
                  </Typography.Paragraph>
                </>
              )}
              {sourceType === "pulse" && (
                <Form.Item label={t("descriptor.pulseSourceBody")} className="full">
                  <Input.TextArea
                    className="json-editor"
                    rows={4}
                    value={sourceBody}
                    onChange={(e) => setSourceBody(e.target.value)}
                    placeholder='{"variable":"cmdStart"}'
                    spellCheck={false}
                  />
                </Form.Item>
              )}
              {showDataSourcePath && (
                <Form.Item
                  label={t("descriptor.dataSourcePath")}
                  className="full"
                  validateStatus={executeQueryNeedsDataSourcePath ? "error" : undefined}
                  help={
                    executeQueryNeedsDataSourcePath
                      ? t("descriptor.executeQueryDataSourceRequired")
                      : executeQueryHandler
                        ? t("descriptor.executeQueryDataSourceHint")
                        : dataSourceActive
                          ? undefined
                          : t("descriptor.dataSourcePathInactive")
                  }
                >
                  <Select
                    aria-label={t("descriptor.dataSourcePath")}
                    value={dataSourcePath}
                    disabled={!dataSourceActive}
                    virtual={false}
                    onChange={setDataSourcePath}
                    options={dataSourceOptions}
                  />
                </Form.Item>
              )}
              {sourceType === "expression" && (
                <Form.Item
                  className="full"
                  validateStatus={sourceBodyMissing ? "error" : undefined}
                  help={sourceBodyMissing ? t("descriptor.sourceBodyRequired") : undefined}
                >
                  <Typography.Text strong>{t("descriptor.expressionEditor")}</Typography.Text>
                  <BindingExpressionField
                    value={expressionText}
                    formulaLink={expressionFormulaLink}
                    onChange={handleExpressionChange}
                    objectPath={objectPath}
                    variableNames={variableNames}
                    inputFieldNames={inputFieldNames}
                    functionNames={functionNames}
                    variables={variables}
                    entries={expressionCatalog.entries}
                    analyticsCatalogKind="all"
                    editorTitle={t("descriptor.expressionEditor")}
                    onValidate={(expression) => validateFunctionExpression(expression, objectPath)}
                  />
                </Form.Item>
              )}
              {(queryCatalogFunction || sourceType === "object-query") && (
                <Form.Item
                  className="full"
                  validateStatus={sourceBodyMissing ? "error" : undefined}
                  help={sourceBodyMissing ? t("descriptor.sourceBodyRequired") : undefined}
                >
                  <Typography.Text strong>{t("descriptor.objectQueryEditor")}</Typography.Text>
                  <ObjectQuerySpecField
                    value={sourceBody}
                    onChange={setSourceBody}
                    objectPath={objectPath}
                    variableNames={variableNames}
                    editorTitle={t("descriptor.objectQueryEditor")}
                  />
                </Form.Item>
              )}
              {sourceType === "script" && (
                <Form.Item
                  className="full"
                  validateStatus={sourceBodyMissing ? "error" : undefined}
                  help={sourceBodyMissing ? t("descriptor.sourceBodyRequired") : undefined}
                >
                  <FunctionScriptStepsEditor
                    value={sourceBody || defaultScriptBody()}
                    onChange={setSourceBody}
                    callerObjectPath={objectPath}
                  />
                </Form.Item>
              )}
              {sourceType === "java" && (
                <Form.Item
                  className="full"
                  validateStatus={sourceBodyMissing ? "error" : undefined}
                  help={sourceBodyMissing ? t("descriptor.sourceBodyRequired") : undefined}
                >
                  <Typography.Text strong>{t("descriptor.sourceBodyJava")}</Typography.Text>
                  <Suspense
                    fallback={
                      <Input.TextArea
                        className="json-editor"
                        rows={16}
                        value={sourceBody}
                        onChange={(e) => setSourceBody(e.target.value)}
                        spellCheck={false}
                      />
                    }
                  >
                    <JavaFunctionEditor
                      value={sourceBody || DEFAULT_JAVA_FUNCTION_TEMPLATE}
                      onChange={setSourceBody}
                    />
                  </Suspense>
                </Form.Item>
              )}
              {sourceType !== "script" &&
                sourceType !== "java" &&
                sourceType !== "expression" &&
                sourceType !== "object-query" &&
                sourceType !== "pulse" &&
                sourceBody.trim() && (
                <Form.Item label={t("descriptor.sourceBody")} className="full">
                  <Input.TextArea
                    className="json-editor"
                    rows={10}
                    value={sourceBody}
                    onChange={(e) => setSourceBody(e.target.value)}
                    placeholder='{"steps":[{"type":"return","value":{}}]}'
                    spellCheck={false}
                  />
                </Form.Item>
              )}
              <Typography.Paragraph type="secondary" className="full">
                {sourceType === "java"
                  ? t("descriptor.javaHint")
                  : sourceType === "expression"
                    ? t("descriptor.expressionHint")
                    : sourceType === "object-query"
                      ? t("descriptor.objectQueryHint")
                      : sourceType === "pulse"
                        ? t("descriptor.pulseHint")
                        : presetUsesBuiltinSource(sourceType)
                          ? t("descriptor.builtinHandlerHint")
                          : t("descriptor.scriptHint")}
              </Typography.Paragraph>
            </Form>
          </>
        )}

        {!isFunction && !showAdvancedJson && (
          <section className="modal-section">
            <Typography.Title level={4}>{t("descriptor.payloadSchema")}</Typography.Title>
            <DataSchemaEditor
              value={payloadSchema}
              onChange={setPayloadSchema}
              idPrefix="ev-payload"
              showSchemaName={false}
            />
          </section>
        )}

        {!queryCatalogFunction && (
          <section className="modal-section">
            <Space>
              <Switch
                checked={showAdvancedJson}
                onChange={setAdvancedMode}
                aria-label={t("descriptor.advancedJson")}
              />
              <Typography.Text>{t("descriptor.advancedJson")}</Typography.Text>
            </Space>
            {showAdvancedJson && (
              <Input.TextArea
                className="json-editor"
                rows={14}
                value={schemaJson}
                onChange={(e) => setSchemaJson(e.target.value)}
                spellCheck={false}
              />
            )}
          </section>
        )}

        {parseError && <Alert type="error" showIcon title={parseError} />}
        {mutation.error && <Alert type="error" showIcon title={(mutation.error as Error).message} />}
      </Space>
    </Modal>
  );
}
