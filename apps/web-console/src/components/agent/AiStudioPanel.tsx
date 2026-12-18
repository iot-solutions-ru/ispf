import { Tabs } from "antd";
import { CommentOutlined, DeploymentUnitOutlined, ExperimentOutlined, HeartOutlined, SettingOutlined } from "@ant-design/icons";
import { useEffect, useMemo, useState, type ReactNode } from "react";
import { useTranslation } from "react-i18next";
import AiStudioModelsTab from "./AiStudioModelsTab";
import AiAgentChat from "./AiAgentChat";
import AiStudioBundleTab from "./AiStudioBundleTab";
import { defaultBundleManifest } from "./aiStudioBundleDefaults";
import AiStudioPrefsTab from "./AiStudioPrefsTab";
import AiStudioStatusTab from "./AiStudioStatusTab";
import { useAgentRunStatus } from "../../utils/agent/agentRunStatus";
import { loadAiStudioPrefs, saveAiStudioPrefs } from "../../utils/agent/agentChatStorage";
import { usePublishAdminFocus } from "../../hooks/usePublishAdminFocus";
import type { AdminClientFocus } from "../../context/useAdminFocus";

export type StudioMode = "agent" | "models" | "bundle" | "status" | "prefs";

const STUDIO_TABS: StudioMode[] = ["agent", "models", "bundle", "status", "prefs"];

export default function AiStudioPanel() {
  const { t } = useTranslation("ai");
  const { isPending } = useAgentRunStatus();
  const [mode, setMode] = useState<StudioMode>(() =>
    new URLSearchParams(location.search).get("studio") === "models" ? "models" : loadAiStudioPrefs().lastTab
  );
  const [appId, setAppId] = useState(() => loadAiStudioPrefs().defaultAppId);
  const [prompt, setPrompt] = useState(() => t("bundle.examplePrompt"));
  const [manifestText, setManifestText] = useState(defaultBundleManifest);
  const [validationText, setValidationText] = useState<string | null>(null);
  const [dryRunText, setDryRunText] = useState<string | null>(null);

  const backgroundBusy = isPending;

  useEffect(() => {
    const prefs = loadAiStudioPrefs();
    saveAiStudioPrefs({ ...prefs, lastTab: mode });
  }, [mode]);

  const studioFocus = useMemo((): AdminClientFocus => {
    return {
      surface: "ai-studio",
      priority: 60,
      detail: {
        screenTitle: "AI Studio (Platform Studio)",
        studioTab: mode,
        availableStudioTabs: STUDIO_TABS,
        screenHint:
          mode === "agent"
            ? "Build/plan agent chat for creating solutions (separate from Admin Copilot)"
            : mode === "models"
              ? "Design simulation models, scenarios and enterprise change proposals"
              : mode === "bundle"
                ? "Bundle/manifest generation and validation"
                : mode === "status"
                  ? "LLM provider status, context pack, agent tools catalog"
                  : "Local AI Studio preferences and chat index",
      },
    };
  }, [mode]);
  usePublishAdminFocus("ai-studio-panel", studioFocus, true);

  const content: Record<StudioMode, ReactNode> = {
    agent: <AiAgentChat onStatus={() => setMode("status")} />,
    models: <AiStudioModelsTab />,
    bundle: (
      <AiStudioBundleTab
        appId={appId}
        setAppId={setAppId}
        prompt={prompt}
        setPrompt={setPrompt}
        manifestText={manifestText}
        setManifestText={setManifestText}
        validationText={validationText}
        setValidationText={setValidationText}
        dryRunText={dryRunText}
        setDryRunText={setDryRunText}
      />
    ),
    status: <AiStudioStatusTab />,
    prefs: <AiStudioPrefsTab />,
  };
  const icons: Record<StudioMode, ReactNode> = {
    agent: <CommentOutlined aria-hidden />,
    models: <ExperimentOutlined aria-hidden />,
    bundle: <DeploymentUnitOutlined aria-hidden />,
    status: <HeartOutlined aria-hidden />,
    prefs: <SettingOutlined aria-hidden />,
  };

  return (
    <section className="ai-studio-panel" aria-label={t("studio.title")}>
      {backgroundBusy && mode !== "agent" && (
        <div className="ai-studio-background-hint" role="status">
          <span className="ai-agent-status-bar-pulse" aria-hidden />
          {t("studio.backgroundBusy")}
        </div>
      )}
      <Tabs
        className="ai-studio-tabs"
        activeKey={mode}
        onChange={(key) => setMode(key as StudioMode)}
        aria-label={t("studio.sectionsAria")}
        items={STUDIO_TABS.map((tab) => ({
          key: tab,
          icon: icons[tab],
          label: (
            <>
              {t(`studio.tab.${tab}`)}
              {tab === "agent" && backgroundBusy && (
                <span className="tab-pending-dot" title={t("agent.pendingTitle")} />
              )}
            </>
          ),
          children: <div className="ai-studio-body">{content[tab]}</div>,
        }))}
      />
    </section>
  );
}
