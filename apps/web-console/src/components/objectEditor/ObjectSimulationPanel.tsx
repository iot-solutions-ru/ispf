import { useTranslation } from "react-i18next";

type Props = {
  path: string;
  objectType?: string;
  templateId?: string | null;
  onOpenEditor?: () => void;
};

/**
 * Inspector tab for twin / sim context hosts (CUSTOM hubs, INSTANCE twins, SIM_MODEL).
 */
export default function ObjectSimulationPanel({
  path,
  objectType,
  templateId,
  onOpenEditor,
}: Props) {
  const { t } = useTranslation("inspector");
  const isSimModel = objectType === "SIM_MODEL";

  return (
    <section className="inspector-section">
      <h3>{t("simulation.title")}</h3>
      <p className="hint">{t("simulation.hint")}</p>
      <dl className="inspector-dl">
        <div>
          <dt>{t("simulation.objectPath")}</dt>
          <dd>
            <code>{path}</code>
          </dd>
        </div>
        <div>
          <dt>{t("simulation.objectType")}</dt>
          <dd>{objectType || "—"}</dd>
        </div>
        <div>
          <dt>{t("simulation.templateId")}</dt>
          <dd>{templateId || "—"}</dd>
        </div>
      </dl>
      {isSimModel ? (
        <div style={{ marginTop: 12, display: "flex", flexDirection: "column", gap: 8 }}>
          <p className="hint">{t("simulation.modelEditorHint")}</p>
          {onOpenEditor ? (
            <button type="button" className="btn btn-secondary" onClick={onOpenEditor}>
              {t("simulation.openModelEditor")}
            </button>
          ) : (
            <p className="hint">{t("simulation.openEditorUnavailable")}</p>
          )}
        </div>
      ) : (
        <p className="hint" style={{ marginTop: 12 }}>
          {t("simulation.twinHostHint")}
        </p>
      )}
    </section>
  );
}
