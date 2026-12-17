import { Activity, useEffect, useRef, useMemo, useState, type ReactNode } from "react";
import { useTranslation } from "react-i18next";
import ClusterView from "./ClusterView";
import SystemMetricsView from "./SystemMetricsView";
import SystemSettingsView from "./SystemSettingsView";
import EventJournalPanel from "../operator/EventJournalPanel";
import FunctionInvokeJournalPanel from "../runtime/FunctionInvokeJournalPanel";
import BindingInvokeJournalPanel from "../runtime/BindingInvokeJournalPanel";
import PlatformBackupPanel from "./PlatformBackupPanel";
import AnalyticsFormulasPanel from "./AnalyticsFormulasPanel";
import PlatformChangeSetsPanel from "./PlatformChangeSetsPanel";
import PlatformSchedulesPanel from "./PlatformSchedulesPanel";
import SemanticExportPanel from "./SemanticExportPanel";
import SolutionCatalogPanel from "./SolutionCatalogPanel";
import { usePersistentTab } from "../../hooks/usePersistentTab";
import { usePublishAdminFocus } from "../../hooks/usePublishAdminFocus";
import type { AdminClientFocus } from "../../context/useAdminFocus";

type SystemTab =
  | "metrics"
  | "cluster"
  | "settings"
  | "solutions"
  | "formulas"
  | "events"
  | "functions"
  | "bindings"
  | "changeSets"
  | "schedules"
  | "semanticExport"
  | "backup";

const SYSTEM_TABS: readonly SystemTab[] = [
  "metrics", "cluster", "settings", "solutions", "formulas", "events", "functions", "bindings", "changeSets", "schedules", "semanticExport", "backup",
];

const SYSTEM_TAB_IDS = SYSTEM_TABS as readonly string[];

function DraftPanel({ active, children }: { active: boolean; children: ReactNode }) {
  const [visited, setVisited] = useState(active);
  if (!visited && !active) return null;
  if (!visited) setVisited(true);
  return <Activity mode={active ? "visible" : "hidden"}>{children}</Activity>;
}

export default function SystemView() {
  const { t } = useTranslation("system");
  const [tab, setTab] = usePersistentTab<SystemTab>("system", "metrics", SYSTEM_TABS, "section");

  const content = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (content.current) content.current.scrollTop = 0;
    const url = new URL(window.location.href);
    url.searchParams.set("section", tab);
    window.history.replaceState(window.history.state, "", url);
  }, [tab]);

  const systemFocus = useMemo((): AdminClientFocus => {
    const tabHints: Record<string, string> = {
      metrics: "Platform metrics overview/diagnostics — explain gauges, pools, replica pressure",
      cluster: "Cluster health nodes — explain status/profile, suggest recovery checks",
      settings: "Runtime settings — explain integrations and env/restart impact",
      solutions: "Solution marketplace/catalog — explain install/activation of apps and packs",
      formulas: "Analytics formulas — draft/adapt CEL formula expressions",
      events: "Event journal — diagnose fires, draft alerts/bindings from samples",
      functions: "Function invoke journal — debug scripts and propose retries",
      bindings: "Binding invoke journal — fix CEL rules from failed/changed samples",
      changeSets: "Change sets — draft ops JSON and explain apply/preview",
      schedules: "App schedules — draft interval invoke actions",
      semanticExport: "Haystack/Brick semantic export — choose rootPath/includePoints",
      backup: "Platform backup export/import JSON",
    };
    return {
      surface: "system",
      priority: 55,
      detail: {
        screenTitle: t("title"),
        systemTab: tab,
        availableSystemTabs: [...SYSTEM_TAB_IDS],
        screenHint: tabHints[tab] ?? `System console tab: ${tab}`,
        helpIntents: ["explainScreen", "gatherLiveData", "draftConfig", "createEntity"],
      },
    };
  }, [tab, t]);
  usePublishAdminFocus("system-view", systemFocus, true);

  return (
    <main className="main system-view" id="main-content" tabIndex={-1}>
      <nav className="system-nav" aria-label={t("tab.tabsAria")}>
        <h2>{t("title")}</h2>
        {SYSTEM_TABS.map((id) => (
          <button
            key={id}
            type="button"
            aria-current={tab === id ? "page" : undefined}
            onClick={() => setTab(id)}
          >
            {t(`tab.${id}`)}
          </button>
        ))}
        <select
          aria-label={t("tab.tabsAria")}
          value={tab}
          onChange={(event) => setTab(event.target.value as SystemTab)}
        >
          {SYSTEM_TABS.map((id) => <option key={id} value={id}>{t(`tab.${id}`)}</option>)}
        </select>
      </nav>
      <div ref={content} className="system-content">
        {["metrics", "cluster", "settings", "changeSets"].includes(tab) && (
          <h2>{t(`tab.${tab}`)}</h2>
        )}
        {tab === "metrics" && <SystemMetricsView embedded />}
        {tab === "cluster" && <ClusterView />}
        <DraftPanel active={tab === "settings"}><SystemSettingsView /></DraftPanel>
        {tab === "solutions" && <SolutionCatalogPanel />}
        {tab === "formulas" && <AnalyticsFormulasPanel />}
        {tab === "events" && (
          <EventJournalPanel limit={100} showFilters objectPathFilter="" publishAdminFocus />
        )}
        {tab === "functions" && <FunctionInvokeJournalPanel limit={100} showFilters publishAdminFocus />}
        {tab === "bindings" && <BindingInvokeJournalPanel limit={100} showFilters publishAdminFocus />}
        <DraftPanel active={tab === "changeSets"}><PlatformChangeSetsPanel /></DraftPanel>
        <DraftPanel active={tab === "schedules"}><PlatformSchedulesPanel /></DraftPanel>
        {tab === "semanticExport" && <SemanticExportPanel />}
        {tab === "backup" && <PlatformBackupPanel />}
      </div>
    </main>
  );
}
