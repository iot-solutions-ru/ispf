import { useTranslation } from "react-i18next";
import type { DeployHistoryEntry } from "../../api/applications";

const KNOWN_ACTOR_KINDS = new Set(["human_ui", "api_token", "ai_agent", "system", "unknown"]);

export default function DeployAuthorLabel({ entry }: { entry: DeployHistoryEntry }) {
  const { t } = useTranslation("platform");
  if (!entry.deployedBy && !entry.actorKind) {
    return <span className="op-muted deploy-history-author">{t("deploy.authorUnknown")}</span>;
  }
  const kind = entry.actorKind && KNOWN_ACTOR_KINDS.has(entry.actorKind) ? entry.actorKind : "unknown";
  const parts = [
    entry.deployedBy ? t("deploy.deployedBy", { user: entry.deployedBy }) : null,
    t(`deploy.actorKind.${kind}`),
  ].filter(Boolean);
  return <span className="op-muted deploy-history-author">{parts.join(" · ")}</span>;
}
