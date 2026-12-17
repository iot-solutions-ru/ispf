import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Button, Input, Select, Space } from "antd";
import {
  fetchObjects,
  fetchDashboard,
  saveDashboardLayout,
  saveDashboardTitle,
  saveDashboardRefreshInterval,
} from "../../api";
import {
  applyDashboardLayoutTemplate,
  fetchDashboardLayoutTemplates,
} from "../../api/dashboardsCore";
import { layoutToJson, newWidget, resolveDashboardLayout } from "../../types/dashboard";
import type {
  DashboardLayout,
  DashboardLayoutPreset,
  DashboardView,
  DashboardWidget,
  WidgetType,
} from "../../types/dashboard";
import WidgetPalette from "./WidgetPalette";
import { WIDGET_SAMPLE_PATHS } from "./widgetSamples";
import { DashboardProvider } from "./DashboardContext";
import { mergeSession } from "./useDashboardContext";
import type { DashboardSession, OpenDashboardOptions } from "./useDashboardContext";
import DashboardGrid from "./DashboardGrid";
import DashboardModal from "./DashboardModal";
import { DashboardEditorProvider } from "./DashboardEditorContext";
import type { ContainerActiveSlots } from "./useDashboardEditor";
import {
  defaultSlotForContainer,
  getSlotChildrenFromContainer,
  isNestedContainerType,
  findWidgetInLayout,
  getChildrenAtSlot,
  removeWidgetFromLayout,
  reparentWidgetToSlot,
  resolveAddTargetSlot,
  setChildrenAtSlot,
  updateWidgetInLayout,
  defaultChildPosition,
} from "./widgetLayoutTree";
import DashboardSettingsPanel from "./DashboardSettingsPanel";
import DashboardRulesPanel from "./DashboardRulesPanel";
import WidgetEditorPanel from "./WidgetEditorPanel";
import HaystackBindDialog from "./HaystackBindDialog";
import { nextWidgetZIndex } from "./widgetLayerUtils";
import { useDashboardContextSync } from "../../hooks/useDashboardContextSync";
import { useMobileLayout } from "../../hooks/useMobileLayout";
import { getStoredSession } from "../../auth/session";
import {
  cacheDashboardView,
  readCachedDashboardView,
} from "../../utils/operator/operatorOfflineCache";
import { applyLayoutPreset, isVideoWallPreset } from "./dashboardLayoutPresets";
import { widgetDataBinding } from "./widgetEditorBinding";
import { usePublishAdminFocus } from "../../hooks/usePublishAdminFocus";
import { useMimicHistory } from "../../hooks/useMimicHistory";
import type { AdminClientFocus } from "../../context/useAdminFocus";
import PathBreadcrumb from "../ui/PathBreadcrumb";

interface DashboardBuilderProps {
  path: string;
  onClose?: () => void;
  onOpenProperties?: () => void;
  operatorMode?: boolean;
  embeddedModal?: boolean;
  onSelectObjectPath?: (path: string) => void;
  onNavigateDashboard?: (path: string, options?: OpenDashboardOptions) => void;
  onOpenDashboardModal?: (path: string, title?: string, options?: OpenDashboardOptions) => void;
  session?: DashboardSession;
  selection?: Record<string, string>;
  params?: Record<string, unknown>;
  onSessionChange?: (next: DashboardSession) => void;
  onSelectionChange?: (next: Record<string, string>) => void;
  onParamsChange?: (next: Record<string, unknown>) => void;
  onLayoutPresetChange?: (preset: DashboardLayoutPreset | undefined) => void;
  subDashboardDepth?: number;
}

interface ModalState {
  path: string;
  title: string;
  session: DashboardSession;
}

function isKeyboardEditableTarget(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false;
  return Boolean(
    target.closest(
      "input, textarea, select, option, [contenteditable=''], [contenteditable='true']"
    )
  );
}

type EditorSidePanel = "widget" | "settings" | "rules";

export default function DashboardBuilder({
  path,
  onClose,
  onOpenProperties,
  operatorMode = false,
  embeddedModal = false,
  onSelectObjectPath,
  onNavigateDashboard,
  onOpenDashboardModal,
  session,
  selection,
  params,
  onSessionChange,
  onSelectionChange,
  onParamsChange,
  onLayoutPresetChange,
  subDashboardDepth = 0,
}: DashboardBuilderProps) {
  const { t } = useTranslation(["dashboard", "common"]);
  const queryClient = useQueryClient();
  const [mode, setMode] = useState<"view" | "edit">("view");
  const [showGrid, setShowGrid] = useState(true);
  const [previewWidth, setPreviewWidth] = useState(0);
  const {
    present: draftLayout,
    setPresent: setDraftPresent,
    reset: resetDraftLayout,
    undo: undoLayout,
    redo: redoLayout,
    canUndo: canUndoLayout,
    canRedo: canRedoLayout,
  } = useMimicHistory<DashboardLayout | null>(null);
  const commitLayout = useCallback((next: DashboardLayout) => {
    setDraftPresent(next);
  }, [setDraftPresent]);
  const [draftTitle, setDraftTitle] = useState<string | null>(null);
  const [draftRefreshMs, setDraftRefreshMs] = useState<number | null>(null);
  const [selectedWidgetId, setSelectedWidgetId] = useState<string | null>(null);
  const [draggingWidgetId, setDraggingWidgetId] = useState<string | null>(null);
  const [dropTargetSlotKey, setDropTargetSlotKey] = useState<string | null>(null);
  const [activeSlots, setActiveSlots] = useState<ContainerActiveSlots>({
    tabId: {},
    slideIndex: {},
    stepId: {},
  });
  const [editorSidePanel, setEditorSidePanel] = useState<EditorSidePanel>("widget");
  const [showJson, setShowJson] = useState(false);
  const [showHaystackBind, setShowHaystackBind] = useState(false);
  const [mobilePaletteOpen, setMobilePaletteOpen] = useState(false);
  const isMobileLayout = useMobileLayout();
  const [modalDashboard, setModalDashboard] = useState<ModalState | null>(null);
  const layoutRef = useRef<DashboardLayout>(resolveDashboardLayout(undefined));
  const selectedWidgetIdRef = useRef<string | null>(null);
  selectedWidgetIdRef.current = selectedWidgetId;

  const currentSession = useMemo<DashboardSession>(
    () =>
      session ?? {
        selection: selection ?? {},
        params: params ?? {},
        widgets: {},
      },
    [session, selection, params]
  );

  useDashboardContextSync({
    path,
    enabled: operatorMode && Boolean(onSessionChange),
    session: currentSession,
    onSessionChange: onSessionChange ?? (() => {}),
    updatedBy: getStoredSession()?.username,
  });

  useEffect(() => {
    if (!isMobileLayout || mode !== "edit") {
      setMobilePaletteOpen(false);
    }
  }, [isMobileLayout, mode]);

  const applySession = (patch?: OpenDashboardOptions): DashboardSession => {
    const next = mergeSession(currentSession, patch);
    if (onSessionChange) {
      onSessionChange(next);
    } else {
      if (patch?.selection) {
        onSelectionChange?.(next.selection);
      }
      if (patch?.params) {
        onParamsChange?.(next.params);
      }
    }
    return next;
  };

  const handleNavigateDashboard = (targetPath: string, options?: OpenDashboardOptions) => {
    // Apply selection on the *target* dashboard via onNavigateDashboard options —
    // do not merge into the source session (that used to stick the previous device).
    if (!embeddedModal) {
      setModalDashboard(null);
    }
    onNavigateDashboard?.(targetPath, options);
  };

  const handleOpenDashboardModal = (
    targetPath: string,
    title?: string,
    options?: OpenDashboardOptions
  ) => {
    const nextSession = applySession(options);
    if (embeddedModal) {
      onOpenDashboardModal?.(targetPath, title, options);
      return;
    }
    setModalDashboard({
      path: targetPath,
      title: title?.trim() || targetPath.split(".").pop() || targetPath,
      session: nextSession,
    });
  };

  const handleCloseDashboardModal = useCallback(() => {
    if (embeddedModal) {
      onClose?.();
      return;
    }
    setModalDashboard(null);
  }, [embeddedModal, onClose]);

  const dashboard = useQuery({
    queryKey: ["dashboard", path],
    queryFn: async () => {
      try {
        const data = await fetchDashboard(path);
        if (operatorMode) {
          cacheDashboardView(path, data);
        }
        return data;
      } catch (error) {
        if (operatorMode) {
          const cached = readCachedDashboardView(path);
          if (cached) {
            return cached;
          }
        }
        throw error;
      }
    },
  });

  const objects = useQuery({
    queryKey: ["objects", "dashboard-bindings"],
    queryFn: () => fetchObjects(undefined, false),
  });

  const layoutTemplatesQuery = useQuery({
    queryKey: ["dashboard-layout-templates"],
    queryFn: fetchDashboardLayoutTemplates,
    staleTime: 60_000,
    enabled: !operatorMode,
  });

  const layout = useMemo(() => {
    if (draftLayout) return draftLayout;
    return resolveDashboardLayout(dashboard.data);
  }, [dashboard.data, draftLayout]);

  layoutRef.current = layout;

  useEffect(() => {
    onLayoutPresetChange?.(layout.layoutPreset);
  }, [layout.layoutPreset, onLayoutPresetChange]);

  useEffect(() => {
    setPreviewWidth(0);
    resetDraftLayout(null);
    setDraftTitle(null);
    setDraftRefreshMs(null);
    setSelectedWidgetId(null);
    setEditorSidePanel("widget");
  }, [path, resetDraftLayout]);

  const title = draftTitle ?? dashboard.data?.title ?? path;
  const refreshIntervalMs =
    draftRefreshMs ?? dashboard.data?.refreshIntervalMs ?? 5000;
  const dirty =
    draftLayout !== null ||
    draftRefreshMs !== null ||
    (draftTitle !== null && draftTitle !== dashboard.data?.title);

  const bindingObjects = useMemo(
    () =>
      (objects.data ?? [])
        .filter((obj) => obj.variableNames.length > 0)
        .map((obj) => ({
          path: obj.path,
          displayName: obj.displayName,
          variableNames: obj.variableNames,
        })),
    [objects.data]
  );

  const dashboardObjects = useMemo(
    () =>
      (objects.data ?? [])
        .filter((obj) => obj.type === "DASHBOARD")
        .map((obj) => ({ path: obj.path, displayName: obj.displayName })),
    [objects.data]
  );

  const reportObjects = useMemo(
    () =>
      (objects.data ?? [])
        .filter((obj) => obj.type === "REPORT")
        .map((obj) => ({ path: obj.path, displayName: obj.displayName })),
    [objects.data]
  );

  const selectedLocation = useMemo(() => {
    if (!selectedWidgetId) return null;
    return findWidgetInLayout(layout, selectedWidgetId);
  }, [layout, selectedWidgetId]);
  const selectedWidget = selectedLocation?.widget ?? null;
  const widgetOptions = useMemo(() => {
    const options: { value: string; label: string }[] = [];
    function append(widgets: DashboardWidget[], prefix: string) {
      for (const widget of widgets) {
        const name = widget.title || widget.type;
        options.push({ value: widget.id, label: prefix + name + " · " + widget.id });
        if (isNestedContainerType(widget.type)) {
          const slot = defaultSlotForContainer(widget, activeSlots);
          append(getSlotChildrenFromContainer(widget, slot), prefix + name + " / ");
        }
      }
    }
    if (!operatorMode && mode === "edit") append(layout.widgets, "");
    return options;
  }, [layout.widgets, activeSlots, operatorMode, mode]);

  useEffect(() => {
    if (mode === "edit" && !operatorMode && selectedWidgetId &&
        !widgetOptions.some(option => option.value === selectedWidgetId)) {
      setSelectedWidgetId(null);
    }
  }, [mode, operatorMode, selectedWidgetId, widgetOptions]);

  const dashboardFocus = useMemo((): AdminClientFocus => {
    return {
      surface: "dashboard",
      objectPath: path,
      objectType: "DASHBOARD",
      priority: mode === "edit" ? 75 : 45,
      detail: {
        screenTitle: `Dashboard › ${draftTitle ?? path}`,
        editorMode: mode,
        editorSidePanel,
        widgetCount: layout.widgets?.length ?? 0,
        dirty,
        widgetTypes: Array.from(
          new Set((layout.widgets ?? []).map((widget) => widget.type))
        ).slice(0, 24),
        screenHint:
          mode === "edit"
            ? "Dashboard editor — help add widgets, bind objectPath/variableName, draft fieldsJson / analytics expressions"
            : "Dashboard view",
        helpIntents: ["addWidget", "configureWidgetFields", "bindVariable", "draftLayout"],
      },
    };
  }, [path, mode, editorSidePanel, layout.widgets, dirty, draftTitle]);
  usePublishAdminFocus(`dashboard-builder:${path}`, dashboardFocus, true);

  const selectedWidgetFocus = useMemo((): AdminClientFocus | null => {
    if (!selectedWidget || mode !== "edit") {
      return null;
    }
    const widget = selectedWidget as DashboardWidget & Record<string, unknown>;
    return {
      surface: "dashboard",
      objectPath: path,
      objectType: "DASHBOARD",
      priority: 90,
      detail: {
        screenTitle: `Dashboard widget › ${widget.type}`,
        editorMode: mode,
        editorSidePanel,
        widgetId: widget.id,
        widgetType: widget.type,
        widgetTitle: widget.title,
        dataBinding: widgetDataBinding(widget.type),
        objectPath: typeof widget.objectPath === "string" ? widget.objectPath : undefined,
        variableName: typeof widget.variableName === "string" ? widget.variableName : undefined,
        ref: typeof widget.ref === "string" ? widget.ref : undefined,
        selectionKey: typeof widget.selectionKey === "string" ? widget.selectionKey : undefined,
        paramKey: typeof widget.paramKey === "string" ? widget.paramKey : undefined,
        functionName: typeof widget.functionName === "string" ? widget.functionName : undefined,
        analyticsBindingExpression:
          typeof widget.analyticsBindingExpression === "string"
            ? widget.analyticsBindingExpression.slice(0, 400)
            : undefined,
        fieldsJson:
          typeof widget.fieldsJson === "string" ? widget.fieldsJson.slice(0, 400) : undefined,
        layout: { x: widget.x, y: widget.y, w: widget.w, h: widget.h },
        screenHint:
          "Selected dashboard widget — propose field patches, binding paths, CEL/analytics expressions for this widget type",
        helpIntents: ["configureFields", "bindData", "draftExpression", "suggestSiblingWidgets"],
      },
    };
  }, [selectedWidget, mode, path, editorSidePanel]);
  usePublishAdminFocus(
    `dashboard-widget:${path}:${selectedWidgetId ?? "none"}`,
    selectedWidgetFocus,
    Boolean(selectedWidgetFocus)
  );

  const saveMutation = useMutation({
    mutationFn: async (snapshot: {
      layout: DashboardLayout;
      title: string | null;
      refreshMs: number | null;
    }) => {
      await queryClient.cancelQueries({ queryKey: ["dashboard", path] });
      if (snapshot.title !== null) {
        await saveDashboardTitle(path, snapshot.title);
      }
      if (snapshot.refreshMs !== null) {
        await saveDashboardRefreshInterval(path, snapshot.refreshMs);
      }
      return saveDashboardLayout(path, layoutToJson(snapshot.layout));
    },
    onSuccess: (data, snapshot) => {
      const layoutJson = layoutToJson(snapshot.layout);
      const merged: DashboardView = {
        path,
        title: snapshot.title ?? data?.title ?? dashboard.data?.title ?? path,
        refreshIntervalMs:
          snapshot.refreshMs ?? data?.refreshIntervalMs ?? dashboard.data?.refreshIntervalMs ?? 5000,
        layout: snapshot.layout,
        layoutJson,
      };
      queryClient.setQueryData(["dashboard", path], merged);
      resetDraftLayout(null);
      setDraftTitle(null);
      setDraftRefreshMs(null);
      queryClient.invalidateQueries({ queryKey: ["object-editor", path] });
    },
  });

  const addWidget = useCallback((type: WidgetType) => {
    const slot = resolveAddTargetSlot(layout, selectedWidgetId, activeSlots);
    const siblings = getChildrenAtSlot(layout, slot);
    const position = defaultChildPosition(siblings, layout.columns);
    const widget = {
      ...newWidget(type, siblings.length),
      ...position,
      zIndex: nextWidgetZIndex(siblings),
      visible: true,
    };
    const next = setChildrenAtSlot(layout, slot, [...siblings, widget]);
    commitLayout(next);
    setSelectedWidgetId(widget.id);
    setEditorSidePanel("widget");
    setMode("edit");
  }, [layout, selectedWidgetId, activeSlots, commitLayout]);

  const selectWidget = (widgetId: string | null) => {
    setSelectedWidgetId(widgetId);
    if (widgetId) {
      setEditorSidePanel("widget");
    }
  };

  const updateWidgets = (widgets: DashboardWidget[]) => {
    if (selectedLocation) commitLayout(setChildrenAtSlot(layout, selectedLocation.slot, widgets));
  };

  const updateWidget = useCallback((widget: DashboardWidget) => {
    commitLayout(updateWidgetInLayout(layoutRef.current, widget));
  }, [commitLayout]);

  const setChildrenAtSlotDraft = useCallback(
    (slot: import("./widgetLayoutTree").WidgetSlotRef, children: DashboardWidget[], recordHistory = true) => {
      setDraftPresent(setChildrenAtSlot(layoutRef.current, slot, children), recordHistory);
    },
    [setDraftPresent]
  );

  const reparentToSlot = useCallback(
    (widgetId: string, slot: import("./widgetLayoutTree").WidgetSlotRef, recordHistory = true) => {
      setDraftPresent(reparentWidgetToSlot(layoutRef.current, widgetId, slot), recordHistory);
      setSelectedWidgetId(widgetId);
    },
    [setDraftPresent]
  );

  const updateLayoutSettings = (patch: Partial<DashboardLayout>) => {
    commitLayout({ ...layout, ...patch });
  };

  const handleApplyLayoutPreset = useCallback(
    (preset: DashboardLayoutPreset) => {
      commitLayout(applyLayoutPreset(preset, layout));
      setMode("edit");
      setEditorSidePanel("settings");
    },
    [commitLayout, layout]
  );

  const applyLayoutTemplateMutation = useMutation({
    mutationFn: (template: string) => applyDashboardLayoutTemplate(path, template),
    onSuccess: (data) => {
      queryClient.setQueryData(["dashboard", path], data);
      resetDraftLayout(null);
      setDraftTitle(null);
      setDraftRefreshMs(null);
      queryClient.invalidateQueries({ queryKey: ["object-editor", path] });
    },
  });

  const deleteWidget = useCallback(() => {
    const widgetId = selectedWidgetIdRef.current;
    if (!widgetId) return;
    const base = layoutRef.current;
    commitLayout(removeWidgetFromLayout(base, widgetId).layout);
    setSelectedWidgetId(null);
  }, [commitLayout]);

  const handleLayoutChange = (widgets: DashboardWidget[], recordHistory = true) => {
    setDraftPresent(setChildrenAtSlot(layoutRef.current, { kind: "root" }, widgets), recordHistory);
  };

  const isEditorWorkspace = !operatorMode && mode === "edit";

  const editorContextValue = useMemo(
    () => ({
      enabled: isEditorWorkspace,
      showGrid,
      layout,
      refreshIntervalMs,
      selectedWidgetId,
      draggingWidgetId,
      dropTargetSlotKey,
      activeSlots,
      selectWidget: selectWidget,
      setChildrenAtSlot: setChildrenAtSlotDraft,
      updateWidget,
      addWidget,
      deleteSelectedWidget: deleteWidget,
      setDraggingWidgetId,
      setDropTargetSlotKey,
      reparentToSlot,
      setActiveTab: (containerId: string, tabId: string) =>
        setActiveSlots((prev) => ({ ...prev, tabId: { ...prev.tabId, [containerId]: tabId } })),
      setActiveSlide: (containerId: string, slideIndex: number) =>
        setActiveSlots((prev) => ({
          ...prev,
          slideIndex: { ...prev.slideIndex, [containerId]: slideIndex },
        })),
      setActiveStep: (containerId: string, stepId: string) =>
        setActiveSlots((prev) => ({ ...prev, stepId: { ...prev.stepId, [containerId]: stepId } })),
    }),
    [
      activeSlots,
      showGrid,
      addWidget,
      deleteWidget,
      draggingWidgetId,
      dropTargetSlotKey,
      isEditorWorkspace,
      layout,
      refreshIntervalMs,
      reparentToSlot,
      selectedWidgetId,
      setChildrenAtSlotDraft,
      updateWidget,
    ]
  );

  const editorSession = useMemo<DashboardSession>(
    () =>
      isEditorWorkspace
        ? mergeSession(currentSession, {
            selection: {
              device: WIDGET_SAMPLE_PATHS.device,
              order: WIDGET_SAMPLE_PATHS.device,
            },
            params: {
              clusterPath: WIDGET_SAMPLE_PATHS.devices,
              device: WIDGET_SAMPLE_PATHS.device,
              zoneLabel: t("editor.sampleZoneLabel"),
            },
          })
        : currentSession,
    [currentSession, isEditorWorkspace, t]
  );

  useEffect(() => {
    if (!isEditorWorkspace) return;

    const onKeyDown = (event: KeyboardEvent) => {
      if (event.defaultPrevented || event.isComposing || isKeyboardEditableTarget(event.target)) return;
      if (document.body.classList.contains("scada-mimic-editor-open") ||
          Array.from(document.querySelectorAll('[aria-modal="true"]')).some(node => node.getClientRects().length > 0)) return;
      if (event.key === "Escape" && selectedWidgetIdRef.current) {
        event.preventDefault();
        setSelectedWidgetId(null);
        return;
      }
      const withModifier = event.ctrlKey || event.metaKey;
      // A drag is one history entry until pointer release.
      if (draggingWidgetId !== null && withModifier && ["z", "y"].includes(event.key.toLowerCase())) {
        event.preventDefault();
        return;
      }
      if (withModifier && event.key.toLowerCase() === "z") {
        event.preventDefault();
        if (event.shiftKey) {
          redoLayout();
        } else {
          undoLayout();
        }
        return;
      }
      if (withModifier && event.key.toLowerCase() === "y") {
        event.preventDefault();
        redoLayout();
        return;
      }
      if (event.key !== "Delete") return;
      if (!selectedWidgetIdRef.current) return;
      event.preventDefault();
      deleteWidget();
    };

    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [deleteWidget, draggingWidgetId, isEditorWorkspace, redoLayout, undoLayout]);

  if (dashboard.isLoading) {
    return <div className="dashboard-shell loading">{t("loading")}</div>;
  }

  if (dashboard.error) {
    return (
      <div className="dashboard-shell error">
        {t("loadError", { message: (dashboard.error as Error).message })}
      </div>
    );
  }

  const videoWallClass =
    layout.layoutPreset && isVideoWallPreset(layout.layoutPreset)
      ? ` dashboard-shell--${layout.layoutPreset}`
      : "";

  const isEmptyLayout = layout.widgets.length === 0;
  const emptyLayoutPanel =
    !operatorMode && isEmptyLayout ? (
      <div className="dashboard-empty-state">
        <strong>{t("empty.title")}</strong>
        <p className="hint">{t("empty.hint")}</p>
        <div className="dashboard-empty-state__actions">
          <select
            className="dashboard-empty-state__select"
            defaultValue=""
            disabled={applyLayoutTemplateMutation.isPending || layoutTemplatesQuery.isLoading}
            onChange={(e) => {
              const template = e.target.value;
              e.target.value = "";
              if (!template) return;
              if (!window.confirm(t("settings.layoutTemplateConfirm", { template }))) {
                return;
              }
              applyLayoutTemplateMutation.mutate(template);
            }}
          >
            <option value="">{t("empty.templatePlaceholder")}</option>
            {(layoutTemplatesQuery.data ?? []).map((template) => (
              <option key={template} value={template}>
                {template}
              </option>
            ))}
          </select>
          {mode !== "edit" && (
            <button type="button" className="btn primary" onClick={() => setMode("edit")}>
              {t("empty.openEditor")}
            </button>
          )}
        </div>
      </div>
    ) : null;

  return (
    <div
      className={`dashboard-shell ${operatorMode ? "operator-dashboard-shell" : ""}${
        embeddedModal ? " dashboard-shell--embedded-modal" : ""
      }${isEditorWorkspace ? " dashboard-shell--editor-fullscreen" : ""}${videoWallClass}`}
    >
      {!operatorMode && (
        <header className="dashboard-toolbar">
          <div>
            <div className="dashboard-kicker">{t("kicker")}</div>
            {mode === "edit" ? (
              <Input
                className="dashboard-title-input"
                value={title}
                onChange={(e) => setDraftTitle(e.target.value)}
              />
            ) : (
              <h2>{title}</h2>
            )}
            {onSelectObjectPath ? (
              <PathBreadcrumb path={path} onSelectPath={onSelectObjectPath} />
            ) : (
              <code className="path-code">{path}</code>
            )}
          </div>
          <Space className="dashboard-toolbar-actions" wrap>
            <Button
              aria-pressed={mode === "view"}
              type={mode === "view" ? "primary" : "default"}
              onClick={() => setMode("view")}
            >
              {t("mode.view")}
            </Button>
            <Button
              aria-pressed={mode === "edit"}
              type={mode === "edit" ? "primary" : "default"}
              onClick={() => setMode("edit")}
            >
              {t("mode.edit")}
            </Button>
            {mode === "view" && (
              <Select
                aria-label={t("canvas.preview")}
                title={t("canvas.preview")}
                className="dashboard-preview-width"
                value={previewWidth}
                onChange={setPreviewWidth}
                options={[{ value: 0, label: t("canvas.fit") }, ...[390, 768, 1280].map(value => ({
                  value, label: value + " px",
                }))]}
              />
            )}
            {mode === "edit" && (
              <>
                <Button
                  disabled={!canUndoLayout || draggingWidgetId !== null}
                  onClick={undoLayout}
                  title={`${t("common:action.undo")} (Ctrl+Z)`}
                >
                  {t("common:action.undo")}
                </Button>
                <Button
                  disabled={!canRedoLayout || draggingWidgetId !== null}
                  onClick={redoLayout}
                  title={`${t("common:action.redo")} (Ctrl+Y)`}
                >
                  {t("common:action.redo")}
                </Button>
              </>
            )}
            <Button aria-pressed={showJson} onClick={() => setShowJson((v) => !v)}>
              {t("json")}
            </Button>
            {mode === "edit" && (
              <>
                {isMobileLayout && (
                  <Button
                    type={mobilePaletteOpen ? "primary" : "default"}
                    onClick={() => setMobilePaletteOpen((open) => !open)}
                  >
                    {t("palette.title")}
                  </Button>
                )}
                <Button onClick={() => setShowHaystackBind(true)}>
                  {t("haystackBind.open")}
                </Button>
                <Button
                  type={editorSidePanel === "settings" ? "primary" : "default"}
                  onClick={() =>
                    setEditorSidePanel((panel) => (panel === "settings" ? "widget" : "settings"))
                  }
                >
                  {t("settings")}
                </Button>
                <Button
                  type={editorSidePanel === "rules" ? "primary" : "default"}
                  onClick={() =>
                    setEditorSidePanel((panel) => (panel === "rules" ? "widget" : "rules"))
                  }
                >
                  {t("rules.tab")}
                </Button>
              </>
            )}
            {onOpenProperties && (
              <Button onClick={onOpenProperties}>
                {t("common:action.properties")}
              </Button>
            )}
            {dirty && <span role="status" className="dashboard-dirty">{t("canvas.unsaved")}</span>}
            {dirty && (
              <Button
                type="primary"
                disabled={saveMutation.isPending}
                loading={saveMutation.isPending}
                onClick={() =>
                  saveMutation.mutate({
                    layout: layoutRef.current,
                    title: draftTitle,
                    refreshMs: draftRefreshMs,
                  })
                }
              >
                {t("common:action.save")}
              </Button>
            )}
            {onClose && (
              <Button onClick={onClose}>
                {t("common:action.close")}
              </Button>
            )}
          </Space>
        </header>
      )}

      {!operatorMode && mode === "edit" && (
        <div
          className={`dashboard-editor-workspace${isMobileLayout ? " dashboard-editor-workspace--stacked" : ""}`}
        >
          {!isMobileLayout && (
            <aside className="dashboard-palette-sidebar">
              <WidgetPalette layout="sidebar" onAdd={addWidget} />
            </aside>
          )}

          {isMobileLayout && mobilePaletteOpen && (
            <div className="dashboard-palette-mobile-strip">
              <WidgetPalette onAdd={addWidget} />
            </div>
          )}

          <DashboardProvider
            session={editorSession}
            onSessionChange={onSessionChange}
            onSelectionChange={onSelectionChange}
            onParamsChange={onParamsChange}
            onNavigateDashboard={handleNavigateDashboard}
            onOpenDashboardModal={handleOpenDashboardModal}
            embeddedModal={embeddedModal}
            closeDashboardModal={handleCloseDashboardModal}
          >
            <DashboardEditorProvider value={editorContextValue}>
              <main className="dashboard-canvas dashboard-canvas--editor">
                <div className="dashboard-canvas-controls">
                  <Select
                    allowClear
                    showSearch={{ optionFilterProp: "label" }}
                    className="dashboard-widget-picker"
                    aria-label={t("canvas.pick")}
                    placeholder={t("canvas.pick")}
                    value={selectedWidget?.id ?? null}
                    onChange={id => selectWidget(id ?? null)}
                    options={widgetOptions}
                  />
                  {selectedWidget && (
                    <output className="dashboard-selection-size">
                      X {selectedWidget.x} · Y {selectedWidget.y} · {selectedWidget.w} × {selectedWidget.h}
                    </output>
                  )}
                  <Button aria-pressed={showGrid} onClick={() => setShowGrid(value => !value)}>
                    {t("canvas.grid")} · {layout.columns}
                  </Button>
                </div>
                {emptyLayoutPanel}
                <DashboardGrid
                  showGrid={showGrid}
                  onClearSelection={() => selectWidget(null)}
                  layout={layout}
                  refreshIntervalMs={refreshIntervalMs}
                  editable
                  selectedWidgetId={selectedWidgetId}
                  onSelectWidget={selectWidget}
                  onLayoutChange={handleLayoutChange}
                  subDashboardDepth={subDashboardDepth}
                />
                {showJson && (
                  <pre className="dashboard-json-panel">{layoutToJson(layout)}</pre>
                )}
              </main>
            </DashboardEditorProvider>
          </DashboardProvider>

          {editorSidePanel === "settings" ? (
            <DashboardSettingsPanel
              layout={layout}
              refreshIntervalMs={refreshIntervalMs}
              dashboardPath={path}
              onLayoutChange={updateLayoutSettings}
              onRefreshIntervalChange={setDraftRefreshMs}
              onApplyPreset={handleApplyLayoutPreset}
              onApplyLayoutTemplate={(template) => applyLayoutTemplateMutation.mutate(template)}
              applyLayoutTemplatePending={applyLayoutTemplateMutation.isPending}
            />
          ) : editorSidePanel === "rules" ? (
            <DashboardRulesPanel path={path} widgets={layout.widgets} />
          ) : (
            <WidgetEditorPanel
              widget={selectedWidget}
              layerWidgets={selectedLocation ? getChildrenAtSlot(layout, selectedLocation.slot) : []}
              widgets={layout.widgets}
              objects={bindingObjects}
              dashboards={dashboardObjects}
              reports={reportObjects}
              gridColumns={layout.columns}
              onChange={updateWidget}
              onWidgetsChange={updateWidgets}
              onDelete={deleteWidget}
            />
          )}
        </div>
      )}

      {!isEditorWorkspace && (
        <div className="dashboard-body">
          <DashboardProvider
            operatorMode={operatorMode}
            session={currentSession}
            onSessionChange={onSessionChange}
            onSelectionChange={onSelectionChange}
            onParamsChange={onParamsChange}
            onNavigateDashboard={handleNavigateDashboard}
            onOpenDashboardModal={handleOpenDashboardModal}
            embeddedModal={embeddedModal}
            closeDashboardModal={handleCloseDashboardModal}
          >
            <main className="dashboard-canvas">
              {emptyLayoutPanel}
              <DashboardGrid
                layout={layout}
                refreshIntervalMs={refreshIntervalMs}
                previewWidth={operatorMode ? undefined : previewWidth}
                editable={false}
                embeddedModal={embeddedModal}
                selectedWidgetId={null}
                subDashboardDepth={subDashboardDepth}
                contextWidgets={currentSession.widgets}
              />
              {!operatorMode && showJson && (
                <pre className="dashboard-json-panel">{layoutToJson(layout)}</pre>
              )}
            </main>
          </DashboardProvider>
        </div>
      )}
      {!embeddedModal && modalDashboard && (
        <DashboardModal
          path={modalDashboard.path}
          title={modalDashboard.title}
          session={modalDashboard.session}
          onSessionChange={onSessionChange}
          onSelectionChange={onSelectionChange}
          onParamsChange={onParamsChange}
          onNavigateDashboard={handleNavigateDashboard}
          onOpenDashboardModal={(nextPath, nextTitle, options) => {
            const nextSession = applySession(options);
            setModalDashboard({
              path: nextPath,
              title: nextTitle?.trim() || nextPath.split(".").pop() || nextPath,
              session: nextSession,
            });
          }}
          onClose={() => setModalDashboard(null)}
        />
      )}
      {showHaystackBind && (
        <HaystackBindDialog
          layout={layout}
          onApply={(nextLayout) => {
            commitLayout(nextLayout);
            setMode("edit");
          }}
          onClose={() => setShowHaystackBind(false)}
        />
      )}
    </div>
  );
}
