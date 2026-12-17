import { PropertyDraftContext, PropertyDrafts } from "./components/objectEditor/propertyDrafts";
import { useMemo, useSyncExternalStore, useState, useEffect, useRef, useCallback, lazy, Suspense } from "react";
import { useSearchParams } from "react-router-dom";
import { useQuery, useQueryClient, useMutation } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { Button } from "antd";
import { fetchPlatformInfo, reorderObjectChildren } from "./api";
import { fetchOperatorApps } from "./api/operatorApps";
import { logout } from "./auth/login";
import {
  canManageTenantSecurity,
  getPrimaryRole,
  getStoredSession,
  isAdminSession,
  isConfiguratorSession,
  setStoredSession,
} from "./auth/session";
import type { AuthSession } from "./auth/session";
import { SESSION_INVALID_EVENT, SESSION_UPDATED_EVENT, validateStoredSession } from "./auth/validateSession";
import {
  clearOidcCallbackParams,
  completeOidcLogin,
  fetchAuthConfig,
  readOidcCallback,
} from "./auth/oidc";
import {
  resolveInitialAppMode,
  safeAppsReturnUrl,
  shouldOpenOperatorShell,
  takeStashedAppsReturn,
} from "./auth/routing";
import { AuthLoadingCard, AuthLoginGate } from "./shell/AuthBootstrapViews";
import OperatorShellGate from "./shell/OperatorShellGate";
import type { EditorTab, ObjectType } from "./types";
import { resolveEditorObjectType, isSpecializedEditorObject } from "./utils/object/editorObject";
import { buildObjectTree } from "./utils/tree/tree";
import { filterLoadedObjectsForQuery, OBJECT_SEARCH_MIN_CHARS } from "./utils/tree/treeSearch";
import { type TreeRowSelection } from "./utils/tree/treeRowKey";
import { readSelectedPath, writeSelectedPath } from "./utils/tree/treeExpanded";
import {
  resolveInitialAdminPath,
  syncAdminPathToUrl,
} from "./utils/platform/adminRouting";
import { useObjectWebSocket, useFederatedPathSubscription } from "./hooks/useObjectWebSocket";
import { useLazyObjectTree } from "./hooks/useLazyObjectTree";
import { useObjectTreeSearch } from "./hooks/useObjectTreeSearch";
import { useMobileLayout } from "./hooks/useMobileLayout";
import ObjectPropertiesEditor from "./components/objectEditor/ObjectPropertiesEditor";
import ObjectTree from "./components/objectEditor/ObjectTree";
import WorkspaceTabs from "./components/ui/WorkspaceTabs";
import type { WorkspaceTabItem } from "./components/ui/WorkspaceTabs";
import CreateObjectDialog from "./components/objectEditor/CreateObjectDialog";
import { emptySession, mergeSession } from "./components/dashboard/useDashboardContext";
import type {
  DashboardSession,
  OpenDashboardOptions,
} from "./components/dashboard/useDashboardContext";
import AgentChatStatusBar from "./components/agent/AgentChatStatusBar";
import AgentChatRunBootstrap from "./components/agent/AgentChatRunBootstrap";
import PlatformUpdateBanner from "./components/platform/PlatformUpdateBanner";
import ShellPreferences from "./components/ui/ShellPreferences";
import { AgentChatProvider } from "./context/AgentChatContext";
import { AdminFocusProvider } from "./context/AdminFocusContext";
import { AdminCopilotChatProvider } from "./context/AdminCopilotChatContext";
import AdminCopilotFab from "./components/agent/AdminCopilotFab";
import AdminWorkspaceFocusSync from "./components/agent/AdminWorkspaceFocusSync";
import CommandPalette from "./components/ui/CommandPalette";
import { useAgentRunStatus } from "./utils/agent/agentRunStatus";
import AntdThemeProvider from "./antd/AntdThemeProvider";
import { ThemeProvider } from "./theme";
import { useThemeController } from "./useTheme";
import { isBlueprintsPath } from "./types/blueprints";
import {
  isOperatorAppChildPath,
  resolveOperatorAppId as resolveRegistryOperatorAppId,
  resolveOperatorAppIdFromPath,
} from "./utils/operator/operatorAppsPath";
import { APPLICATIONS_ROOT } from "./utils/object/createObjectMode";
import EditorWorkspace, { LazyFallback } from "./shell/EditorWorkspace";
import PlatformCourseTutor from "./components/platform/PlatformCourseTutor";
import PlatformDocViewer from "./components/platform/PlatformDocViewer";
import { clearCourseLocalState } from "./course/courseStorage";
import { clearDocViewerLocalState, requestDocLibrary } from "./course/docViewerStorage";
import { usePlatformCourse } from "./course/usePlatformCourse";
import { usePlatformDocViewer } from "./course/usePlatformDocViewer";

const SystemView = lazy(() => import("./components/platform/SystemView"));
const AiStudioPanel = lazy(() => import("./components/agent/AiStudioPanel"));
const ExplorerView = lazy(() => import("./components/ui/ExplorerView"));

let tabCounter = 1;

function AiStudioWorkspaceTabLabel() {
  const chat = useAgentRunStatus();
  const busy = chat.isPending;
  const { t } = useTranslation("shell");
  return (
    <span className="ai-studio-tab-label">
      {t("admin.tab.aiStudio")}
      {busy && <span className="tab-pending-dot" title={t("admin.agentBusyTitle")} />}
    </span>
  );
}

function useAppMode(session: AuthSession | null): ["admin" | "operator", (mode: "admin" | "operator") => void] {
  const [mode, setModeState] = useState<"admin" | "operator">(() => resolveInitialAppMode(session));
  const setMode = (next: "admin" | "operator") => {
    setModeState(next);
    const url = new URL(window.location.href);
    if (next === "operator") {
      url.searchParams.set("mode", "operator");
      if (!url.searchParams.get("app") && session?.autoStartApp) {
        url.searchParams.set("app", session.autoStartApp);
      }
    } else {
      url.searchParams.set("mode", "admin");
      url.searchParams.delete("app");
      url.searchParams.delete("screen");
    }
    window.history.replaceState({}, "", url.toString());
  };
  return [mode, setMode];
}

export default function App() {
  const theme = useThemeController();
  return (
    <ThemeProvider value={theme}>
      <AntdThemeProvider>
        <AppShell />
      </AntdThemeProvider>
    </ThemeProvider>
  );
}

const signedOutDrafts = new PropertyDrafts();

function AppShell() {
  const { t } = useTranslation(["shell", "common", "explorer"]);
  const [session, setSession] = useState<AuthSession | null>(() => getStoredSession());
  const drafts = useMemo(() => session?.token ? new PropertyDrafts() : signedOutDrafts, [session?.token]);
  const draftPaths = useSyncExternalStore(drafts.subscribe, drafts.snapshot);
  useEffect(() => {
    if (!draftPaths.length) return;
    const warn = (event: BeforeUnloadEvent) => {
      event.preventDefault();
      event.returnValue = true;
    };
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [draftPaths]);
  const [authBootstrapping, setAuthBootstrapping] = useState(
    () => Boolean(getStoredSession()?.token)
  );
  const [appMode, setAppMode] = useAppMode(session);
  const queryClient = useQueryClient();
  const [workspaceTab, setWorkspaceTab] = useState<string>(() => {
    const view = new URLSearchParams(window.location.search).get("workspace");
    return view === "system" || view === "ai-studio" ? view : "explorer";
  });
  useEffect(() => {
    if (!session) return;
    if ((workspaceTab === "system" && !isAdminSession(session))
        || (workspaceTab === "ai-studio" && !isConfiguratorSession(session))) {
      setWorkspaceTab("explorer");
      return;
    }
    const url = new URL(window.location.href);
    if (workspaceTab === "system" || workspaceTab === "ai-studio") {
      url.searchParams.set("workspace", workspaceTab);
    } else {
      url.searchParams.delete("workspace");
    }
    if (workspaceTab !== "system") url.searchParams.delete("section");
    window.history.replaceState(window.history.state, "", url);
  }, [workspaceTab, session]);
  const [editorTabs, setEditorTabs] = useState<EditorTab[]>([]);
  const [dashboardSessions, setDashboardSessions] = useState<Record<string, DashboardSession>>({});
  const [propertiesTabPath, setPropertiesTabPath] = useState<string | null>(null);
  const [searchParams, setSearchParams] = useSearchParams();
  const [selectedPath, setPrimaryPath] = useState<string | null>(() =>
    resolveInitialAdminPath(window.location.search, readSelectedPath())
  );
  const [retainedKeys, setSelectedKeys] = useState<Set<string>>(new Set());
  const [visibleRowKeys, setVisibleRowKeys] = useState<string[]>([]);
  // A lazy reload temporarily removes descendants. Scope actions to visible keys
  // without throwing away selection while the expanded branches are loading.
  const selectedKeys = useMemo(() => new Set(visibleRowKeys.filter(key => retainedKeys.has(key))),
    [visibleRowKeys, retainedKeys]);
  const selectionAnchorRef = useRef<string | null>(null);
  const setSelectedPath = useCallback((path: string, rowKey = path) => {
    setPrimaryPath(path);
    setSelectedKeys(new Set([rowKey]));
    selectionAnchorRef.current = rowKey;
  }, []);
  const [oidcBootstrapping, setOidcBootstrapping] = useState(() => readOidcCallback() != null);

  useEffect(() => {
    const callback = readOidcCallback();
    if (!callback) {
      return;
    }
    let cancelled = false;
    void (async () => {
      try {
        const config = await fetchAuthConfig();
        const result = await completeOidcLogin(config, callback.code, callback.state);
        if (cancelled) {
          return;
        }
        const nextSession: AuthSession = {
          token: result.accessToken,
          username: result.principal,
          displayName: result.principal,
          roles: result.roles,
        };
        setStoredSession(nextSession);
        setSession(nextSession);
        clearOidcCallbackParams();
        const stashed = takeStashedAppsReturn();
        if (stashed) {
          window.location.replace(stashed);
          return;
        }
      } catch (error) {
        if (!cancelled) {
          console.error(error);
        }
      } finally {
        if (!cancelled) {
          setOidcBootstrapping(false);
        }
      }
    })();
    return () => {
      cancelled = true;
    };
  }, []);

  useEffect(() => {
    if (!getStoredSession()?.token) {
      setAuthBootstrapping(false);
      return;
    }
    let cancelled = false;
    void validateStoredSession().then((valid) => {
      if (cancelled) {
        return;
      }
      setSession(valid);
      setAuthBootstrapping(false);
      if (valid?.token) {
        const returnUrl = safeAppsReturnUrl(new URLSearchParams(window.location.search).get("returnUrl"));
        if (returnUrl) {
          window.location.replace(returnUrl);
        }
      }
    });
    return () => {
      cancelled = true;
    };
  }, []); // validate stored token once on load

  useEffect(() => {
    const onSessionInvalid = () => setSession(null);
    const onSessionUpdated = () => setSession(getStoredSession());
    window.addEventListener(SESSION_INVALID_EVENT, onSessionInvalid);
    window.addEventListener(SESSION_UPDATED_EVENT, onSessionUpdated);
    return () => {
      window.removeEventListener(SESSION_INVALID_EVENT, onSessionInvalid);
      window.removeEventListener(SESSION_UPDATED_EVENT, onSessionUpdated);
    };
  }, []);

  useEffect(() => {
    if (!session?.token) {
      return;
    }
    const refresh = () => {
      void validateStoredSession().then((valid) => {
        setSession(valid);
      });
    };
    const onVisible = () => {
      if (document.visibilityState === "visible") {
        refresh();
      }
    };
    const intervalId = window.setInterval(refresh, 30_000);
    document.addEventListener("visibilitychange", onVisible);
    return () => {
      window.clearInterval(intervalId);
      document.removeEventListener("visibilitychange", onVisible);
    };
  }, [session?.token]);

  const operatorAppsQuery = useQuery({
    queryKey: ["operator-apps"],
    queryFn: fetchOperatorApps,
    enabled: Boolean(session?.token),
  });

  useEffect(() => {
    if (!session?.autoStartEnabled || !session.autoStartApp) {
      return;
    }
    if (isConfiguratorSession(session)) {
      return;
    }
    const apps = operatorAppsQuery.data;
    if (!apps) {
      return;
    }
    const resolved = resolveRegistryOperatorAppId(session.autoStartApp, apps);
    if (!apps.some((app) => app.appId === resolved)) {
      return;
    }
    const params = new URLSearchParams(window.location.search);
    if (appMode === "admin" || params.get("mode") === "admin") {
      return;
    }
    if (!params.get("app")) {
      const url = new URL(window.location.href);
      url.searchParams.set("mode", "operator");
      url.searchParams.set("app", resolved);
      window.history.replaceState({}, "", url.toString());
      setAppMode("operator");
    }
  }, [session, appMode, setAppMode, operatorAppsQuery.data]);

  useEffect(() => {
    const fromUrl = searchParams.get("path");
    if (fromUrl && fromUrl !== selectedPath) {
      setSelectedPath(fromUrl);
    }
    // One-way URL -> state sync; the reverse direction (selectedPath -> URL) is the effect below.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [searchParams]);

  useEffect(() => {
    if (selectedPath) {
      writeSelectedPath(selectedPath);
      syncAdminPathToUrl(selectedPath);
    }
  }, [selectedPath]);

  const [showCreate, setShowCreate] = useState(false);
  const [createParentPath, setCreateParentPath] = useState<string | null>(null);
  const [createPresetType, setCreatePresetType] = useState<ObjectType | null>(null);
  const [treeFilter, setTreeFilter] = useState("");
  const [commandPaletteOpen, setCommandPaletteOpen] = useState(false);
  const isMobileLayout = useMobileLayout();
  const [mobileExplorerPane, setMobileExplorerPane] = useState<"tree" | "detail">("tree");
  const sidebarRef = useRef<HTMLElement | null>(null);
  const explorerMainRef = useRef<HTMLElement | null>(null);

  useObjectWebSocket();
  useFederatedPathSubscription(selectedPath);

  const info = useQuery({ queryKey: ["info"], queryFn: fetchPlatformInfo });
  const { tree: lazyTree, objects: objectList, loadChildren, invalidateAll, treeLoadError, wsCappedPaths } =
    useLazyObjectTree(Boolean(session));
  const liveUpdatesPausedPaths = useMemo(() => new Set(wsCappedPaths), [wsCappedPaths]);
  const objectSearch = useObjectTreeSearch(treeFilter, Boolean(session));
  const fullTreeSearch = treeFilter.trim().length >= OBJECT_SEARCH_MIN_CHARS;
  const changeFilter = (value: string) => {
    setTreeFilter(value);
    setSelectedKeys(new Set());
    selectionAnchorRef.current = null;
  };
  const treeSearchStatus =
    treeFilter.trim().length > 0 && treeFilter.trim().length < OBJECT_SEARCH_MIN_CHARS
      ? t("shell:admin.treeSearchNeedChars")
      : fullTreeSearch && objectSearch.data?.truncated
        ? t("shell:admin.treeSearchTruncated", { count: objectSearch.data.matchCount })
        : fullTreeSearch && objectSearch.data?.matchCount
          ? t("admin.matches", { count: objectSearch.data.matchCount })
          : null;

  // Search results can remain selected outside the loaded subtree. Deletion resets selection explicitly.

  const reorderMutation = useMutation({
    mutationFn: ({ parentPath, orderedPaths }: { parentPath: string; orderedPaths: string[] }) =>
      reorderObjectChildren(parentPath, orderedPaths),
    onSuccess: () => void invalidateAll(),
  });

  const handleTreeReorder = useCallback(
    (parentPath: string, orderedPaths: string[]) => {
      void loadChildren(parentPath, true).then(() => {
        reorderMutation.mutate({ parentPath, orderedPaths });
      });
    },
    [loadChildren, reorderMutation],
  );

  const handleTreeLoadChildren = useCallback(
    (path: string, forceRefresh = false) => {
      // Force only on user expand toggle — not on selection/expanded sync effects.
      void loadChildren(path, forceRefresh && liveUpdatesPausedPaths.has(path));
    },
    [loadChildren, liveUpdatesPausedPaths],
  );

  const tree = useMemo(() => {
    if (!treeFilter.trim()) {
      return lazyTree;
    }
    if (fullTreeSearch && objectSearch.data?.objects) {
      return buildObjectTree(objectSearch.data.objects);
    }
    return buildObjectTree(filterLoadedObjectsForQuery(objectList, treeFilter));
  }, [objectList, lazyTree, treeFilter, fullTreeSearch, objectSearch.data]);

  const treeObjects = fullTreeSearch && objectSearch.data?.objects
    ? objectSearch.data.objects
    : objectList;

  const selectPathInExplorer = (path: string) => {
    setSelectedPath(path);
    setWorkspaceTab("explorer");
    if (isMobileLayout) {
      setMobileExplorerPane("detail");
    }
  };

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (!(event.ctrlKey || event.metaKey) || event.key.toLowerCase() !== "k") {
        return;
      }
      const target = event.target;
      if (
        target instanceof HTMLElement
        && target.closest("textarea, [contenteditable=''], [contenteditable='true']")
      ) {
        return;
      }
      event.preventDefault();
      setCommandPaletteOpen((open) => !open);
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, []);

  const showObjectTreeSidebar =
    workspaceTab !== "system"
    && workspaceTab !== "ai-studio"
    && (!isMobileLayout || (workspaceTab === "explorer" && mobileExplorerPane === "tree"));

  const showExplorerMain =
    workspaceTab === "explorer"
    && (!isMobileLayout || mobileExplorerPane === "detail");

  const applyDashboardOpenOptions = useCallback((tabId: string, options?: OpenDashboardOptions) => {
    if (!options) {
      return;
    }
    setDashboardSessions((current) => ({
      ...current,
      [tabId]: mergeSession(current[tabId] ?? emptySession(), options),
    }));
  }, []);

  const openEditor = useCallback((path: string, options?: OpenDashboardOptions, rowKey = path) => {
    const ctx = treeObjects.find(c => c.path === path) ?? objectList.find(c => c.path === path);
    setSelectedPath(path, rowKey);
    if (!isSpecializedEditorObject(path, ctx?.type, ctx?.templateId)) {
      setWorkspaceTab("explorer");
      if (isMobileLayout) {
        setMobileExplorerPane("detail");
      }
      return;
    }
    const existing = editorTabs.find((t) => t.path === path);
    if (existing) {
      if (existing.objectType === "DASHBOARD") {
        applyDashboardOpenOptions(existing.id, options);
      }
      // Explicit open targets the specialized workspace (DataSourceEditor, …), not the
      // properties overlay left open from a prior session on the same tab.
      setPropertiesTabPath(null);
      setWorkspaceTab(existing.id);
      return;
    }
    const objectType = resolveEditorObjectType(path, ctx?.type, ctx?.templateId);
    const tab: EditorTab = {
      id: `editor-${tabCounter++}`,
      path,
      title: ctx?.displayName ?? path.split(".").pop() ?? path,
      objectType,
    };
    setPropertiesTabPath(null);
    setEditorTabs((tabs) => [...tabs, tab]);
    if (objectType === "DASHBOARD") {
      applyDashboardOpenOptions(tab.id, options);
    }
    setWorkspaceTab(tab.id);
  }, [objectList, treeObjects, editorTabs, isMobileLayout, applyDashboardOpenOptions, setSelectedPath]);

  const openTreeEditor = useCallback((path: string, rowKey: string) => {
    openEditor(path, undefined, rowKey);
  }, [openEditor]);

  const handleTreeRowSelect = useCallback(
    (row: TreeRowSelection, event: { metaKey: boolean; shiftKey: boolean }) => {
      setPrimaryPath(row.path);
      writeSelectedPath(row.path);
      syncAdminPathToUrl(row.path);
      setWorkspaceTab("explorer");
      if (isMobileLayout) {
        setMobileExplorerPane("detail");
      }

      if (event.shiftKey && selectionAnchorRef.current) {
        const start = visibleRowKeys.indexOf(selectionAnchorRef.current);
        const end = visibleRowKeys.indexOf(row.key);
        if (start !== -1 && end !== -1) {
          const [from, to] = start < end ? [start, end] : [end, start];
          setSelectedKeys(new Set(visibleRowKeys.slice(from, to + 1)));
          return;
        }
      }

      if (event.metaKey) {
        setSelectedKeys((current) => {
          const next = new Set(current);
          if (next.has(row.key)) {
            next.delete(row.key);
          } else {
            next.add(row.key);
          }
          return next;
        });
        selectionAnchorRef.current = row.key;
        return;
      }

      setSelectedKeys(new Set([row.key]));
      selectionAnchorRef.current = row.key;

      // Dashboards: single-click opens the HMI editor (properties remain via "Open properties").
      const ctx = treeObjects.find((c) => c.path === row.path);
      if (ctx?.type === "DASHBOARD") {
        openEditor(row.path, undefined, row.key);
      }
    },
    [isMobileLayout, visibleRowKeys, treeObjects, openEditor],
  );

  const openCreateApplication = () => {
    setCreatePresetType(null);
    setCreateParentPath(APPLICATIONS_ROOT);
    setShowCreate(true);
  };

  const closeEditor = (tabId: string) => {
    const tab = editorTabs.find((t) => t.id === tabId);
    setEditorTabs((tabs) => tabs.filter((t) => t.id !== tabId));
    setDashboardSessions((current) => {
      if (!(tabId in current)) {
        return current;
      }
      const next = { ...current };
      delete next[tabId];
      return next;
    });
    if (tab && propertiesTabPath === tab.path) {
      setPropertiesTabPath(null);
    }
    if (workspaceTab === tabId) {
      setWorkspaceTab("explorer");
    }
  };

  const activeEditor = editorTabs.find((t) => t.id === workspaceTab);
  const isSpecializedEditor = activeEditor != null && (
    activeEditor.objectType === "DASHBOARD"
    || activeEditor.objectType === "REPORT"
    || activeEditor.objectType === "WORKFLOW"
    || activeEditor.objectType === "BLUEPRINT"
    || activeEditor.objectType === "DATA_SOURCE"
    || activeEditor.objectType === "MIGRATION"
    || activeEditor.objectType === "BINDING"
    || activeEditor.objectType === "SCHEDULE"
    || activeEditor.objectType === "MIMIC"
    || activeEditor.objectType === "APPLICATION"
    || isBlueprintsPath(activeEditor.path)
  );
  const showPropertiesEditor =
    activeEditor != null
    && isSpecializedEditor
    && propertiesTabPath === activeEditor.path;

  useEffect(() => {
    if (!activeEditor || workspaceTab !== activeEditor.id) {
      return;
    }
    const ctx = objectList.find((c) => c.path === activeEditor.path);
    const typeForGate = ctx?.type ?? activeEditor.objectType;
    if (!isSpecializedEditorObject(activeEditor.path, typeForGate, ctx?.templateId)) {
      setSelectedPath(activeEditor.path);
      setPropertiesTabPath(null);
      setWorkspaceTab("explorer");
      setEditorTabs((tabs) => tabs.filter((t) => t.id !== activeEditor.id));
    }
  }, [activeEditor, objectList, workspaceTab, setSelectedPath]);

  const parentForCreate = createParentPath ?? selectedPath ?? "root";
  const selectedObject = useMemo(
    () => objectList.find(obj => obj.path === selectedPath) ?? treeObjects.find(obj => obj.path === selectedPath) ?? null,
    [objectList, treeObjects, selectedPath]
  );
  const isAdmin = isAdminSession(session);
  const canConfigure = isConfiguratorSession(session);
  const canManageSecurity = canManageTenantSecurity(session);
  const primaryRole = getPrimaryRole(session);
  const showAiStudio = canConfigure && workspaceTab === "ai-studio";
  // Keep provider mounted for FAB even when Studio tab is hidden.
  const mountAgentChat = canConfigure;
  // Textbook opens System tabs; System workspace is admin-only.
  const course = usePlatformCourse(
    Boolean(isAdmin && appMode === "admin"),
    session?.username,
  );
  const docViewer = usePlatformDocViewer(appMode === "admin", session?.username);

  const openPathFromCourse = useCallback(
    (path: string) => {
      void invalidateAll();
      setSelectedPath(path);
      openEditor(path);
    },
    [invalidateAll, openEditor, setSelectedPath],
  );

  const handleLogout = async () => {
    if (draftPaths.length && !window.confirm(t("admin.discardDrafts"))) return;
    clearCourseLocalState();
    clearDocViewerLocalState();
    await logout();
    setWorkspaceTab("explorer");
    setSession(null);
    queryClient.clear();
  };

  const selectOperatorApp = useCallback((appId: string) => {
    setSearchParams(
      (prev) => {
        const next = new URLSearchParams(prev);
        next.set("mode", "operator");
        if (appId.trim()) {
          next.set("app", appId.trim());
        } else {
          next.delete("app");
        }
        next.delete("screen");
        next.delete("dashboard");
        next.delete("report");
        return next;
      },
      { replace: true }
    );
    setAppMode("operator");
  }, [setSearchParams, setAppMode]);

  const openOperatorFromCourse = useCallback(
    (appId: string) => {
      void (async () => {
        await queryClient.invalidateQueries({ queryKey: ["operator-apps"] });
        await queryClient.fetchQuery({ queryKey: ["operator-apps"], queryFn: fetchOperatorApps });
        selectOperatorApp(appId);
      })();
    },
    [queryClient, selectOperatorApp],
  );

  const openOperatorAppFromPath = useCallback(
    (path: string) => {
      const appId = resolveOperatorAppIdFromPath(path, operatorAppsQuery.data ?? []);
      if (appId) {
        selectOperatorApp(appId);
      }
    },
    [operatorAppsQuery.data, selectOperatorApp],
  );

  const handleLoggedIn = (next: AuthSession) => {
    setSession(next);
    const returnUrl = safeAppsReturnUrl(new URLSearchParams(window.location.search).get("returnUrl"));
    if (returnUrl) {
      window.location.replace(returnUrl);
      return;
    }
    queryClient.invalidateQueries();
    const params = new URLSearchParams(window.location.search);
    const urlApp = params.get("app");
    const apps = operatorAppsQuery.data;
    const autoStartResolved =
      next.autoStartEnabled && next.autoStartApp && apps
        ? resolveRegistryOperatorAppId(next.autoStartApp, apps)
        : null;
    const autoStartKnown =
      Boolean(autoStartResolved)
      && Boolean(apps?.some((app) => app.appId === autoStartResolved));
    if (
      !isConfiguratorSession(next)
      && autoStartKnown
      && autoStartResolved
      && !urlApp
    ) {
      const url = new URL(window.location.href);
      url.searchParams.set("mode", "operator");
      url.searchParams.set("app", autoStartResolved);
      url.searchParams.delete("screen");
      url.searchParams.delete("dashboard");
      window.history.replaceState({}, "", url.toString());
      setAppMode("operator");
    } else if (params.get("mode") === "operator" || urlApp) {
      const url = new URL(window.location.href);
      url.searchParams.set("mode", "operator");
      if (urlApp) {
        url.searchParams.set("app", urlApp);
      }
      url.searchParams.delete("screen");
      window.history.replaceState({}, "", url.toString());
      setAppMode("operator");
    } else if (!isConfiguratorSession(next)) {
      const url = new URL(window.location.href);
      url.searchParams.set("mode", "operator");
      url.searchParams.delete("app");
      url.searchParams.delete("screen");
      window.history.replaceState({}, "", url.toString());
      setAppMode("operator");
    } else {
      setAppMode("admin");
    }
  };

  if (oidcBootstrapping || authBootstrapping) {
    return <AuthLoadingCard />;
  }

  if (!session?.token) {
    return <AuthLoginGate onLoggedIn={handleLoggedIn} />;
  }

  if (shouldOpenOperatorShell(session, appMode)) {
    return (
      <OperatorShellGate
        session={session}
        searchParams={searchParams}
        operatorApps={operatorAppsQuery.data}
        canConfigure={canConfigure}
        onSelectApp={selectOperatorApp}
        onSwitchAdmin={() => setAppMode("admin")}
        onLogout={() => void handleLogout()}
      />
    );
  }

  const shell = (
    <PropertyDraftContext.Provider value={drafts}>
    <div
      className={`admin-shell${isMobileLayout ? " admin-shell--mobile" : ""}${
        mountAgentChat && !isMobileLayout ? " admin-shell--with-fab" : ""
      }`}
      data-testid="admin-shell"
    >
      <a href="#main-content" className="skip-link">
        {t("shell:admin.skipToContent")}
      </a>
      {canConfigure && <AgentChatRunBootstrap enabled />}
      {mountAgentChat && (
        <>
          <AdminWorkspaceFocusSync
            workspaceTab={workspaceTab}
            selectedPath={selectedPath}
            activeEditor={activeEditor}
            showPropertiesEditor={showPropertiesEditor}
          />
          {!isMobileLayout && <AdminCopilotFab />}
        </>
      )}
      <CommandPalette
        open={commandPaletteOpen}
        onClose={() => setCommandPaletteOpen(false)}
        objects={objectList}
        canConfigure={canConfigure}
        isAdmin={isAdmin}
        onSelectPath={selectPathInExplorer}
        onOpenWorkspace={(tab) => setWorkspaceTab(tab)}
        onOpenDocs={() => requestDocLibrary("overview")}
        onCreate={
          canConfigure
            ? () => {
                setCreatePresetType(null);
                setCreateParentPath(selectedPath || "root.platform.devices");
                setShowCreate(true);
              }
            : undefined
        }
      />
      {isAdmin && (
        <PlatformCourseTutor
          active={course.active}
          expanded={course.expanded}
          view={course.view}
          setView={course.setView}
          modules={course.modules}
          currentModule={course.currentModule}
          stepIndex={course.stepIndex}
          completedCount={course.completedCount}
          completedModuleIds={course.progress.completedModules}
          onExpand={course.expand}
          onMinimize={course.minimize}
          onOpenModule={course.openModule}
          onSetStepIndex={course.setStepIndex}
          onCompleteModule={course.completeCurrentModule}
          onOpenPath={openPathFromCourse}
          onOpenWorkspace={(tab) => setWorkspaceTab(tab)}
          onOpenOperator={openOperatorFromCourse}
        />
      )}
      <PlatformDocViewer
        active={docViewer.active}
        expanded={docViewer.expanded}
        slug={docViewer.slug}
        onExpand={docViewer.expand}
        onMinimize={docViewer.minimize}
        onClose={docViewer.close}
      />
      <header className="topbar">
        <div className="brand">
          <span className="brand-mark">ISPF</span>
          <div>
            <strong>{t("shell:admin.title")}</strong>
            <span className="brand-sub">
              {session.displayName} · {primaryRole ?? t("common:empty.dash")}
              {info.data?.version ? ` · v${info.data.version}` : ""}
              {info.data?.springBootVersion ? ` · Boot ${info.data.springBootVersion}` : ""}
              {info.data?.javaVersion ? ` · Java ${info.data.javaVersion}` : ""}
            </span>
          </div>
        </div>
        <div className="topbar-actions">
          <Button
            id="admin-search-trigger"
            title={t("shell:commandPalette.openShortcut")}
            onClick={() => setCommandPaletteOpen(true)}
          >
            {t("shell:commandPalette.open")}
          </Button>
          <Button
            data-testid="admin-open-docs"
            title={t("shell:admin.openDocs")}
            onClick={() => requestDocLibrary("overview")}
          >
            {t("shell:admin.openDocs")}
          </Button>
          <ShellPreferences />
          <Button onClick={() => void handleLogout()}>
            {t("common:action.logout")}
          </Button>
        </div>
      </header>

      {isAdmin && <PlatformUpdateBanner />}

      <WorkspaceTabs
        tabs={(
          [
            {
              id: "explorer",
              label: t("shell:admin.tab.explorer"),
              active: workspaceTab === "explorer",
              testId: "workspace-tab-explorer",
              onClick: () => {
                setWorkspaceTab("explorer");
                if (isMobileLayout) {
                  setMobileExplorerPane("tree");
                }
              },
            },
            ...(isAdmin
              ? [
                  {
                    id: "system",
                    label: t("shell:admin.tab.system"),
                    active: workspaceTab === "system",
                    testId: "workspace-tab-system",
                    onClick: () => setWorkspaceTab("system"),
                  },
                ]
              : []),
            ...(canConfigure
              ? [
                  {
                    id: "ai-studio",
                    label: <AiStudioWorkspaceTabLabel />,
                    title: t("shell:admin.tab.aiStudio"),
                    active: workspaceTab === "ai-studio",
                    testId: "workspace-tab-ai-studio",
                    onClick: () => setWorkspaceTab("ai-studio"),
                  },
                ]
              : []),
            ...editorTabs.map((tab) => ({
              id: tab.id,
              label: tab.title,
              active: workspaceTab === tab.id,
              onClick: () => setWorkspaceTab(tab.id),
              onClose: () => closeEditor(tab.id),
            })),
          ] as WorkspaceTabItem[]
        )}
      />

      <AgentChatStatusBar
        workspaceTab={workspaceTab}
        onOpenAiStudio={() => setWorkspaceTab("ai-studio")}
      />

      <div
        className={`workspace${isMobileLayout && workspaceTab === "explorer" ? ` workspace-mobile workspace-mobile-${mobileExplorerPane}` : ""}`}
      >
        {showObjectTreeSidebar && (
          <aside className="sidebar" ref={sidebarRef}>
            <div className="sidebar-head">
              <div className="sidebar-head-title">
                <h3>{t("shell:admin.treeTitle")}</h3>
                {canConfigure && (
                  <Button
                    size="small"
                    type="primary"
                    aria-label={t("shell:admin.createChild")}
                    id="admin-create-trigger"
                    title={t("shell:admin.createChild")}
                    onClick={() => {
                      setCreatePresetType(null);
                      setCreateParentPath(selectedPath ?? "root");
                      setShowCreate(true);
                    }}
                  >
                    + {t("common:action.create")}
                  </Button>
                )}
              </div>
              <input
                type="search"
                placeholder={t("shell:admin.treeSearchPlaceholder")}
                title={t("shell:admin.treeSearchHint")}
                value={treeFilter}
                aria-label={t("shell:admin.treeSearchPlaceholder")}
                onChange={(e) => changeFilter(e.target.value)}
                onKeyDown={event => {
                  if (event.key === "Escape" && treeFilter) {
                    event.preventDefault();
                    changeFilter("");
                  }
                  if (event.key === "ArrowDown") {
                    event.preventDefault();
                    sidebarRef.current?.querySelector<HTMLElement>('[role="treeitem"]')?.focus();
                  }
                }}
                aria-describedby={treeSearchStatus ? "object-tree-search-hint" : undefined}
              />
            </div>
            {draftPaths.length > 0 && (
              <div className="tree-drafts">
                <label htmlFor="tree-drafts">{t("admin.drafts")}</label>
                <select
                  id="tree-drafts"
                  value=""
                  onChange={event => {
                    changeFilter("");
                    selectPathInExplorer(event.target.value);
                  }}
                >
                  <option value="" disabled>{t("admin.draftCount", { count: draftPaths.length })}</option>
                  {draftPaths.map(path => <option key={path} value={path}>{path}</option>)}
                </select>
              </div>
            )}
            {treeSearchStatus && (
              <p role="status" id="object-tree-search-hint" className="sidebar-msg">
                {treeSearchStatus}
              </p>
            )}
            {selectedKeys.size > 1 && (
              <div className="tree-selection">
                <span role="status">{t("admin.selected", { count: selectedKeys.size })}</span>
                <Button size="small" onClick={() => {
                  setSelectedKeys(new Set());
                  selectionAnchorRef.current = null;
                }}>{t("explorer:bulk.clearSelection")}</Button>
              </div>
            )}
            <div className="sidebar-body">
              {treeFilter.trim() && !tree.length && !objectSearch.isFetching && !objectSearch.isError && !treeLoadError && (
                <div className="tree-empty">
                  <p role="status">{t("common:empty.noMatches")}</p>
                  <Button onClick={() => changeFilter("")}>{t("system:table.clear")}</Button>
                </div>
              )}
              {treeLoadError && <p className="sidebar-msg error">{treeLoadError}</p>}
              {fullTreeSearch && objectSearch.isError && (
                <p className="sidebar-msg error">{t("shell:admin.treeSearchFailed")}</p>
              )}
              {!treeLoadError && objectList.length === 0 && (
                <p className="sidebar-msg">{t("shell:admin.treeLoading")}</p>
              )}
              {fullTreeSearch && objectSearch.isFetching && tree.length === 0 && (
                <p className="sidebar-msg">{t("shell:admin.treeLoading")}</p>
              )}
              {!treeLoadError && tree.length > 0 && (
                <ObjectTree
                  key={fullTreeSearch ? "search" : "browse"}
                  searching={fullTreeSearch}
                  nodes={tree}
                  objects={treeObjects}
                  selectedPath={selectedPath}
                  selectedKeys={selectedKeys}
                  onRowSelect={handleTreeRowSelect}
                  onOpenEditor={openTreeEditor}
                  onOpenOperatorApp={openOperatorAppFromPath}
                  canReorder={canConfigure && !treeFilter.trim()}
                  onReorder={handleTreeReorder}
                  onLoadChildren={fullTreeSearch ? undefined : handleTreeLoadChildren}
                  onVisibleRowKeysChange={setVisibleRowKeys}
                  liveUpdatesPausedPaths={liveUpdatesPausedPaths}
                  bulkActions={
                    canConfigure
                      ? {
                          visibleRowKeys,
                          selectedKeys,
                          objects: treeObjects,
                          onSelectionChange: setSelectedKeys,
                          onDeleted: (deleted) => {
                            const removed = (path: string) => deleted.some(parent => path === parent || path.startsWith(parent + "."));
                            if (selectedPath && removed(selectedPath)) setSelectedPath("root");
                            drafts.removeSubtrees(deleted);
                            void invalidateAll();
                          },
                          onMembersChanged: () => void invalidateAll(),
                          contextPath: selectedPath,
                          contextObjectType: selectedObject?.type,
                          onCreateChild: (parentPath) => {
                            setCreatePresetType(null);
                            setCreateParentPath(parentPath);
                            setShowCreate(true);
                          },
                          onCreateVisualGroup: (parentPath) => {
                            setCreatePresetType("VISUAL_GROUP");
                            setCreateParentPath(parentPath);
                            setShowCreate(true);
                          },
                        }
                      : undefined
                  }
                />
              )}
            </div>
          </aside>
        )}

        {showExplorerMain && (
          <main id="main-content" tabIndex={-1} className="main explorer-main" ref={explorerMainRef}>
            <Suspense fallback={<LazyFallback />}>
              <ExplorerView
                selectedPath={selectedPath}
                selectedObject={selectedObject}
                onOpenEditor={openEditor}
                onOpenOperatorApp={openOperatorAppFromPath}
                onDeleted={() => {
                  setSelectedPath("root");
                  void invalidateAll();
                  if (isMobileLayout) {
                    setMobileExplorerPane("tree");
                  }
                }}
                onSelectPath={selectPathInExplorer}
                canConfigure={canConfigure}
                isPlatformAdmin={isAdmin}
                canManageTenantSecurity={canManageSecurity}
                onCreateApplication={openCreateApplication}
                onCreateInFolder={(parentPath) => {
                  setCreatePresetType(null);
                  setCreateParentPath(parentPath);
                  setShowCreate(true);
                }}
                showBackToTree={isMobileLayout}
                onBackToTree={() => setMobileExplorerPane("tree")}
              />
            </Suspense>
          </main>
        )}

        {workspaceTab === "system" && isAdmin && (
          <Suspense fallback={<LazyFallback />}>
            <SystemView />
          </Suspense>
        )}

        {showAiStudio && (
          <main id="main-content" className="main ai-studio-main" tabIndex={-1}>
            <Suspense fallback={<LazyFallback />}>
              <AiStudioPanel />
            </Suspense>
          </main>
        )}

        {activeEditor && workspaceTab === activeEditor.id && !showPropertiesEditor && (
          <EditorWorkspace
            editor={activeEditor}
            canConfigure={canConfigure}
            dashboardSession={dashboardSessions[activeEditor.id]}
            onClose={closeEditor}
            onOpenProperties={setPropertiesTabPath}
            onSelectObjectPath={selectPathInExplorer}
            onOpenEditor={openEditor}
            onDashboardSessionChange={(tabId, next) => {
              setDashboardSessions((current) => ({ ...current, [tabId]: next }));
            }}
            onSelectBlueprintPath={(path) => {
              setSelectedPath(path);
              openEditor(path);
            }}
            explorerPath={selectedPath}
          />
        )}

        {activeEditor && workspaceTab === activeEditor.id && showPropertiesEditor && (
          <main id="main-content" tabIndex={-1} className="main editor-main">
            <ObjectPropertiesEditor
              key={activeEditor.path}
              path={activeEditor.path}
              canManage={canConfigure}
              canManageAcl={canManageSecurity}
              onSelectPath={selectPathInExplorer}
              onOpenEditor={() => setPropertiesTabPath(null)}
              onClose={() => {
                setPropertiesTabPath(null);
              }}
              onDeleted={() => {
                setSelectedPath("root");
                setPropertiesTabPath(null);
                closeEditor(activeEditor.id);
                void invalidateAll();
              }}
            />
          </main>
        )}
      </div>

      {showCreate && (
        <CreateObjectDialog
          parentPath={parentForCreate}
          presetType={createPresetType ?? undefined}
          onClose={() => {
            requestAnimationFrame(() => document.getElementById("admin-create-trigger")?.focus());
            setShowCreate(false);
            setCreateParentPath(null);
            setCreatePresetType(null);
          }}
          onCreated={(path) => {
            setShowCreate(false);
            setCreateParentPath(null);
            setCreatePresetType(null);
            void invalidateAll();
            setSelectedPath(path);
            const stayInExplorer =
              isOperatorAppChildPath(path) || path.startsWith(`${APPLICATIONS_ROOT}.`);
            if (!stayInExplorer) {
              openEditor(path);
            }
          }}
        />
      )}
    </div>
    </PropertyDraftContext.Provider>
  );

  if (!mountAgentChat) {
    return <AdminFocusProvider>{shell}</AdminFocusProvider>;
  }

  return (
    <AdminFocusProvider>
      <AgentChatProvider enabled>
        <AdminCopilotChatProvider enabled>{shell}</AdminCopilotChatProvider>
      </AgentChatProvider>
    </AdminFocusProvider>
  );
}
