import { HttpResponseError } from "../../api/httpClient";
import { comparisonBase, type Submission, PropertyDraftContext, type EditorState } from "./propertyDrafts";
import { useContext, lazy, Suspense, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Alert, Button, Input, Switch, Tag } from "antd";
import {
  deleteEvent,
  deleteFunction,
  deleteObject,
  deleteVariable,
  fetchAnalyticsTags,
  fetchObjectEditor,
  setVariable,
  updateObject,
  updateVariableHistory,
  fetchAuthMe,
} from "../../api";
import { fetchBlueprintAttachments } from "../../api/blueprints";
import { inspectorQueryLoading, resolveInspectorEditor, useInspectorObjectEditor } from "../../hooks/useInspectorQueries";
import { useVariablesQuery } from "../../hooks/useVariablesQuery";
import type {
  EventDescriptor,
  FunctionDescriptor,
  ObjectEditorDto,
  DataRecord,
  VariableDto,
} from "../../types";
import { OBJECT_WS_EVENT, sendPresence } from "../../hooks/useObjectWebSocket";
import type { ObjectWsMessage } from "../../hooks/useObjectWebSocket";
import {
  cloneRecord,
  ensureRecord,
  recordsEqual,
  setFieldValue,
} from "../../utils/ui/record";
import { applyRemoteVariables } from "../../utils/object/objectPropertiesRemoteSync";
import { splitScheduleActionPair } from "../../utils/object/scheduleActionSave";
import { replaceScheduleAction } from "../../api/platformSchedules";
import IconPicker from "../icons/IconPicker";
import ObjectTreeIcon from "../icons/ObjectTreeIcon";
import VariableFieldEditor from "./VariableFieldEditor";
import {
  formatHistoryRetention,
  historyStateEqual,
  historyStateFromVariable,
  telemetryModeToApi,
} from "./variableHistoryModel";
import type { VariableHistoryState } from "./variableHistoryModel";
import { canDeleteObjectPath } from "../../utils/platform/platformSystemPaths";
import { isBlueprintOwned } from "../../utils/platform/blueprintOwnership";
import { filterUserVariableNames, isDeletableUserVariable, isHiddenObjectVariable } from "../../utils/platform/systemVariables";
import { localizedSystemObjectDescription } from "../../utils/platform/systemFolderI18n";
import CopyFunctionDialog from "./CopyFunctionDialog";
import CreateVariableDialog from "./CreateVariableDialog";
import CopyVariableDialog from "./CopyVariableDialog";
import EditDescriptorDialog from "./EditDescriptorDialog";
import EditVariableDialog from "./EditVariableDialog";
import InvokeFunctionDialog from "../runtime/InvokeFunctionDialog";
import FireEventDialog from "../runtime/FireEventDialog";
import ObjectFederationBindSection from "../federation/ObjectFederationBindSection";
import DeviceDriverPanel from "../DeviceDriverPanel";
import HaystackMetadataPanel from "./HaystackMetadataPanel";
import BrickMetadataPanel from "../platform/BrickMetadataPanel";
import ResolvedTimeZoneBadge from "../ui/ResolvedTimeZoneBadge";
import PathBreadcrumb from "../ui/PathBreadcrumb";
import ApplicationDeployPanel from "../platform/ApplicationDeployPanel";
import TreeSubtreeExportPanel from "./TreeSubtreeExportPanel";
import PackageImportPanel from "../platform/PackageImportPanel";
import ObjectAclPanel from "./ObjectAclPanel";
import ObjectComputationsPanel from "./ObjectComputationsPanel";
import ObjectSimulationPanel from "./ObjectSimulationPanel";
import FunctionInvokeJournalPanel from "../runtime/FunctionInvokeJournalPanel";
import ObjectChangeHistoryPanel from "../journal/ObjectChangeHistoryPanel";
import VariableHistoryPanel from "./VariableHistoryPanel";
import { comparisonSignals, historizableFieldsFromVariable } from "../../utils/object/variableHistoryFields";
import { historianTagOwnedByObject } from "../../utils/analytics/analyticsPath";
import { resolveApplicationAppId } from "../../utils/platform/applicationPath";
import EditLeaseBanner from "./EditLeaseBanner";
import { usePersistentTab } from "../../hooks/usePersistentTab";
import { usePublishAdminFocus } from "../../hooks/usePublishAdminFocus";
import type { AdminClientFocus } from "../../context/useAdminFocus";
import { OBJECT_EDITOR_TABS, visibleObjectEditorTabs } from "./tabs";
import type { ObjectEditorTab } from "./tabs";
import { isSpecializedEditorObject } from "../../utils/object/editorObject";

const EventJournalPanel = lazy(() => import("../operator/EventJournalPanel"));

interface ObjectPropertiesEditorProps {
  path: string;
  onClose?: () => void;
  onDeleted: () => void;
  canManage?: boolean;
  /** Per-object ACL editor — platform admin only. */
  canManageAcl?: boolean;
  /** Render inside Explorer detail pane (no breadcrumb). */
  embedded?: boolean;
  /** Navigate to a parent path when breadcrumb is clicked. */
  onSelectPath?: (path: string) => void;
  /** Return to the specialized workspace editor (dashboard, SQL binding, data source, …). */
  onOpenEditor?: () => void;
}

type Tab = ObjectEditorTab;


function historyFromVariable(v: VariableDto): VariableHistoryState {
  return historyStateFromVariable(v);
}

function historyEqual(
  a: VariableHistoryState | null | undefined,
  b: VariableHistoryState | null | undefined,
): boolean {
  return historyStateEqual(a, b);
}

function carryEdits(current: EditorState, base: EditorState, next: EditorState) {
  const merged = { ...next, variables: { ...next.variables }, variableHistory: { ...next.variableHistory } };
  let changed = false;
  for (const key of ["displayName", "description", "iconId"] as const) {
    if (current[key] === base[key] || current[key] === next[key]) continue;
    if (next[key] !== base[key]) return null;
    Object.assign(merged, { [key]: current[key] });
    changed = true;
  }
  for (const key of Object.keys(next.variables)) {
    if (!current.variables[key] || !base.variables[key]) continue;
    const value = current.variables[key];
    if (!recordsEqual(value, base.variables[key]) && !recordsEqual(value, next.variables[key])) {
      if (!recordsEqual(next.variables[key], base.variables[key])) return null;
      merged.variables[key] = value;
      changed = true;
    }
    const history = current.variableHistory[key];
    if (!historyEqual(history, base.variableHistory[key]) && !historyEqual(history, next.variableHistory[key])) {
      if (!historyEqual(next.variableHistory[key], base.variableHistory[key])) return null;
      merged.variableHistory[key] = history;
      changed = true;
    }
  }
  return changed ? merged : next;
}

function buildState(data: ObjectEditorDto): EditorState {
  const variables: Record<string, DataRecord> = {};
  const variableHistory: Record<string, VariableHistoryState> = {};
  for (const v of data.variables) {
    if (v.name === "uiIcon") {
      continue;
    }
    variables[v.name] = ensureRecord(v);
    variableHistory[v.name] = historyFromVariable(v);
  }
  return {
    displayName: data.object.displayName,
    description: data.object.description,
    iconId: data.object.iconId ?? null,
    variables,
    variableHistory,
  };
}

function formatRowCell(value: unknown): string {
  if (value == null) {
    return "";
  }
  if (typeof value === "object") {
    return JSON.stringify(value);
  }
  return String(value);
}

function VariableEditorRow({
  variable,
  record,
  baseline,
  history,
  historyBaseline,
  onChange,
  onOpenSettings,
  onCopy,
  onDelete,
  deleting = false,
}: {
  variable: VariableDto;
  record?: DataRecord;
  baseline?: DataRecord;
  history?: VariableHistoryState;
  historyBaseline?: VariableHistoryState;
  onChange: (next: DataRecord) => void;
  onOpenSettings?: () => void;
  onCopy?: () => void;
  onDelete?: () => void;
  deleting?: boolean;
  canManage?: boolean;
}) {
  const { t } = useTranslation(["inspector", "common"]);
  const [showJson, setShowJson] = useState(false);
  const [showRows, setShowRows] = useState(false);
  const safeRecord = record ?? ensureRecord(variable);
  const safeHistory = history ?? historyFromVariable(variable);
  const safeHistoryBaseline = historyBaseline ?? historyFromVariable(variable);
  const dirty = !recordsEqual(safeRecord, baseline ?? safeRecord);
  const historyDirty = !historyEqual(safeHistory, safeHistoryBaseline);
  const row = safeRecord.rows[0] ?? {};
  const disabled = !variable.writable;

  return (
    <article className={`property-card ${dirty || historyDirty ? "dirty" : ""}`}>
      <header className="property-card-header">
        <div>
          <code className="property-name">{variable.name}</code>
          <span className="property-badges">
            {variable.readable && <Tag>R</Tag>}
            {variable.writable && <Tag color="processing">W</Tag>}
            {(variable.readRoles?.length ?? 0) > 0 && (
              <Tag title={variable.readRoles?.join(", ")}>
                ACL-R
              </Tag>
            )}
            {(variable.writeRoles?.length ?? 0) > 0 && (
              <Tag title={variable.writeRoles?.join(", ")}>
                ACL-W
              </Tag>
            )}
            {safeHistory.historyEnabled && (
              <Tag color="success" title={formatHistoryRetention(safeHistory.historyRetentionDays)}>
                H
              </Tag>
            )}
          </span>
        </div>
        <div className="property-card-tools">
          {onOpenSettings && (
            <Button size="small" onClick={onOpenSettings}>
              {t("variables.settings")}
            </Button>
          )}
          {onCopy && (
            <Button size="small" onClick={onCopy}>
              {t("variables.copy")}
            </Button>
          )}
          {onDelete && (
            <Button
              size="small"
              danger
              loading={deleting}
              disabled={deleting}
              onClick={onDelete}
            >
              {t("common:action.delete")}
            </Button>
          )}
          {safeRecord.rows.length > 1 && (
            <Button
              size="small"
              type={showRows ? "primary" : "default"}
              onClick={() => setShowRows((open) => !open)}
            >
              {t("variables.rows", { count: safeRecord.rows.length })}
            </Button>
          )}
          <Button size="small" onClick={() => setShowJson((v) => !v)}>
            JSON
          </Button>
        </div>
      </header>

      {showRows && safeRecord.rows.length > 1 && (
        <div className="property-rows">
          <p className="hint">{t("variables.rowsHint")}</p>
          <div className="property-rows-panel">
            <table className="property-rows-table">
              <thead>
                <tr>
                  {safeRecord.schema.fields.map((field) => (
                    <th key={field.name} scope="col">{field.name}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {safeRecord.rows.map((dataRow, index) => (
                  <tr key={index}>
                    {safeRecord.schema.fields.map((field) => (
                      <td key={field.name}>{formatRowCell(dataRow[field.name])}</td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {showJson ? (
        <Input.TextArea
          className="json-editor compact"
          rows={6}
          disabled={disabled}
          value={JSON.stringify(safeRecord, null, 2)}
          onChange={(e) => {
            try {
              onChange(JSON.parse(e.target.value));
            } catch {
              // ignore parse errors while typing
            }
          }}
        />
      ) : (
        <div className="property-fields">
          {safeRecord.schema.fields.map((field) => (
            <VariableFieldEditor
              key={field.name}
              field={field}
              value={row[field.name]}
              disabled={disabled}
              onChange={(val) => onChange(setFieldValue(safeRecord, field.name, val))}
            />
          ))}
          {safeRecord.schema.fields.length === 0 && (
            <p className="hint">{t("objectEditor.emptyVariableSchema")}</p>
          )}
        </div>
      )}
    </article>
  );
}

export default function ObjectPropertiesEditor({
  path,
  onClose,
  onDeleted,
  canManage = false,
  canManageAcl = false,
  embedded = false,
  onSelectPath,
  onOpenEditor,
}: ObjectPropertiesEditorProps) {
  const { t } = useTranslation(["inspector", "common", "objectTree"]);
  const queryClient = useQueryClient();
  const [tab, setTab] = usePersistentTab<Tab>(
    `object-properties:${path}`,
    "general",
    OBJECT_EDITOR_TABS
  );
  const [revision, setRevision] = useState<number>(0);
  const [remoteRevision, setRemoteRevision] = useState<number | null>(null);
  const [conflictMessage, setConflictMessage] = useState<string | null>(null);
  const drafts = useContext(PropertyDraftContext);

  const authQuery = useQuery({
    queryKey: ["auth-me"],
    queryFn: fetchAuthMe,
  });

  const editorQuery = useInspectorObjectEditor(path);
  const variablesQuery = useVariablesQuery(path, 5000, Boolean(path));

  const historianTagsQuery = useQuery({
    queryKey: ["analytics-tags", path],
    queryFn: () => fetchAnalyticsTags(path),
    enabled: Boolean(path),
  });

  const objectAttachmentsQuery = useQuery({
    queryKey: ["blueprint-attachments", "object", path],
    queryFn: () => fetchBlueprintAttachments(path),
    enabled: Boolean(path),
  });

  const historianComputations = useMemo(
    () =>
      (historianTagsQuery.data?.tags ?? []).filter((tag) =>
        historianTagOwnedByObject(tag.path, path)
      ),
    [historianTagsQuery.data?.tags, path]
  );

  const [state, setState] = useState<EditorState | null>(null);
  const [baseline, setBaseline] = useState<EditorState | null>(null);
  const [showCreateVariable, setShowCreateVariable] = useState(false);
  const [copySource, setCopySource] = useState<VariableDto | null>(null);
  const [settingsVariable, setSettingsVariable] = useState<VariableDto | null>(null);
  const [descriptorDialog, setDescriptorDialog] = useState<
    { kind: "function" | "event"; initial?: FunctionDescriptor | EventDescriptor } | null
  >(null);
  const [copyFunction, setCopyFunction] = useState<FunctionDescriptor | null>(null);
  const [fireEventTarget, setFireEventTarget] = useState<EventDescriptor | null>(null);
  const [invokeFunctionTarget, setInvokeFunctionTarget] = useState<FunctionDescriptor | null>(null);
  const [historyVariable, setHistoryVariable] = useState<string | null>(null);
  const syncedEditorPathRef = useRef<string | null>(null);
  const stateRef = useRef(state);
  const baselineRef = useRef(baseline);
  stateRef.current = state;
  baselineRef.current = baseline;

  useEffect(() => {
    syncedEditorPathRef.current = null;
    setHistoryVariable(null);
  }, [path]);

  useEffect(() => {
    const data = resolveInspectorEditor(path, editorQuery.data);
    if (!data || syncedEditorPathRef.current === path) {
      return;
    }
    const draft = drafts?.get(path);
    const next = buildState(data);
    setState(draft?.state ?? next);
    setBaseline(draft?.baseline ?? next);
    setRevision(draft?.revision ?? data.object.revision ?? 0);
    setRemoteRevision(draft ? data.object.revision ?? null : null);
    setConflictMessage(null);
    syncedEditorPathRef.current = path;
  }, [editorQuery.data, path, drafts]);

  useEffect(() => {
    const remote = variablesQuery.data;
    if (!remote || syncedEditorPathRef.current !== path) {
      return;
    }
    const current = stateRef.current;
    const base = baselineRef.current;
    if (!current || !base) {
      return;
    }
    const merged = applyRemoteVariables(remote, current, base);
    if (!merged) {
      return;
    }
    setState(merged.state);
    setBaseline(merged.baseline);
  }, [variablesQuery.data, path]);

  const latestReload = useRef<symbol | null>(null);
  const discardAt = useRef<number | null>(null);
  const mountedPath = useRef<string | null>(null);
  useLayoutEffect(() => {
    mountedPath.current = path;
    return () => {
      mountedPath.current = null;
      latestReload.current = null;
      discardAt.current = null;
    };
  }, [path]);

  const editVersion = useRef(0);
  const editState: typeof setState = (change) => {
    editVersion.current++;
    setState(change);
  };

  const refreshEditor = useCallback((next: EditorState, rev: number, submitted?: Submission, discard = false) => {
    const pending = drafts?.get(path);
    const merged = pending && !discard ? carryEdits(pending.state, comparisonBase(pending, submitted), next) : next;
    if (!merged) {
      setRemoteRevision(rev);
      return;
    }
    if (drafts) drafts.refresh(path, { state: merged, baseline: next, revision: rev });
    else {
      setState(merged);
      setBaseline(next);
      setRevision(rev);
      setRemoteRevision(null);
      setConflictMessage(null);
    }
  }, [path, drafts]);

  useEffect(() => drafts?.onRefresh((target, value) => {
    if (target !== path) return;
    setState(value.state);
    setBaseline(value.baseline);
    setRevision(value.revision);
    setRemoteRevision(null);
    setConflictMessage(null);
    syncedEditorPathRef.current = path;
  }), [path, drafts]);

  const reloadFromEditor = useCallback(async (discard = false) => {
    if (mountedPath.current !== path) {
      // A dialog can finish after navigation. Refresh active observers or invalidate cached details.
      await queryClient.invalidateQueries({ queryKey: ["object-editor", path] });
      return;
    }
    // A replacement request inherits the user's decision, but never discards later edits.
    if (discard) discardAt.current = editVersion.current;
    const request = Symbol();
    latestReload.current = request;
    const { data, isError } = await editorQuery.refetch();
    if (request !== latestReload.current) return;
    const discardConfirmed = discardAt.current === editVersion.current;
    discardAt.current = null;
    latestReload.current = null;
    if (isError) return;
    const resolved = resolveInspectorEditor(path, data);
    if (!resolved) {
      return;
    }
    refreshEditor(buildState(resolved), resolved.object.revision ?? 0, undefined, discardConfirmed);
  }, [editorQuery, path, refreshEditor, queryClient]);

  const isDirty = useMemo(() => {
    if (!state || !baseline) return false;
    if (state.displayName !== baseline.displayName) return true;
    if (state.description !== baseline.description) return true;
    if (state.iconId !== baseline.iconId) return true;
    for (const name of Object.keys(state.variables)) {
      if (!recordsEqual(state.variables[name], baseline.variables[name])) {
        return true;
      }
      if (!historyEqual(state.variableHistory[name], baseline.variableHistory[name])) {
        return true;
      }
    }
    return false;
  }, [state, baseline]);

  useEffect(() => {
    const username = authQuery.data?.principal;
    if (!username) return;
    sendPresence(path, username, isDirty ? "edit" : "view");
    const timer = window.setInterval(() => {
      sendPresence(path, username, isDirty ? "edit" : "view");
    }, 15000);
    return () => window.clearInterval(timer);
  }, [authQuery.data?.principal, path, isDirty]);

  useEffect(() => {
    const handler = (event: Event) => {
      const message = (event as CustomEvent<ObjectWsMessage>).detail;
      if (message.path !== path || message.revision == null) return;
      if (message.revision > revision) {
        setRemoteRevision(message.revision);
      }
    };
    window.addEventListener(OBJECT_WS_EVENT, handler);
    return () => window.removeEventListener(OBJECT_WS_EVENT, handler);
  }, [path, revision]);

  useEffect(() => {
    if (!state || !baseline || syncedEditorPathRef.current !== path) return;
    drafts?.update(path, isDirty ? { state, baseline, revision } : undefined);
  }, [path, drafts, isDirty, state, baseline, revision]);

  const latestRevision = Math.max(remoteRevision ?? 0, editorQuery.data?.object.revision ?? 0);
  const staleRemote = latestRevision > revision && isDirty;

  const saveMutation = useMutation({
    mutationFn: async (force: boolean) => {
      if (!state || !baseline || !editorQuery.data) return;
      const writeOpts = { revision, force };
      await updateObject(path, {
        displayName: state.displayName,
        description: state.description,
        iconId: state.iconId ?? "",
      }, writeOpts);
      const variableWrites = [];
      for (const variable of editorQuery.data.variables) {
        const current = state.variables[variable.name];
        const base = baseline.variables[variable.name];
        if (variable.writable && current && base && !recordsEqual(current, base)) {
          variableWrites.push({ name: variable.name, value: current });
        }
      }
      const schedulePair = editorQuery.data.object.type === "SCHEDULE"
        ? splitScheduleActionPair(variableWrites)
        : { rest: variableWrites, pair: null };
      for (const write of schedulePair.rest) {
        await setVariable(path, write.name, write.value, writeOpts);
      }
      if (schedulePair.pair) {
        await replaceScheduleAction(
          path,
          schedulePair.pair.actionType,
          schedulePair.pair.actionJson,
          writeOpts,
        );
      }
      for (const variable of editorQuery.data.variables) {
        const currentHistory = state.variableHistory[variable.name];
        const baseHistory = baseline.variableHistory[variable.name];
        if (currentHistory && baseHistory && !historyEqual(currentHistory, baseHistory)) {
          await updateVariableHistory(path, variable.name, {
            historyEnabled: currentHistory.historyEnabled,
            historyRetentionDays: currentHistory.historyRetentionDays,
            telemetryPublishMode: telemetryModeToApi(currentHistory.telemetryPublishMode),
            historySampleMode: currentHistory.historySampleMode,
            includePreviousValueInEvent: currentHistory.includePreviousValueInEvent,
            storageMode: currentHistory.storageMode,
          }, writeOpts);
        }
      }
      return { state, baseline };
    },
    onSuccess: async (submitted) => {
      if (!submitted) return;
      latestReload.current = null;
      discardAt.current = null;
      setConflictMessage(null);
      await queryClient.invalidateQueries({ queryKey: ["objects"] });
      await queryClient.invalidateQueries({ queryKey: ["object-editor", path] });
      await queryClient.invalidateQueries({ queryKey: ["object-audit", path] });
      const fresh = await fetchObjectEditor(path);
      refreshEditor(buildState(fresh), fresh.object.revision ?? 0, submitted);
    },
    onError: (error: Error) => {
      if (error.message.startsWith("REVISION_CONFLICT:")) {
        setConflictMessage(t("objectEditor.conflictMessage"));
      }
    },
  });

  const deleteMutation = useMutation({
    mutationFn: () => deleteObject(path),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["objects"] });
      drafts?.removeSubtrees([path]);
      onDeleted();
      onClose?.();
    },
  });

  const deleteEventMutation = useMutation({
    mutationFn: (name: string) => deleteEvent(path, name),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["object-editor", path] });
      void reloadFromEditor();
    },
  });

  function withoutVariable(current: EditorState | null, name: string) {
    if (!current) return null;
    const variables = { ...current.variables };
    const variableHistory = { ...current.variableHistory };
    delete variables[name];
    delete variableHistory[name];
    return { ...current, variables, variableHistory };
  }

  const deleteVariableMutation = useMutation({
    mutationFn: (name: string) => deleteVariable(path, name),
    onSuccess: async (_, name) => {
      latestReload.current = null;
      setSettingsVariable(null);
      setState(current => withoutVariable(current, name));
      setBaseline(current => withoutVariable(current, name));
      await queryClient.invalidateQueries({ queryKey: ["variables", path] });
      await queryClient.invalidateQueries({ queryKey: ["object-editor", path] });
      await reloadFromEditor();
    },
  });

  const requestReload = () => {
    if (saveMutation.isPending) return;
    if (!isDirty || window.confirm(t("shell:admin.discardDrafts"))) {
      saveMutation.reset();
      void reloadFromEditor(true);
    }
  };

  const revert = useCallback(() => {
    if (baseline) {
      setState({
        displayName: baseline.displayName,
        description: baseline.description,
        iconId: baseline.iconId,
        variables: Object.fromEntries(
          Object.entries(baseline.variables).map(([k, v]) => [k, cloneRecord(v)])
        ),
        variableHistory: Object.fromEntries(
          Object.entries(baseline.variableHistory).map(([k, v]) => [k, { ...v }])
        ),
      });
    }
  }, [baseline]);

  const editorData = resolveInspectorEditor(path, editorQuery.data);
  const ctxPreview = editorData?.object;
  const isDevicePreview = ctxPreview?.type === "DEVICE";
  const hasHaystackMetadata = Boolean(
    editorQuery.data?.variables?.some((variable) => variable.name === "haystackTags")
  );
  const hasBrickMetadata = Boolean(
    editorQuery.data?.variables?.some((variable) => variable.name === "brickClass")
  );
  const hasInstanceOrSingletonAttachment = useMemo(() => {
    const applied = editorQuery.data?.object?.appliedBlueprints ?? [];
    if (applied.some((bp) => bp.type === "INSTANCE" || bp.type === "SINGLETON")) {
      return true;
    }
    return (objectAttachmentsQuery.data ?? []).some(
      (row) => row.blueprintType === "INSTANCE" || row.blueprintType === "SINGLETON",
    );
  }, [editorQuery.data?.object?.appliedBlueprints, objectAttachmentsQuery.data]);

  const tabs = useMemo(
    (): Tab[] =>
      visibleObjectEditorTabs({
        path,
        canManage,
        canManageAcl,
        objectType: ctxPreview?.type,
        hasHaystackMetadata,
        hasBrickMetadata,
        hasInstanceOrSingletonAttachment,
      }),
    [
      canManage,
      canManageAcl,
      ctxPreview?.type,
      hasBrickMetadata,
      hasHaystackMetadata,
      hasInstanceOrSingletonAttachment,
      path,
    ]
  );

  useEffect(() => {
    try {
      const storageKey = `ispf:ui:active-tab:object-properties:${path}`;
      if (sessionStorage.getItem(storageKey) === "bindings") {
        sessionStorage.setItem(storageKey, "computations");
        setTab("computations");
      }
      if (sessionStorage.getItem(storageKey) === "expressions") {
        sessionStorage.setItem(storageKey, "computations");
        setTab("computations");
      }
    } catch {
      // ignore
    }
  }, [path, setTab]);

  useEffect(() => {
    if (editorData && !tabs.includes(tab)) {
      setTab("general");
    }
  }, [editorData, setTab, tab, tabs]);

  const propertiesFocus = useMemo((): AdminClientFocus => {
    const objectType = ctxPreview?.type ?? editorQuery.data?.object?.type;
    return {
      surface: "properties",
      objectPath: path,
      objectType,
      priority: 40,
      detail: {
        inspectorTab: tab,
        availableTabs: tabs,
        displayName: editorQuery.data?.object?.displayName ?? ctxPreview?.displayName,
        variableNames: filterUserVariableNames(
          (editorQuery.data?.variables ?? []).map((variable) => variable.name)
        ).slice(0, 40),
        eventNames: (editorQuery.data?.events ?? []).map((event) => event.name).slice(0, 30),
        functionNames: (editorQuery.data?.functions ?? []).map((fn) => fn.name).slice(0, 30),
      },
    };
  }, [ctxPreview, editorQuery.data, path, tab, tabs]);
  usePublishAdminFocus(`object-properties:${path}`, propertiesFocus, Boolean(path));

  const hasDraft = Boolean(drafts?.get(path));
  const missing = editorQuery.error instanceof HttpResponseError && editorQuery.error.status === 404;
  useEffect(() => {
    // A partial tree, network error or denied read does not prove that the path is missing.
    if (missing && !editorData && path !== "root" && !hasDraft) onSelectPath?.("root");
  }, [missing, editorData, path, hasDraft, onSelectPath]);

  if (editorQuery.error && !editorData) {
    return <div className="editor-loading error">{t("objectEditor.loadError")}
      {drafts?.get(path) && <Button onClick={() => {
        if (!window.confirm(t("shell:admin.discardDrafts"))) return;
        drafts.update(path);
        setState(null);
        setBaseline(null);
        syncedEditorPathRef.current = null;
      }}>{t("common:action.revert")}</Button>}
    </div>;
  }

  if (!editorData && inspectorQueryLoading(editorQuery)) {
    return <div className="editor-loading">{t("objectEditor.loading")}</div>;
  }

  if (!editorData || !state || !baseline) {
    return <div className="editor-loading">{t("objectEditor.loading")}</div>;
  }

  const ctx = editorData.object;
  const ownership = editorData.ownership;
  const canDeleteVariable = (name: string) =>
    isDeletableUserVariable(name) && !isBlueprintOwned(ownership, "variables", name);
  const appliedBlueprints = ctx.appliedBlueprints ?? [];
  const attachmentsByBlueprintId = new Map(
    (objectAttachmentsQuery.data ?? []).map((row) => [
      row.blueprintId,
      { attachedAt: row.attachedAt, warnings: row.warnings },
    ])
  );
  const isRoot = path === "root";
  const isPlatformRoot = path === "root.platform";
  const isDevice = ctx.type === "DEVICE";
  const isApplication = ctx.type === "APPLICATION";
  const applicationAppId = isApplication ? resolveApplicationAppId(path, ctx.description) : null;
  const canDelete = canDeleteObjectPath(path, ctx.type);
  const showOpenEditorButton =
    Boolean(onOpenEditor)
    && isSpecializedEditorObject(path, ctx.type, ctx.templateId);
  const headerDescription =
    localizedSystemObjectDescription(t, path, ctx.description)
    || t("objectEditor.defaultDescription");

  const tabLabel = (tabId: Tab) => {
    switch (tabId) {
      case "general":
        return t("tab.general");
      case "federation":
        return t("tab.federation");
      case "driver":
        return t("tab.driver");
      case "haystack":
        return t("tab.haystack");
      case "brick":
        return t("tab.brick");
      case "deploy":
        return t("tab.deploy");
      case "export":
        return t("tab.export");
      case "access":
        return t("tab.access");
      case "variables":
        return t("tab.variables");
      case "computations":
        return t("tab.computations");
      case "events":
        return t("tab.events");
      case "functions":
        return t("tab.functions");
      case "history":
        return t("common:section.changeHistory");
      case "simulation":
        return t("tab.simulation");
    }
  };

  return (
    <div className={`properties-editor inspector${embedded ? " properties-editor-embedded" : ""}`}>
      <div className="properties-editor-scroll" inert={saveMutation.isPending} aria-busy={saveMutation.isPending}>
      <header className="inspector-header">
        <div className="inspector-title-row">
          <ObjectTreeIcon
            path={ctx.path}
            type={ctx.type}
            iconId={state.iconId}
            federated={ctx.federated}
            size={22}
          />
          <div>
            <h2>
              {ctx.displayName}
              {ctx.federated && (
                <span className="inline-badge federated-inline-badge">{t("common:badge.federated")}</span>
              )}
            </h2>
            {onSelectPath ? (
              <PathBreadcrumb
                path={ctx.path}
                onSelectPath={onSelectPath}
                className="path-code object-path-crumbs"
              />
            ) : (
              <code className="path-code">{ctx.path}</code>
            )}
            {!embedded && headerDescription && (
              <p className="hint">{headerDescription}</p>
            )}
            {(isDevicePreview || ctx.type === "DEVICE") && (
              <ResolvedTimeZoneBadge objectPath={path} />
            )}
          </div>
        </div>
        {isDirty && <span role="status" className="dirty-pill">{t("common:dirty.changed")}</span>}
      </header>

      <EditLeaseBanner
        path={path}
        canManage={canManage}
        username={authQuery.data?.principal}
        isEditing={isDirty}
      />

      {saveMutation.isSuccess && !isDirty && <Alert type="success" title={t("common:changes.saved")} showIcon />}
      {staleRemote && (
        <Alert
          type="warning"
          showIcon
          title={t("objectEditor.staleRemote", { revision: latestRevision })}
          action={
            <>
          <Button size="small" onClick={requestReload}>
            {t("common:action.reload")}
          </Button>
          {canManage && (
            <Button
              size="small"
              onClick={() => {
                if (window.confirm(t("shell:admin.confirmOverwrite"))) saveMutation.mutate(true);
              }}
            >
              {t("common:action.overwrite")}
            </Button>
          )}
            </>
          }
        />
      )}
      {conflictMessage && <Alert type="error" title={conflictMessage} showIcon />}
      {saveMutation.error && !conflictMessage && (
        <Alert type="error" title={(saveMutation.error as Error).message} showIcon />
      )}

      <div className="properties-editor-sticky-chrome" role="presentation">
        <div className="properties-editor-toolbar">
          <div className={`toolbar-actions${embedded ? " toolbar-actions-full" : ""}`}>
            {showOpenEditorButton && (
              <Button type="primary" onClick={onOpenEditor}>
                {t("common:action.editor")}
              </Button>
            )}
            <Button
              aria-label={t("common:action.refresh")}
              disabled={saveMutation.isPending}
              onClick={requestReload}
            >
              {t("common:action.refresh")}
            </Button>
            <Button
              disabled={!isDirty}
              aria-label={t("common:action.revert")}
              onClick={() => {
                if (window.confirm(t("shell:admin.discardDrafts"))) {
                  saveMutation.reset();
                  setConflictMessage(null);
                  if (staleRemote) void reloadFromEditor(true);
                  else revert();
                }
              }}
            >
              {t("common:action.revert")}
            </Button>
            <Button
              type="primary"
              loading={saveMutation.isPending}
              disabled={!isDirty || staleRemote}
              aria-label={t("common:action.save")}
              onClick={() => saveMutation.mutate(false)}
            >
              {t("common:action.save")}
            </Button>
            {canDelete && (
              <Button
                danger
                aria-label={t("common:action.delete")}
                onClick={() => {
                  if (confirm(t("common:action.confirmDeleteNamed", { name: ctx.displayName }))) {
                    deleteMutation.mutate();
                  }
                }}
              >
                {t("common:action.delete")}
              </Button>
            )}
          </div>
        </div>
        <div className="properties-editor-tab-strip">
          <div className="tabs-scroll">
            <nav className="tabs">
              {tabs.map((tabId) => (
                <button
                  key={tabId}
                  type="button"
                  className={tab === tabId ? "active" : undefined}
                  aria-current={tab === tabId ? "page" : undefined}
                  onClick={() => setTab(tabId)}
                >
                  {tabLabel(tabId)}
                </button>
              ))}
            </nav>
          </div>
        </div>
      </div>

      {tab === "general" && (
        <section className="panel">
          <div className="form-section">
            <div className="form-section-title">{t("tab.general")}</div>
            <div className="antd-control-grid">
              {isPlatformRoot && canManage && (
                <div className="full">
                  <PackageImportPanel />
                </div>
              )}
              <label>
                {t("common:field.displayName")}
                <Input
                  value={state.displayName}
                  onChange={(e) => editState((s) => s && { ...s, displayName: e.target.value })}
                />
              </label>
              <label className="full">
                {t("common:field.description")}
                <Input.TextArea
                  rows={3}
                  value={state.description}
                  onChange={(e) => editState((s) => s && { ...s, description: e.target.value })}
                />
              </label>
              <label className="full">
                {t("common:field.iconInTree")}
                <IconPicker
                  path={ctx.path}
                  type={ctx.type}
                  value={state.iconId}
                  disabled={isRoot}
                  onChange={(iconId) => editState((s) => s && { ...s, iconId })}
                />
              </label>
            </div>
          </div>

          <div className="form-section">
            <div className="form-section-title">
              {t("common:section.info")}
              <span className="hint">{t("common:hint.adminOnly")}</span>
            </div>
            <div className="antd-control-grid">
              <label>
                {t("common:table.type")}
                <Input value={ctx.type} readOnly className="readonly" />
              </label>
              <label>
                {t("common:field.path")}
                <Input value={ctx.path} readOnly className="readonly" />
              </label>
              <label>
                {t("common:field.primaryBlueprint")}
                <Input
                  value={
                    ctx.appliedBlueprints?.find((m) => m.primary)?.name ?? ctx.templateId ?? "—"
                  }
                  readOnly
                  className="readonly"
                />
              </label>
              {appliedBlueprints.length > 0 && (
                <div className="full">
                  <span className="field-label">{t("common:field.appliedBlueprints")}</span>
                  <ul className="applied-models-list">
                    {appliedBlueprints.map((model) => {
                      const attachment = attachmentsByBlueprintId.get(model.id);
                      return (
                        <li key={model.id}>
                          <code>{model.name}</code> ({model.type}
                          {model.primary ? ", primary" : ""})
                          {attachment?.attachedAt && (
                            <span className="hint">
                              {" "}
                              · {t("common:field.attachedAt", { at: attachment.attachedAt })}
                            </span>
                          )}
                          {(attachment?.warnings ?? []).length > 0 && (
                            <ul className="hint">
                              {(attachment?.warnings ?? []).map((warning) => (
                                <li key={`${warning.kind}-${warning.name}`}>
                                  {warning.kind}: <code>{warning.name}</code>
                                </li>
                              ))}
                            </ul>
                          )}
                        </li>
                      );
                    })}
                  </ul>
                </div>
              )}
              <label>
                Revision
                <Input value={String(revision)} readOnly className="readonly" />
              </label>
            </div>
          </div>
        </section>
      )}

      {tab === "federation" && (
        <section className="panel">
          <ObjectFederationBindSection path={path} canManage={canManage} object={ctx} />
        </section>
      )}

      {tab === "driver" && isDevice && (
        <section className="panel">
          <DeviceDriverPanel devicePath={path} canManage={canManage} />
        </section>
      )}

      {tab === "haystack" && isDevice && (
        <section className="panel">
          <HaystackMetadataPanel devicePath={path} canManage={canManage} />
        </section>
      )}

      {tab === "brick" && isDevice && (
        <section className="panel">
          <BrickMetadataPanel devicePath={path} canManage={canManage} />
        </section>
      )}

      {tab === "deploy" && isApplication && (
        <section className="panel">
          {applicationAppId ? (
            <ApplicationDeployPanel appId={applicationAppId} canManage={canManage} />
          ) : (
            <p className="hint">{t("deploy.appIdMissing")}</p>
          )}
        </section>
      )}

      {tab === "export" && canManage && path.startsWith("root.platform") && (
        <section className="panel">
          <TreeSubtreeExportPanel rootPath={path} canManage={canManage} />
        </section>
      )}

      {tab === "access" && (
        <section className="panel">
          <ObjectAclPanel objectPath={path} canManage={canManageAcl} />
        </section>
      )}

      {tab === "computations" && (
        <section className="panel">
          <ObjectComputationsPanel
            path={path}
            canManage={canManage}
            eventNames={editorData.events.map((event) => event.name)}
            variableNames={filterUserVariableNames(editorData.variables.map((variable) => variable.name))}
            variables={editorData.variables}
            functionNames={editorData.functions.map((fn) => fn.name)}
            objectType={ctx.type}
            historianComputations={historianComputations}
            bindingAuditEnabled={editorData.object.bindingAuditEnabled ?? false}
            federated={Boolean(ctx.federated)}
            revision={revision}
            onBindingAuditChange={async (enabled) => {
              await updateObject(path, { bindingAuditEnabled: enabled }, { revision });
              const fresh = await fetchObjectEditor(path);
              setRevision(fresh.object.revision ?? revision);
              await reloadFromEditor();
              await queryClient.invalidateQueries({ queryKey: ["binding-audit-status", path] });
            }}
          />
        </section>
      )}

      {tab === "variables" && (
        <section className="panel property-list">
          {ctx.federated && (
            <p className="hint">{t("variables.federatedHint")}</p>
          )}
          {canManage && !ctx.federated && (
            <div className="panel-toolbar">
              <Button type="primary" size="small" onClick={() => setShowCreateVariable(true)}>
                {t("variables.add")}
              </Button>
            </div>
          )}
          {editorData.variables.length === 0 && (
            <p className="hint">{t("variables.empty")}</p>
          )}
          {editorData.variables
            .filter((variable) => !isHiddenObjectVariable(variable.name))
            .map((variable) => (
              <div key={variable.name}>
                <VariableEditorRow
                  variable={variable}
                  record={state.variables[variable.name]}
                  baseline={baseline.variables[variable.name]}
                  history={state.variableHistory[variable.name]}
                  historyBaseline={baseline.variableHistory[variable.name]}
                  canManage={canManage && !ctx.federated}
                  onOpenSettings={
                    canManage && !ctx.federated
                      ? () => setSettingsVariable(variable)
                      : undefined
                  }
                  onCopy={
                    canManage && !ctx.federated
                      ? () => setCopySource(variable)
                      : undefined
                  }
                  onDelete={
                    canManage && !ctx.federated && canDeleteVariable(variable.name)
                      ? () => {
                          if (confirm(t("common:action.confirmDeleteVariable", { name: variable.name }))) {
                            deleteVariableMutation.mutate(variable.name);
                          }
                        }
                      : undefined
                  }
                  deleting={
                    deleteVariableMutation.isPending &&
                    deleteVariableMutation.variables === variable.name
                  }
                  onChange={(next) =>
                    editState((s) =>
                      s ? { ...s, variables: { ...s.variables, [variable.name]: next } } : s
                    )
                  }
                />
                {variable.historyEnabled && (
                  <div className="property-card-tools property-history-chart-row">
                    <Button
                      size="small"
                      type={historyVariable === variable.name ? "primary" : "default"}
                      onClick={() =>
                        setHistoryVariable((current) =>
                          current === variable.name ? null : variable.name
                        )
                      }
                    >
                      {t("variables.chart")}
                    </Button>
                  </div>
                )}
                {historyVariable === variable.name && variable.historyEnabled && (
                  <div className="binding-panel">
                    <VariableHistoryPanel
                      signals={comparisonSignals(editorData.variables)}
                      objectPath={path}
                      variableName={variable.name}
                      fields={historizableFieldsFromVariable(variable)}
                    />
                  </div>
                )}
              </div>
            ))}
        </section>
      )}

      {tab === "events" && (
        <section className="panel">
          {canManage && !ctx.federated && (
            <div className="panel-toolbar">
              <Button type="primary" size="small" onClick={() => setDescriptorDialog({ kind: "event" })}>
                {t("events.add")}
              </Button>
            </div>
          )}
          {editorData.events.length === 0 ? (
            <div className="empty-state">
              <p className="empty-state-title">{t("events.empty")}</p>
              <p className="empty-state-hint op-muted">{t("events.emptyHint")}</p>
              {canManage && !ctx.federated && (
                <div className="empty-state-actions">
                  <Button type="primary" onClick={() => setDescriptorDialog({ kind: "event" })}>
                    {t("events.add")}
                  </Button>
                </div>
              )}
            </div>
          ) : (
            <ul className="event-list editable-list">
              {editorData.events.map((ev) => (
                <li key={ev.name}>
                  <code>{ev.name}</code>
                  <span className="model-var-desc">{ev.description || ev.level}</span>
                  <span className="list-actions">
                    <Button type="primary" size="small" onClick={() => setFireEventTarget(ev)}>
                      {t("events.publish")}
                    </Button>
                    {canManage && !ctx.federated && (
                      <>
                        <Button size="small" onClick={() => setDescriptorDialog({ kind: "event", initial: ev })}>
                          {t("common:action.edit")}
                        </Button>
                        {!isBlueprintOwned(ownership, "events", ev.name) && (
                          <Button
                            size="small"
                            danger
                            disabled={deleteEventMutation.isPending}
                            onClick={() => {
                              if (confirm(t("common:action.confirmDeleteEvent", { name: ev.name }))) {
                                deleteEventMutation.mutate(ev.name);
                              }
                            }}
                          >
                            {t("common:action.delete")}
                          </Button>
                        )}
                      </>
                    )}
                  </span>
                </li>
              ))}
            </ul>
          )}
          {canManage && !ctx.federated && (
            <label className="binding-audit-toggle panel-toolbar">
              <Switch
                checked={editorData.object.eventJournalEnabled ?? false}
                onChange={async (enabled) => {
                  await updateObject(path, { eventJournalEnabled: enabled }, { revision });
                  const fresh = await fetchObjectEditor(path);
                  setRevision(fresh.object.revision ?? revision);
                  await reloadFromEditor();
                  await queryClient.invalidateQueries({ queryKey: ["event-journal-status", path] });
                }}
              />
              <span>{t("events.auditEnabled")}</span>
            </label>
          )}
          <Suspense fallback={<p className="hint">{t("common:action.loading")}</p>}>
            <EventJournalPanel
              objectPath={path}
              knownEventNames={editorData.events.map((event) => event.name)}
              compact
              scrollMaxHeight={360}
            />
          </Suspense>
        </section>
      )}

      {tab === "functions" && (
        <section className="panel">
          {canManage && !ctx.federated && (
            <div className="panel-toolbar">
              <Button type="primary" size="small" onClick={() => setDescriptorDialog({ kind: "function" })}>
                {t("functions.add")}
              </Button>
            </div>
          )}
          {editorData.functions.length === 0 ? (
            <p className="hint">{t("functions.empty")}</p>
          ) : (
            <ul className="event-list editable-list">
              {editorData.functions.map((fn) => (
                <li key={fn.name}>
                  <code>{fn.name}</code>
                  {fn.description && <span className="model-var-desc">{fn.description}</span>}
                  {fn.sourceType === "java" ? (
                    <span className="inline-badge">{t("descriptor.sourceTypeJava")}</span>
                  ) : fn.sourceType === "script" ? (
                    <span className="inline-badge">{t("descriptor.sourceTypeScript")}</span>
                  ) : fn.sourceBody ? (
                    <span className="inline-badge">{t("descriptor.sourceTypeScript")}</span>
                  ) : (
                    <span className="inline-badge muted">{t("descriptor.sourceTypeHandler")}</span>
                  )}
                  <span className="list-actions">
                    <Button type="primary" size="small" onClick={() => setInvokeFunctionTarget(fn)}>
                      {t("functions.invoke")}
                    </Button>
                    {canManage && !ctx.federated && (
                      <>
                        <Button size="small" onClick={() => setDescriptorDialog({ kind: "function", initial: fn })}>
                          {t("common:action.edit")}
                        </Button>
                        <Button size="small" onClick={() => setCopyFunction(fn)}>
                          {t("functions.copy")}
                        </Button>
                        {!isBlueprintOwned(ownership, "functions", fn.name) && (
                          <Button
                            size="small"
                            danger
                            onClick={() => {
                              if (confirm(t("common:action.confirmDeleteFunction", { name: fn.name }))) {
                                deleteFunction(path, fn.name).then(() => reloadFromEditor());
                              }
                            }}
                          >
                            {t("common:action.delete")}
                          </Button>
                        )}
                      </>
                    )}
                  </span>
                </li>
              ))}
            </ul>
          )}
          {canManage && !ctx.federated && (
            <label className="binding-audit-toggle panel-toolbar">
              <Switch
                checked={editorData.object.functionAuditEnabled ?? false}
                onChange={async (enabled) => {
                  await updateObject(path, { functionAuditEnabled: enabled }, { revision });
                  const fresh = await fetchObjectEditor(path);
                  setRevision(fresh.object.revision ?? revision);
                  await reloadFromEditor();
                  await queryClient.invalidateQueries({ queryKey: ["function-audit-status", path] });
                }}
              />
              <span>{t("functions.auditEnabled")}</span>
            </label>
          )}
          <FunctionInvokeJournalPanel objectPath={path} compact scrollMaxHeight={360} />
        </section>
      )}

      {tab === "history" && (
        <ObjectChangeHistoryPanel objectPath={path} compact scrollMaxHeight={420} />
      )}

      {tab === "simulation" && (
        <ObjectSimulationPanel
          path={path}
          objectType={ctx.type}
          templateId={ctx.templateId}
          onOpenEditor={onOpenEditor}
        />
      )}
      </div>

      {copySource && (
        <CopyVariableDialog
          objectPath={path}
          variable={copySource}
          onClose={() => setCopySource(null)}
          onSaved={async () => {
            setCopySource(null);
            await queryClient.invalidateQueries({ queryKey: ["object-editor", path] });
            await queryClient.invalidateQueries({ queryKey: ["variables", path] });
            await reloadFromEditor();
          }}
        />
      )}

      {showCreateVariable && (
        <CreateVariableDialog
          objectPath={path}
          onClose={() => setShowCreateVariable(false)}
          onSaved={async () => {
            await queryClient.invalidateQueries({ queryKey: ["object-editor", path] });
            await queryClient.invalidateQueries({ queryKey: ["variables", path] });
            await reloadFromEditor();
            setShowCreateVariable(false);
          }}
        />
      )}

      {settingsVariable && (
        <EditVariableDialog
          objectPath={path}
          variable={settingsVariable}
          canManageHistory={canManage}
          canEditDefinition={canManage && !ctx.federated}
          onClose={() => setSettingsVariable(null)}
          onSaved={async () => {
            await queryClient.invalidateQueries({ queryKey: ["object-editor", path] });
            await queryClient.invalidateQueries({ queryKey: ["variables", path] });
            await reloadFromEditor();
            setSettingsVariable(null);
          }}
          onDeleted={
            canManage && !ctx.federated && canDeleteVariable(settingsVariable.name)
              ? async () => {
                  setSettingsVariable(null);
                  await queryClient.invalidateQueries({ queryKey: ["variables", path] });
                  await queryClient.invalidateQueries({ queryKey: ["object-editor", path] });
                  await reloadFromEditor();
                }
              : undefined
          }
        />
      )}

      {copyFunction && (
        <CopyFunctionDialog
          objectPath={path}
          source={copyFunction}
          existingNames={editorData.functions.map((fn) => fn.name)}
          onClose={() => setCopyFunction(null)}
          onCopied={async () => {
            await queryClient.invalidateQueries({ queryKey: ["object-editor", path] });
            await reloadFromEditor();
            setCopyFunction(null);
          }}
        />
      )}

      {descriptorDialog && (
        <EditDescriptorDialog
          objectPath={path}
          kind={descriptorDialog.kind}
          initial={descriptorDialog.initial}
          variableNames={filterUserVariableNames(editorData.variables.map((variable) => variable.name))}
          functionNames={editorData.functions.map((fn) => fn.name)}
          variables={editorData.variables}
          onClose={() => setDescriptorDialog(null)}
          onSaved={async () => {
            await queryClient.invalidateQueries({ queryKey: ["object-editor", path] });
            await reloadFromEditor();
            setDescriptorDialog(null);
          }}
        />
      )}

      {fireEventTarget && (
        <FireEventDialog
          objectPath={path}
          event={fireEventTarget}
          onClose={() => setFireEventTarget(null)}
          onFired={() => {
            queryClient.invalidateQueries({ queryKey: ["events"] });
          }}
        />
      )}

      {invokeFunctionTarget && (
        <InvokeFunctionDialog
          objectPath={path}
          fn={invokeFunctionTarget}
          federated={ctx.federated}
          federationPeerId={ctx.federationPeerId}
          federationRemotePath={ctx.federationRemotePath}
          onClose={() => setInvokeFunctionTarget(null)}
          onInvoked={() => {
            void reloadFromEditor();
            queryClient.invalidateQueries({ queryKey: ["function-invocations"] });
          }}
        />
      )}
    </div>
  );
}
