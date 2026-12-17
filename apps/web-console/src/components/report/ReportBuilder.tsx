import { validPage } from "./reportPage";
import { Button, Checkbox, Space, Tag } from "antd";
import type { TFunction } from "i18next";
import { useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { useOptionalUserTimeZone } from "../../context/useUserTimeZone";
import { enrichReportRunParameters } from "../../utils/report/reportRunParameters";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  deleteReportTemplate,
  downloadReportExportByPath,
  downloadReportTemplate,
  fetchReport,
  previewReport,
  runReportByPath,
  saveReportDefinition,
  saveTreeVariablesReportDefinition,
  uploadReportTemplate,
} from "../../api/reports";
import type {
  ReportColumn,
  ReportDraft,
  ReportExportFormat,
  SaveReportDefinitionPayload,
} from "../../api/reports";
import ReportDesigner from "./ReportDesigner";
import ReportLayoutEditor from "./ReportLayoutEditor";
import { readLayout, validRule } from "./reportLayout";
import ReportArchive from "./ReportArchive";
import ReportResults from "./ReportResults";
import ReportExportControls from "./ReportExportControls";
import PlatformSqlEditorShell from "../platform/PlatformSqlEditorShell";
import { useDataSourceOptions } from "../platform/useDataSourceOptions";
import { DATA_SOURCES_ROOT } from "../../utils/platform/systemFolderConfig";
import { usePersistentTab } from "../../hooks/usePersistentTab";
import {
  buildDefaultParameters,
  defaultParameterValues,
  reconcileParameters,
  inferTemplateFormat,
  isTreeVariablesReport,
  normalizeColumn,
  validateColumns,
  validateParameters,
} from "./reportBuilderUtils";
import type { ReportKind } from "./reportBuilderUtils";

function validationErrorMessage(code: string, t: TFunction): string {
  const [key, value] = code.split(":");
  if (value) {
    if (key === "error.paramInvalid") return t("report:error.paramInvalid", { name: value });
    if (key === "error.paramDuplicate") return t("report:error.paramDuplicate", { name: value });
    if (key === "error.columnLabelRequired") return t("report:error.columnLabelRequired", { field: value });
    if (key === "error.columnFieldDuplicate") return t("report:error.columnFieldDuplicate", { field: value });
  }
  return t(`report:${key}`);
}

function effectiveDataSourcePath(
  data?: { dataSourcePath?: string; legacyAppId?: string } | null,
  draftPath?: string
): string {
  if (draftPath !== undefined) return draftPath.trim();
  const fromReport = data?.dataSourcePath?.trim();
  if (fromReport) return fromReport;
  const legacy = data?.legacyAppId?.trim();
  if (legacy) return `${DATA_SOURCES_ROOT}.${legacy}`;
  return "";
}

interface ReportBuilderProps {
  path: string;
  onClose?: () => void;
  onOpenProperties?: () => void;
  operatorMode?: boolean;
}

interface SqlDraft {
  title?: string;
  dataSourcePath?: string;
  query?: string;
  maxRows?: number;
  refreshIntervalMs?: number;
}

interface TreeDraft {
  title?: string;
  devicePathPattern?: string;
  variableName?: string;
  maxRows?: number;
  refreshIntervalMs?: number;
}

type ReportTab = "data" | "template";
const REPORT_TABS: readonly ReportTab[] = ["data", "template"];
const OPERATOR_REPORT_TABS: readonly ReportTab[] = ["data"];

function ColumnsEditor({
  columns,
  onChange,
}: {
  columns: ReportColumn[];
  onChange: (columns: ReportColumn[]) => void;
}) {
  const { t } = useTranslation("report");
  return (
    <div className="report-builder-columns full">
      <div className="report-builder-columns-head">
        <span>{t("columns.title")}</span>
        <Button
          size="small"
          onClick={() => onChange([...columns, { field: "", label: "" }])}
        >
          {t("columns.add")}
        </Button>
      </div>
      {columns.length === 0 && <p className="hint">{t("columns.empty")}</p>}
      <table className="report-builder-columns-table">
        <thead>
          <tr>
            <th>{t("columns.field")}</th>
            <th>{t("columns.label")}</th>
            <th />
          </tr>
        </thead>
        <tbody>
          {columns.map((col, index) => (
            <tr key={index}>
              <td>
                <input
                  className="mono"
                  aria-label={t("columns.field") + " " + (index + 1)}
                  value={col.field}
                  onChange={(e) => {
                    const next = [...columns];
                    next[index] = { ...col, field: e.target.value };
                    onChange(next);
                  }}
                  placeholder="item_code"
                />
              </td>
              <td>
                <input
                  aria-label={t("columns.label") + " " + (index + 1)}
                  value={col.label}
                  onChange={(e) => {
                    const next = [...columns];
                    next[index] = { ...col, label: e.target.value };
                    onChange(next);
                  }}
                  placeholder={t("columns.placeholder.label")}
                />
              </td>
              <td>
                {([-1, 1] as const).map(offset => (
                  <Button key={offset} size="small" disabled={!columns[index + offset]}
                    aria-label={t(offset < 0 ? "design.up" : "design.down") + " " + (col.label || index + 1)}
                    onClick={() => {
                      const next = [...columns];
                      next.splice(index, 1);
                      next.splice(index + offset, 0, col);
                      onChange(next);
                    }}>{offset < 0 ? "↑" : "↓"}</Button>
                ))}
                <Button
                  size="small"
                  danger
                  aria-label={t("common:action.delete") + " " + (col.field || index + 1)}
                  onClick={() => onChange(columns.filter((_, i) => i !== index))}
                >
                  ×
                </Button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function ParametersEditor({
  parameters,
  values,
  setValues,
  onChange,
}: {
  parameters: string[];
  values: string[];
  setValues: (values: string[]) => void;
  onChange: (parameters: string[], removed?: number) => void;
}) {
  const { t } = useTranslation("report");
  return (
    <div className="report-builder-parameters full">
      <div className="report-builder-columns-head">
        <span>{t("parameters.title")}</span>
        <Button size="small" onClick={() => { onChange([...parameters, ""]); setValues([...values, ""]); }}>
          {t("parameters.add")}
        </Button>
      </div>
      {parameters.length === 0 && <p className="hint">{t("parameters.empty")}</p>}
      <ul className="report-builder-param-list">
        {parameters.map((name, index) => (
          <li key={index}>
            <input
              className="mono"
              aria-label={t("parameters.title") + " " + (index + 1)}
              value={name}
              onChange={(e) => {
                const next = [...parameters];
                next[index] = e.target.value;
                onChange(next);
              }}
              placeholder="status"
            />
            <input
              aria-label={t("defaultParams.label") + " " + (index + 1)}
              placeholder={t("defaultParams.label")}
              value={values[index] ?? ""}
              onChange={e => setValues(values.map((value, i) => i === index ? e.target.value : value))}
            />
            <Button
              size="small"
              danger
              aria-label={t("common:action.delete") + " " + (name || index + 1)}
              onClick={() => {
                onChange(parameters.filter((_, i) => i !== index), index);
                setValues(values.filter((_, i) => i !== index));
              }}
            >
              ×
            </Button>
          </li>
        ))}
      </ul>
    </div>
  );
}

export default function ReportBuilder(props: ReportBuilderProps) {
  return <ReportWorkspace key={props.path} {...props} />;
}

function ReportWorkspace({
  path,
  onClose,
  onOpenProperties,
  operatorMode = false,
}: ReportBuilderProps) {
  const { t } = useTranslation(["report", "common", "platform"]);
  const queryClient = useQueryClient();
  const [activeTab, setActiveTab] = usePersistentTab<ReportTab>(
    `report:${operatorMode ? "operator" : "admin"}:${path}`,
    "data",
    operatorMode ? OPERATOR_REPORT_TABS : REPORT_TABS
  );
  const [mode, setMode] = useState<"view" | "edit">("view");
  const [sqlDraft, setSqlDraft] = useState<SqlDraft | null>(null);
  const [treeDraft, setTreeDraft] = useState<TreeDraft | null>(null);
  const [editKind, setEditKind] = useState<ReportKind>("sql");
  const [parameters, setParameters] = useState<string[]>([]);
  const [columns, setColumns] = useState<ReportColumn[]>([]);
  const [layoutDraft, setLayoutDraft] = useState<string>();
  const [originalDefaults, setOriginalDefaults] = useState<unknown[]>([]);
  const [defaults, setDefaults] = useState<string[]>([]);
  const [paramValues, setParamValues] = useState<Record<string, string>>({});
  const [applied, setApplied] = useState<Record<string, string> | null>(null);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [templateError, setTemplateError] = useState<string | null>(null);
  const exportVersion = useRef(0);
  const [exportError, setExportError] = useState<string | null>(null);
  const [exportBusy, setExportBusy] = useState(false);
  const [uploadPolicy, setUploadPolicy] = useState<{ path: string; strict: boolean } | null>(null);
  const strictUpload = uploadPolicy?.path === path ? uploadPolicy.strict : undefined;
  const [templateBusy, setTemplateBusy] = useState(false);
  const [fallback, setFallback] = useState(false);
  const userTimeZone = useOptionalUserTimeZone();

  const reportQuery = useQuery({
    queryKey: ["report", path],
    queryFn: () => fetchReport(path),
  });

  const dataSourcesQuery = useDataSourceOptions(!operatorMode && mode === "edit" && editKind === "sql");
  const reportKind: ReportKind = isTreeVariablesReport(reportQuery.data?.reportType)
    ? "tree-variables"
    : "sql";
  const activeKind = mode === "edit" ? editKind : reportKind;

  const saved = reportQuery.data;
  const layout = layoutDraft ?? saved?.layout ?? "";
  const savedNames = saved?.parameters ?? [];
  const schema = JSON.stringify(savedNames);
  const [runtimeSchema, setRuntimeSchema] = useState<string>();
  const savedValues = defaultParameterValues(savedNames, saved?.defaultParameters);
  const savedColumns = (saved?.columns ?? []).map(normalizeColumn);
  const isDirty = applied !== null && (
    layout !== (saved?.layout ?? "") || sqlDraft !== null || treeDraft !== null || editKind !== reportKind ||
    JSON.stringify(columns) !== JSON.stringify(savedColumns) ||
    JSON.stringify(parameters) !== JSON.stringify(savedNames) ||
    JSON.stringify(defaults) !== JSON.stringify(savedNames.map(name => savedValues[name]))
  );

  function resetDefinition() {
    setLayoutDraft(undefined);
    setColumns(savedColumns);
    setParameters(savedNames);
    setOriginalDefaults(savedNames.map(name => saved?.defaultParameters?.[name]));
    setDefaults(savedNames.map(name => savedValues[name]));
    setEditKind(reportKind);
    setSqlDraft(null);
    setTreeDraft(null);
    setFallback(false);
    setSaveError(null);
  }

  useEffect(() => {
    if (!saved || runtimeSchema === schema) return;
    if (mode === "view" || applied === null) resetDefinition();
    setParamValues(previous => reconcileParameters(previous, savedValues));
    setApplied(previous => reconcileParameters(previous ?? {}, savedValues));
    setRuntimeSchema(schema);
    // Keep unsaved definition edits and distinguish typed inputs from the last run.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [saved, schema, runtimeSchema, mode, applied]);

  const effectiveSql = useMemo(() => {
    const base = reportQuery.data;
    if (!base) return null;
    return {
      title: sqlDraft?.title ?? base.title,
      dataSourcePath: effectiveDataSourcePath(base, sqlDraft?.dataSourcePath),
      query: sqlDraft?.query ?? base.query ?? "",
      maxRows: sqlDraft?.maxRows ?? base.maxRows,
      refreshIntervalMs: sqlDraft?.refreshIntervalMs ?? base.refreshIntervalMs,
    };
  }, [reportQuery.data, sqlDraft]);

  const effectiveTree = useMemo(() => {
    const base = reportQuery.data;
    if (!base) return null;
    return {
      title: treeDraft?.title ?? base.title,
      devicePathPattern: treeDraft?.devicePathPattern ?? base.devicePathPattern ?? "",
      variableName: treeDraft?.variableName ?? base.variableName ?? "",
      maxRows: treeDraft?.maxRows ?? base.maxRows,
      refreshIntervalMs: treeDraft?.refreshIntervalMs ?? base.refreshIntervalMs,
    };
  }, [reportQuery.data, treeDraft]);

  // The by-path run and export endpoints always use the persisted definition.
  const canRun = runtimeSchema === schema && applied !== null && Boolean(saved && (reportKind === "tree-variables"
    ? saved.devicePathPattern?.trim() && saved.variableName?.trim()
    : saved.query?.trim() && effectiveDataSourcePath(saved)));
  const hasTemplate = Boolean(saved?.hasTemplate);
  const paramsPending = applied !== null && JSON.stringify(paramValues) !== JSON.stringify(applied);
  const runParameters = useMemo(() => enrichReportRunParameters(
    Object.fromEntries(Object.entries(applied ?? {}).filter(([, value]) => value.trim())),
    userTimeZone?.timeZone
  ), [applied, userTimeZone?.timeZone]);

  const runEnabled = canRun && activeTab === "data" && mode === "view";
  const runQuery = useQuery({
    queryKey: ["report-run", path, schema, runParameters, reportKind, saved?.query, saved?.dataSourcePath,
      saved?.devicePathPattern, saved?.variableName, saved?.columns, saved?.layout, saved?.maxRows, saved?.defaultParameters],
    queryFn: () => runReportByPath(path, runParameters),
    enabled: runEnabled,
    retry: false,
    staleTime: 0,
    refetchInterval: mode === "view" && runEnabled && !paramsPending ? saved?.refreshIntervalMs : false,
  });

  function executeSaved() {
    exportVersion.current++;
    setExportError(null);
    setActiveTab("data");
    setFallback(false);
    if (paramsPending) setApplied(paramValues);
    else if (runEnabled) void runQuery.refetch();
  }

  function draftPayload(): ReportDraft {
      if (!reportQuery.data) throw new Error(t("report:loading"));
      const parsed = readLayout(layout);
      const blocks = parsed?.base.ispfPageV1;
      if (validPage(blocks) && blocks.some(b => b.kind === "details" && b.condition &&
          !columns.some(col => col.field.trim() === b.field))) throw new Error(t("report:page.badField"));
      const rule = parsed?.rule;
      if (rule && !validRule(rule, columns)) throw new Error(t("report:design.invalid"));
      const limits = editKind === "tree-variables" ? effectiveTree : effectiveSql;
      if (!limits?.title.trim()) throw new Error(t("report:ui.titleRequired"));
      if (!Number.isInteger(limits.maxRows) || limits.maxRows < 1 ||
          !Number.isInteger(limits.refreshIntervalMs) || limits.refreshIntervalMs < 1) {
        throw new Error(t("report:ui.limits"));
      }
      if (editKind === "tree-variables") {
        const columnError = validateColumns(columns.map(normalizeColumn));
        if (columnError) throw new Error(validationErrorMessage(columnError, t));
        const devicePathPattern = (treeDraft?.devicePathPattern ?? reportQuery.data.devicePathPattern ?? "").trim();
        const variableName = (treeDraft?.variableName ?? reportQuery.data.variableName ?? "").trim();
        if (!devicePathPattern) throw new Error(t("report:error.devicePathPattern"));
        if (!variableName) throw new Error(t("report:error.variableName"));
        return { tree: {
          title: treeDraft?.title ?? reportQuery.data.title,
          devicePathPattern,
          variableName,
          layout: layoutDraft,
          columns: columns.map(normalizeColumn),
          maxRows: treeDraft?.maxRows ?? reportQuery.data.maxRows,
          refreshIntervalMs: treeDraft?.refreshIntervalMs ?? reportQuery.data.refreshIntervalMs,
        } };
      }

      const dataSourcePath = effectiveDataSourcePath(reportQuery.data, sqlDraft?.dataSourcePath);
      const query = (sqlDraft?.query ?? reportQuery.data.query ?? "").trim();
      if (!dataSourcePath) {
        throw new Error(t("report:error.dataSource"));
      }
      if (!query) {
        throw new Error(t("report:error.sqlQuery"));
      }
      const paramNames = parameters.map((p) => p.trim());
      const paramError = validateParameters(paramNames);
      if (paramError) throw new Error(validationErrorMessage(paramError, t));
      const columnError = validateColumns(columns.map(normalizeColumn));
      if (columnError) throw new Error(validationErrorMessage(columnError, t));

      const payload: SaveReportDefinitionPayload = {
        title: sqlDraft?.title ?? reportQuery.data.title,
        dataSourcePath,
        query,
        layout: layoutDraft,
        parameters: paramNames,
        columns: columns.map(normalizeColumn),
        defaultParameters: buildDefaultParameters(paramNames,
          Object.fromEntries(paramNames.map((name, i) => [name, defaults[i]])),
          Object.fromEntries(paramNames.map((name, i) => [name, originalDefaults[i]]))),
        maxRows: sqlDraft?.maxRows ?? reportQuery.data.maxRows,
        refreshIntervalMs: sqlDraft?.refreshIntervalMs ?? reportQuery.data.refreshIntervalMs,
      };
      return { sql: payload };
  }

  const previewTarget = useRef<HTMLDivElement>(null);
  const preview = useMutation({
    mutationFn: async () => {
      const draft = draftPayload();
      const values = "sql" in draft ? draft.sql.defaultParameters ?? {} : {};
      return previewReport(path, draft, enrichReportRunParameters(values, userTimeZone?.timeZone));
    },
  });
  useEffect(() => {
    if (preview.data || preview.error) previewTarget.current?.scrollIntoView({ block: "nearest" });
  }, [preview.data, preview.error]);

  const saveMutation = useMutation({
    mutationFn: async () => {
      const draft = draftPayload();
      return "sql" in draft ? saveReportDefinition(path, draft.sql) : saveTreeVariablesReportDefinition(path, draft.tree);
    },
    onSuccess: (definition) => {
      if (!definition) return;
      setSaveError(null);
      exportVersion.current++;
      setExportError(null);
      preview.reset();
      const names = definition.parameters ?? [];
      const values = defaultParameterValues(names, definition.defaultParameters);
      setParameters(names);
      setOriginalDefaults(names.map(name => definition.defaultParameters?.[name]));
      setLayoutDraft(undefined);
      setColumns((definition.columns ?? []).map(normalizeColumn));
      setDefaults(names.map(name => values[name]));
      setEditKind(isTreeVariablesReport(definition.reportType) ? "tree-variables" : "sql");
      setSqlDraft(null);
      setTreeDraft(null);
      setParamValues(values);
      setApplied(values);
      setRuntimeSchema(JSON.stringify(names));
      setFallback(false);
      queryClient.setQueryData(["report", path], definition);
      void queryClient.invalidateQueries({ queryKey: ["report-run", path], refetchType: "none" });
      setMode("view");
    },
    onError: (error: Error) => setSaveError(error.message),
  });

  async function handleExport(format: ReportExportFormat) {
    exportVersion.current++;
    setExportError(null);
    setFallback(false);
    const version = exportVersion.current;
    setExportBusy(true);
    try {
      const exportParams = Object.fromEntries(Object.entries(runParameters).map(([name, value]) => [name, String(value)]));
      await downloadReportExportByPath(path, format, exportParams, () => {
        if (version === exportVersion.current) setFallback(true);
      });
    } catch (error) {
      if (version === exportVersion.current) setExportError((error as Error).message);
    } finally {
      setExportBusy(false);
    }
  }

  async function handleTemplateUpload(file: File) {
    setTemplateBusy(true);
    setTemplateError(null);
    const inferredFormat = inferTemplateFormat(file.name, "");
    if (inferredFormat !== "xlsx" && inferredFormat !== "xls") {
      setTemplateBusy(false);
      setTemplateError(t("report:ui.excelOnly"));
      return;
    }
    try {
      const updated = await uploadReportTemplate(path, inferredFormat, file, strictUpload);
      queryClient.setQueryData(["report", path], updated);
      setUploadPolicy(null);
      await queryClient.invalidateQueries({ queryKey: ["report", path] });
    } catch (error) {
      setTemplateError((error as Error).message);
    } finally {
      setTemplateBusy(false);
    }
  }

  async function handleTemplateDelete() {
    if (!window.confirm(t("report:ui.removeTemplate"))) return;
    setTemplateBusy(true);
    setTemplateError(null);
    try {
      await deleteReportTemplate(path);
      setUploadPolicy(null);
      await queryClient.invalidateQueries({ queryKey: ["report", path] });
    } catch (error) {
      setTemplateError((error as Error).message);
    } finally {
      setTemplateBusy(false);
    }
  }

  const title = (mode === "edit" ? (activeKind === "tree-variables" ? effectiveTree : effectiveSql)?.title : saved?.title)
    ?? path.split(".").pop() ?? path;

  const busy = saveMutation.isPending || preview.isPending;
  const toolbar = (
    <Space wrap>
      {!operatorMode && (
        <Button
          disabled={!saved || busy}
          type={mode === "edit" ? "primary" : "default"}
          onClick={() => {
            setMode(mode === "edit" ? "view" : "edit");
            setActiveTab("data");
            preview.reset();
            exportVersion.current++;
            setExportError(null);
            setFallback(false);
          }}
        >
          {mode === "edit" ? t("report:mode.view") : t("report:mode.edit")}
        </Button>
      )}
      {mode === "edit" && activeTab === "data" && <ReportDesigner
        title={title} columns={columns} layout={layout} preview={preview.data} disabled={busy || !saved}
        onApply={value => {
          preview.reset();
          setSaveError(null);
          setLayoutDraft(value);
        }}
      />}
      {mode === "edit" ? (
        <Button type="primary" loading={preview.isPending} disabled={busy || activeTab !== "data"}
          onClick={() => { setSaveError(null); preview.mutate(); }}>
          {t("report:ui.preview")}
        </Button>
      ) : (
        <>
          <Button type="primary" onClick={executeSaved} disabled={!canRun} loading={runQuery.isFetching}
            aria-label={runQuery.isFetching ? t("report:running") : t("report:run")}
            aria-busy={runQuery.isFetching}>
            {runQuery.isFetching ? t("report:running") : t("report:run")}
          </Button>
          {saved?.strictTemplate && <Tag color="blue">{t("report:template.strictActive")}</Tag>}
          <ReportExportControls disabled={!canRun || paramsPending || runQuery.isFetching || runQuery.isError}
            busy={exportBusy} onExport={handleExport} />
          <ReportArchive key={path} path={path} parameters={runParameters}
            canCreate={canRun && !paramsPending && !runQuery.isFetching && !runQuery.isError} />
        </>
      )}
    </Space>
  );

  return (
    <PlatformSqlEditorShell
      fillHeight
      title={title}
      path={path}
      subtitle={
        activeKind === "tree-variables"
          ? t("report:kind.treeVariables")
          : t("report:subtitle.sql")
      }
      className="report-workspace"
      onClose={onClose && (() => { if (!isDirty || window.confirm(t("report:ui.discard"))) onClose(); })}
      onOpenProperties={onOpenProperties}
      toolbar={toolbar}
    >
      {isDirty && <div role="status" className="banner warning report-builder-banner">{t("report:ui.unsaved")}</div>}
      {fallback && <div role="alert" className="banner warning">{t("report:ui.fallback")}</div>}
      {applied !== null && !canRun && saved && mode === "view" && (
        <div className="banner warning report-builder-banner">
          {activeKind === "tree-variables"
            ? t("report:hint.treeVariables")
            : !effectiveDataSourcePath(saved)
              ? t("report:hint.dataSource")
              : t("report:hint.sqlQuery")}
        </div>
      )}

      <div className="report-tabs">
        <Button
          type={activeTab === "data" ? "primary" : "default"}
          onClick={() => setActiveTab("data")}
        >
          {t("report:tab.data")}
        </Button>
        {!operatorMode && (
          <Button
            type={activeTab === "template" ? "primary" : "default"}
            onClick={() => setActiveTab("template")}
          >
            {t("report:tab.template")}
          </Button>
        )}
      </div>

      {exportError && (
        <div className="banner error report-builder-banner">{exportError}</div>
      )}

      {activeTab === "template" && !operatorMode && (
        <div className="banner report-builder-banner">
          {t("report:template.xlsFallback")}
        </div>
      )}

      {activeTab === "template" && !operatorMode && (
        <div className="report-template-panel section-body">
          <p className="hint">
            {t("report:template.uploadHint")}
          </p>
          <p className="hint">
            {t("report:template.status")}{" "}
            {hasTemplate
              ? t("report:template.loaded", { format: reportQuery.data?.templateFormat || "?" })
              : t("report:template.notSet")}
          </p>
          <p className="hint">
            {t("report:template.bandHint")}
          </p>
          <p className="hint">{t("report:ui.excelOnly")}</p>
          {saved?.strictTemplate && <Tag color="blue">{t("report:template.strictActive")}</Tag>}
          <Checkbox checked={strictUpload ?? saved?.strictTemplate ?? false} disabled={templateBusy || !saved}
            onChange={event => setUploadPolicy({ path, strict: event.target.checked })}>
            {t("report:template.strictUpload")}
          </Checkbox>
          <p className="hint">{t("report:template.strictHint")}</p>
          <label className="full">
            {t("report:template.fileLabel")}
            <input
              type="file"
              accept=".xlsx,.xls"
              disabled={templateBusy || !saved}
              onChange={(e) => {
                const file = e.target.files?.[0];
                if (file) void handleTemplateUpload(file);
                e.target.value = "";
              }}
            />
          </label>
          <div className="form-actions">
            {hasTemplate && (
              <Space wrap>
                <Button
                  disabled={templateBusy}
                  onClick={async () => {
                    setTemplateBusy(true);
                    setTemplateError(null);
                    try {
                      await downloadReportTemplate(path);
                    } catch (error) {
                      setTemplateError((error as Error).message);
                    } finally {
                      setTemplateBusy(false);
                    }
                  }}
                >
                  {t("report:template.download")}
                </Button>
                <Button
                  disabled={templateBusy}
                  danger
                  onClick={() => void handleTemplateDelete()}
                >
                  {t("report:template.delete")}
                </Button>
              </Space>
            )}
          </div>
          {templateError && <div className="banner error">{templateError}</div>}
        </div>
      )}

      {activeTab === "data" && mode === "edit" && !operatorMode && (
        <fieldset className="report-editor-form section-body form-grid" disabled={busy}
          onChange={() => { preview.reset(); setSaveError(null); }}>
          <p className="hint full">{t("report:ui.previewHint")}</p>
          <label className="full report-builder-kind">
            {t("report:kind.label")}
            <select
              value={editKind}
              onChange={(e) => setEditKind(e.target.value as ReportKind)}
            >
              <option value="sql">{t("report:kind.sql")}</option>
              <option value="tree-variables">{t("report:kind.treeVariablesOption")}</option>
            </select>
          </label>

          <label>
            {t("report:title.label")}
            <input
              value={
                editKind === "tree-variables"
                  ? (treeDraft?.title ?? reportQuery.data?.title ?? "")
                  : (sqlDraft?.title ?? reportQuery.data?.title ?? "")
              }
              onChange={(e) =>
                editKind === "tree-variables"
                  ? setTreeDraft((prev) => ({ ...prev, title: e.target.value }))
                  : setSqlDraft((prev) => ({ ...prev, title: e.target.value }))
              }
            />
          </label>

          {editKind === "sql" ? (
            <>
              <label>
                {t("report:ui.source")} *
                <select
                  value={sqlDraft?.dataSourcePath ?? effectiveDataSourcePath(reportQuery.data) ?? ""}
                  onChange={(e) =>
                    setSqlDraft((prev) => ({
                      ...prev,
                      dataSourcePath: e.target.value,
                    }))
                  }
                >
                  <option value="">{t("platform:sqlBinding.selectPlaceholder")}</option>
                  {effectiveSql?.dataSourcePath && !dataSourcesQuery.data?.some(item => item.path === effectiveSql.dataSourcePath) &&
                    <option value={effectiveSql.dataSourcePath}>{effectiveSql.dataSourcePath}</option>}
                  {(dataSourcesQuery.data ?? []).map((source) => (
                    <option key={source.path} value={source.path}>
                      {source.displayName} ({source.path})
                    </option>
                  ))}
                </select>
              </label>
              {dataSourcesQuery.isError && <p className="full error" role="alert">{dataSourcesQuery.error.message}
                <Button onClick={() => void dataSourcesQuery.refetch()}>{t("common:action.refresh")}</Button></p>}
              <p className="hint full">
                {t("report:ui.sqlHint")}
              </p>
              <label className="full report-builder-sql">
                SQL (SELECT / WITH)
                <textarea
                  className="mono report-builder-sql-input"
                  value={sqlDraft?.query ?? reportQuery.data?.query ?? ""}
                  onChange={(e) => setSqlDraft((prev) => ({ ...prev, query: e.target.value }))}
                />
              </label>
              <ParametersEditor parameters={parameters} onChange={(next, removed) => {
                preview.reset();
                setSaveError(null);
                setParameters(next);
                if (removed !== undefined) setOriginalDefaults(old => old.filter((_, i) => i !== removed));
              }} values={defaults} setValues={setDefaults} />
            </>
          ) : (
            <>
              <label className="full">
                {t("report:ui.pattern")} *
                <input
                  className="mono"
                  value={treeDraft?.devicePathPattern ?? reportQuery.data?.devicePathPattern ?? ""}
                  onChange={(e) =>
                    setTreeDraft((prev) => ({ ...prev, devicePathPattern: e.target.value }))
                  }
                  placeholder={t("report:devicePathPattern.placeholder")}
                />
              </label>
              <label>
                {t("report:ui.variable")} *
                <input
                  className="mono"
                  value={treeDraft?.variableName ?? reportQuery.data?.variableName ?? ""}
                  onChange={(e) =>
                    setTreeDraft((prev) => ({ ...prev, variableName: e.target.value }))
                  }
                  placeholder="temperature"
                />
              </label>
              <p className="hint full">
                {t("report:treeVariables.description")}
              </p>
            </>
          )}

          <ReportLayoutEditor columns={columns} layout={layout} onChange={value => {
            preview.reset();
            setSaveError(null);
            setLayoutDraft(value);
          }} />
          <ColumnsEditor columns={columns} onChange={next => { preview.reset(); setSaveError(null); setColumns(next); }} />

          <label>
            {t("report:ui.rows")}
            <input
              type="number" min={1}
              value={
                editKind === "tree-variables"
                  ? (treeDraft?.maxRows ?? reportQuery.data?.maxRows ?? 1000)
                  : (sqlDraft?.maxRows ?? reportQuery.data?.maxRows ?? 1000)
              }
              onChange={(e) => {
                const maxRows = Number(e.target.value);
                if (editKind === "tree-variables") {
                  setTreeDraft((prev) => ({ ...prev, maxRows }));
                } else {
                  setSqlDraft((prev) => ({ ...prev, maxRows }));
                }
              }}
            />
          </label>
          <label>
            {t("report:ui.interval")}
            <input
              type="number" min={1}
              value={
                editKind === "tree-variables"
                  ? (treeDraft?.refreshIntervalMs ?? reportQuery.data?.refreshIntervalMs ?? 30000)
                  : (sqlDraft?.refreshIntervalMs ?? reportQuery.data?.refreshIntervalMs ?? 30000)
              }
              onChange={(e) => {
                const refreshIntervalMs = Number(e.target.value);
                if (editKind === "tree-variables") {
                  setTreeDraft((prev) => ({ ...prev, refreshIntervalMs }));
                } else {
                  setSqlDraft((prev) => ({ ...prev, refreshIntervalMs }));
                }
              }}
            />
          </label>

          <div className="form-actions full">
            <Space wrap>
              <Button type="primary" disabled={busy} loading={saveMutation.isPending}
                onClick={() => saveMutation.mutate()}>{t("common:action.save")}</Button>
              {isDirty && <Button disabled={busy} onClick={() => { resetDefinition(); preview.reset(); }}>
                {t("common:action.cancel")}
              </Button>}
            </Space>
          </div>
          {saveError && <div role="alert" className="banner error full">{saveError}</div>}
        </fieldset>
      )}

      {activeTab === "data" && mode === "view" && reportKind === "sql" && savedNames.length > 0 && (
        <form className="report-params section-body" onSubmit={event => {
          event.preventDefault();
          if (canRun && !runQuery.isFetching) executeSaved();
        }}>
          {savedNames.map(name => (
            <label key={name}>{name}
              <input value={paramValues[name] ?? ""} onChange={event => {
                setParamValues({ ...paramValues, [name]: event.target.value });
                exportVersion.current++;
                setExportError(null);
                setFallback(false);
              }} />
            </label>
          ))}
          <Button onClick={() => {
            exportVersion.current++;
            setParamValues(savedValues);
            setExportError(null);
            setFallback(false);
          }}>{t("report:ui.reset")}</Button>
          {paramsPending && <p role="status" className="hint">{t("report:ui.apply")}</p>}
        </form>
      )}

      {activeTab === "data" && (
        <div ref={previewTarget} className="section-body report-builder-results">
          {mode === "edit" && preview.isError && <div role="alert" className="banner error">{preview.error.message}</div>}
          {reportQuery.isLoading && <p className="hint">{t("report:loading")}</p>}
          {reportQuery.error && <div role="alert" className="banner error">{reportQuery.error.message}
            <Button onClick={() => void reportQuery.refetch()}>{t("common:action.refresh")}</Button>
          </div>}
          {mode === "view" && runQuery.error && <div role="alert" className="banner error">{runQuery.error.message}</div>}
          {mode === "edit" && preview.data && <ReportResults result={preview.data} draft />}
          {mode === "view" && canRun && runQuery.data && !runQuery.isError && !paramsPending && <ReportResults result={runQuery.data} receivedAt={runQuery.dataUpdatedAt} />}
        </div>
      )}
    </PlatformSqlEditorShell>
  );
}
