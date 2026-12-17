import { useTranslation } from "react-i18next";
import type { ReportColumn } from "../../api/reports";
import { changeSummary, operations, readLayout, validRule } from "./reportLayout";
import type { Operation, Rule } from "./reportLayout";

interface Props {
  layout: string;
  columns: ReportColumn[];
  onChange: (layout: string) => void;
}

export default function ReportLayoutEditor({ layout, columns, onChange }: Props) {
  const { t } = useTranslation("report");
  const parsed = readLayout(layout);
  if (!parsed) return <p className="hint full">{t("design.legacy")}</p>;
  const { base, rule } = parsed;
  const fields = columns.filter(col => col.field.trim());
  const choices = fields.map((col, i) => <option key={i} value={col.field.trim()}>
    {col.label || col.field} ({col.field})
  </option>);
  function update(patch: Partial<Rule>) {
    if (rule) onChange(changeSummary(base, { ...rule, ...patch }));
  }
  function metric(operation: Operation, field: string) {
    const name = fields.find(col => col.field.trim() === field)?.label ?? field;
    return t("design." + operation) + (operation === "count" ? "" : " · " + name);
  }
  return <section className="full report-layout">
    <label className="report-layout-switch">
      <input type="checkbox" checked={!!rule} onChange={event => onChange(changeSummary(base,
        event.target.checked ? { group: "", field: "", operation: "count", decimals: 2,
          label: t("design.count"), totalLabel: t("design.total") } : undefined))} />
      {t("design.summary")}
    </label>
    {rule && <>
      <div className="report-layout-fields">
        <label>{t("design.group")}
          <select value={rule.group} onChange={e => update({ group: e.target.value })}>
            <option value="">{t("design.all")}</option>
            {rule.group && !fields.some(c => c.field.trim() === rule.group) &&
              <option value={rule.group} disabled>{rule.group} ⚠</option>}
            {choices}
          </select>
        </label>
        <label>{t("design.operation")}
          <select value={rule.operation} onChange={e => {
            const operation = e.target.value as Operation;
            const field = rule.field || fields.at(-1)?.field.trim() || "";
            update({ operation, field, label: metric(operation, field) });
          }}>
            {operations.map(op => <option key={op} value={op}>{t("design." + op)}</option>)}
          </select>
        </label>
        {rule.operation !== "count" && <>
          <label>{t("design.field")}
            <select value={rule.field} onChange={e =>
              update({ field: e.target.value, label: metric(rule.operation, e.target.value) })}>
              {!fields.some(c => c.field.trim() === rule.field) &&
                <option value={rule.field} disabled>{rule.field || "—"} ⚠</option>}
              {choices}
            </select>
          </label>
          <label>{t("design.decimals")}
            <select value={rule.decimals} onChange={e => update({ decimals: Number(e.target.value) })}>
              {[0, 1, 2, 3, 4, 5, 6].map(n => <option key={n}>{n}</option>)}
            </select>
          </label>
        </>}
        <label>{t("design.label")}<input value={rule.label} onChange={e => update({ label: e.target.value })} /></label>
        <label>{t("design.totalLabel")}<input value={rule.totalLabel} onChange={e => update({ totalLabel: e.target.value })} /></label>
      </div>
      {!validRule(rule, columns) && <div className="banner warning" role="alert">{t("design.invalid")}</div>}
      <p className="hint">{t("design.hint")}</p>
    </>}
    <div className="report-layout-strip" aria-label={t("columns.title")}>
      {columns.map((col, index) => <span key={index}>{col.label || col.field || "—"}</span>)}
    </div>
  </section>;
}
