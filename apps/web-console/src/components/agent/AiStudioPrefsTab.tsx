import { Button, Checkbox, Input, Popconfirm } from "antd";
import { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import { useAgentChat } from "../../context/useAgentChat";
import { loadAiStudioPrefs, saveAiStudioPrefs } from "../../utils/agent/agentChatStorage";
import type { AiStudioPrefs } from "../../utils/agent/agentChatStorage";

export default function AiStudioPrefsTab() {
  const { t } = useTranslation(["ai", "common"]);
  const { chatIndex, clearLocalChatIndex, defaultRootPath, isPending } = useAgentChat();
  const [prefs, setPrefs] = useState<AiStudioPrefs>(() => loadAiStudioPrefs());
  const [savedHint, setSavedHint] = useState<string | null>(null);

  useEffect(() => {
    if (!savedHint) {
      return;
    }
    const timer = window.setTimeout(() => setSavedHint(null), 2500);
    return () => window.clearTimeout(timer);
  }, [savedHint]);

  const updatePrefs = (patch: Partial<AiStudioPrefs>) => {
    const next = { ...loadAiStudioPrefs(), ...patch };
    setPrefs(current => ({ ...current, ...patch }));
    saveAiStudioPrefs(next);
    setSavedHint(t("common:action.saved"));
  };

  return (
    <div className="ai-studio-prefs">
      <header className="ai-studio-prefs-intro">
        <h4>{t("prefs.title")}</h4>
        <p className="op-muted">{t("prefs.subtitle")}</p>
      </header>

      <section className="ai-studio-prefs-card">
        <h5>{t("settings.agentBehavior")}</h5>
        <div className="ai-studio-prefs-fields">
          <label className="ai-studio-prefs-field">
            <span>{t("settings.defaultRootPath")}</span>
            <Input
              value={prefs.defaultRootPath}
              onChange={(e) => updatePrefs({ defaultRootPath: e.target.value })}
              placeholder="root"
            />
          </label>
          <label className="ai-studio-prefs-field">
            <span>{t("settings.defaultAppId")}</span>
            <Input
              value={prefs.defaultAppId}
              onChange={(e) => updatePrefs({ defaultAppId: e.target.value })}
            />
          </label>
          <Checkbox className="studio-restore" checked={prefs.restoreLastChat}
            onChange={e => updatePrefs({ restoreLastChat: e.target.checked })}>
            {t("settings.restoreLastChat")}
          </Checkbox>
        </div>
        <p className="hint ai-studio-prefs-hint">
          {t("settings.activeRootHint", { path: defaultRootPath })}{" "}
          {t("settings.persistenceHint")}
        </p>
        {savedHint && <p role="status" className="hint success">{savedHint}</p>}
      </section>

      <section className="ai-studio-prefs-card ai-studio-prefs-card--danger-zone">
        <div className="ai-studio-prefs-card-head">
          <div>
            <h5>{t("settings.localSessions")}</h5>
            <p className="op-muted">{t("settings.chatCountHint", { count: chatIndex.chats.length })}</p>
          </div>
          <span className="ai-studio-session-count">{chatIndex.chats.length}</span>
        </div>
        <Popconfirm title={t("settings.clearLocalChats")} description={t("settings.clearConfirm")}
          onConfirm={() => clearLocalChatIndex()} disabled={isPending || !chatIndex.chats.length}>
          <Button danger disabled={isPending || !chatIndex.chats.length}>{t("settings.clearLocalChats")}</Button>
        </Popconfirm>
      </section>
    </div>
  );
}
