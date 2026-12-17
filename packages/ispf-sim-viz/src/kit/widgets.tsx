import { useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { SimViewer3D } from "../canvas3d/SimViewer3D";
import { delta, formatNumber, validateImportRows } from "./format";
import { translate, type SimLang } from "./i18n";
import type {
  CompareRow,
  GanttBar,
  ImportColumnRule,
  KpiSpec,
  NamedSeries,
  OccupancyRow,
  OptimisationTrial,
  ParamSpec,
  Pose,
  SceneLink,
  SceneNode,
  SceneZone,
  UnitRow,
} from "./types";

export function useSimT(lang: SimLang) {
  return (key: string) => translate(lang, key);
}

export function EmptyState({ title, detail }: { title: string; detail?: string }) {
  return <div className="sim-state"><div>{title}</div>{detail ? <div className="sim-muted">{detail}</div> : null}</div>;
}
export function LoadingState({ title }: { title: string }) {
  return <div className="sim-state" role="status">{title}</div>;
}
export function ErrorState({ title, detail, onRetry, retryLabel }: { title: string; detail?: string; onRetry?: () => void; retryLabel?: string }) {
  return (
    <div className="sim-state error" role="alert">
      <div>{title}</div>
      {detail ? <div>{detail}</div> : null}
      {onRetry ? <button type="button" onClick={onRetry}>{retryLabel}</button> : null}
    </div>
  );
}

export function KpiCard({ spec, lang }: { spec: KpiSpec; lang: SimLang }) {
  const t = useSimT(lang);
  const change = delta(spec.value, spec.base);
  const better = change == null ? "flat" : (spec.lowerIsBetter ? change < 0 : change > 0) ? "up" : change === 0 ? "flat" : "down";
  return (
    <article className="sim-card sim-kpi">
      <div className="label">{spec.label}</div>
      <div className="value">
        {formatNumber(spec.value, spec.digits ?? 0)}
        {spec.unit ? <span className="unit">{spec.unit}</span> : null}
      </div>
      {change != null ? (
        <div className={`sim-delta ${better}`}>
          {change > 0 ? "+" : ""}{formatNumber(change, spec.digits ?? 1)} {t("kpi.delta")}
        </div>
      ) : null}
    </article>
  );
}

export function KpiGrid({ items, lang }: { items: KpiSpec[]; lang: SimLang }) {
  if (!items.length) return <EmptyState title={translate(lang, "state.empty")} />;
  return <div className="sim-kpi-grid">{items.map((item) => <KpiCard key={item.id} spec={item} lang={lang} />)}</div>;
}

export function RunControls({
  lang, seed, horizon, speed, progress, paused, busy, onSeed, onHorizon, onSpeed, onRun, onTogglePause,
}: {
  lang: SimLang;
  seed: number;
  horizon: number;
  speed: number;
  progress: number;
  paused?: boolean;
  busy?: boolean;
  onSeed: (value: number) => void;
  onHorizon: (value: number) => void;
  onSpeed: (value: number) => void;
  onRun: () => void;
  onTogglePause: () => void;
}) {
  const t = useSimT(lang);
  return (
    <div className="sim-panel">
      <div className="sim-row">
        <button type="button" className="primary" onClick={onRun} disabled={busy}>{t("run.run")}</button>
        <button type="button" onClick={onTogglePause}>{paused ? t("run.resume") : t("run.pause")}</button>
        <label>{t("run.seed")} <input type="number" value={seed} onChange={(e) => onSeed(Number(e.target.value))} /></label>
        <label>{t("run.horizon")} <input type="number" min={1} value={horizon} onChange={(e) => onHorizon(Number(e.target.value))} /> {t("run.minutes")}</label>
        <label>{t("run.speed")}
          <select value={speed} onChange={(e) => onSpeed(Number(e.target.value))}>
            {[1, 2, 5, 10].map((n) => <option key={n} value={n}>×{n}</option>)}
          </select>
        </label>
      </div>
      <div style={{ marginTop: 8 }}>
        <div className="sim-muted">{t("run.progress")} {Math.round(progress * 100)}%</div>
        <div className="sim-bar" aria-valuenow={Math.round(progress * 100)}><span style={{ width: `${Math.max(0, Math.min(1, progress)) * 100}%` }} /></div>
      </div>
    </div>
  );
}

export function ParameterEditor({
  lang, specs, values, base, onChange,
}: {
  lang: SimLang;
  specs: ParamSpec[];
  values: Record<string, number>;
  base: Record<string, number>;
  onChange: (name: string, value: number) => void;
}) {
  const t = useSimT(lang);
  const groups = useMemo(() => {
    const order: string[] = [];
    for (const spec of specs) if (!order.includes(spec.group)) order.push(spec.group);
    return order;
  }, [specs]);
  return (
    <div className="sim-grid">
      {groups.map((group) => (
        <section key={group} className="sim-panel">
          <h3 className="sim-h">{group}</h3>
          <table className="sim-table">
            <thead><tr><th>{t("param.group")}</th><th></th><th>{t("param.base")}</th></tr></thead>
            <tbody>
              {specs.filter((spec) => spec.group === group).map((spec) => {
                const value = values[spec.name] ?? spec.default;
                const origin = base[spec.name] ?? spec.default;
                const dirty = value !== origin;
                return (
                  <tr key={spec.name}>
                    <td>{spec.label}{spec.unit ? <span className="sim-muted">, {spec.unit}</span> : null}{dirty ? <span className="sim-tag warn">{t("param.diff")}</span> : null}</td>
                    <td>
                      <input type="number" min={spec.min} max={spec.max} step={spec.step ?? 1} value={value}
                        onChange={(e) => onChange(spec.name, Number(e.target.value))} />
                    </td>
                    <td className="sim-muted">{formatNumber(origin, spec.step && spec.step < 1 ? 2 : 0)}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </section>
      ))}
    </div>
  );
}

function polyline(points: { t: number; y: number }[], width: number, height: number, minT: number, maxT: number, minY: number, maxY: number) {
  if (!points.length || maxT === minT || maxY === minY) return "";
  return points.map((point, index) => {
    const x = ((point.t - minT) / (maxT - minT)) * (width - 16) + 8;
    const y = height - 8 - ((point.y - minY) / (maxY - minY)) * (height - 16);
    return `${index === 0 ? "M" : "L"}${x.toFixed(1)},${y.toFixed(1)}`;
  }).join(" ");
}

export function TimeSeriesChart({ lang, series, height = 180 }: { lang: SimLang; series: NamedSeries[]; height?: number }) {
  const t = useSimT(lang);
  if (!series.some((item) => item.points.length)) return <EmptyState title={t("state.empty")} />;
  const all = series.flatMap((item) => item.points);
  const minT = Math.min(...all.map((p) => p.t));
  const maxT = Math.max(...all.map((p) => p.t));
  const minY = Math.min(...all.map((p) => p.y));
  const maxY = Math.max(...all.map((p) => p.y));
  const colors = ["var(--accent)", "var(--success)", "var(--warn)", "var(--danger)"];
  return (
    <div className="sim-panel">
      <svg viewBox="0 0 360 180" role="img" aria-label={t("chart.value")} style={{ width: "100%", height }}>
        <path d={polyline([{ t: minT, y: minY }, { t: maxT, y: minY }], 360, 180, minT, maxT, minY, maxY)} stroke="var(--chart-grid-stroke)" fill="none" />
        {series.map((item, index) => (
          <path key={item.id} d={polyline(item.points, 360, 180, minT, maxT, minY, maxY)} fill="none" stroke={item.color ?? colors[index % colors.length]} strokeWidth="2" />
        ))}
      </svg>
      <div className="sim-legend">{series.map((item, index) => <span key={item.id}><i className="sim-dot" style={{ background: item.color ?? colors[index % colors.length] }} />{item.label}</span>)}</div>
    </div>
  );
}

export function GanttChart({ lang, bars, lanes }: { lang: SimLang; bars: GanttBar[]; lanes?: string[] }) {
  const t = useSimT(lang);
  const laneIds = lanes ?? [...new Set(bars.map((bar) => bar.lane))];
  if (!bars.length) return <EmptyState title={t("state.empty")} />;
  const min = Math.min(...bars.map((bar) => bar.start));
  const max = Math.max(...bars.map((bar) => bar.end), min + 1);
  const span = max - min;
  return (
    <div className="sim-panel">
      {laneIds.map((lane) => (
        <div key={lane} style={{ display: "grid", gridTemplateColumns: "120px 1fr", gap: 8, marginBottom: 6 }}>
          <div className="sim-muted">{lane}</div>
          <div style={{ position: "relative", height: 22, background: "var(--bg)", borderRadius: 4 }}>
            {bars.filter((bar) => bar.lane === lane).map((bar) => (
              <div key={`${bar.lane}-${bar.label}-${bar.start}`} title={bar.label} style={{
                position: "absolute",
                left: `${((bar.start - min) / span) * 100}%`,
                width: `${Math.max(1, ((bar.end - bar.start) / span) * 100)}%`,
                top: 3, height: 16, borderRadius: 3,
                background: bar.kind === "break" ? "var(--warn)" : bar.kind === "weather" ? "var(--danger)" : "var(--accent)",
              }} />
            ))}
          </div>
        </div>
      ))}
      <div className="sim-muted">{t("gantt.lane")}: {formatNumber(min, 0)}–{formatNumber(max, 0)}</div>
    </div>
  );
}

export function UnitTable({ lang, rows, selectedId, onSelect }: { lang: SimLang; rows: UnitRow[]; selectedId?: string; onSelect?: (id: string) => void }) {
  const t = useSimT(lang);
  if (!rows.length) return <EmptyState title={t("state.empty")} />;
  return (
    <table className="sim-table">
      <thead>
        <tr><th>ID</th><th>{t("unit.table")}</th><th>{t("unit.crew")}</th><th>{t("unit.util")}</th><th>{t("unit.motor")}</th></tr>
      </thead>
      <tbody>
        {rows.map((row) => (
          <tr key={row.id} className={row.id === selectedId ? "selected" : ""} onClick={() => onSelect?.(row.id)}>
            <td>{row.id}</td>
            <td>{row.model || row.type}<div className="sim-muted">{row.pool}</div></td>
            <td>{row.crew || "—"}</td>
            <td>{formatNumber((row.utilisation ?? 0) * 100, 0)}%</td>
            <td>{formatNumber(row.motorHours ?? 0, 1)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

export function UnitPassport({ lang, unit }: { lang: SimLang; unit: UnitRow | null }) {
  const t = useSimT(lang);
  if (!unit) return <EmptyState title={t("unit.passport")} />;
  return (
    <article className="sim-panel">
      <h3 className="sim-h">{t("unit.passport")}: {unit.id}</h3>
      <div>{unit.model} · {unit.type}</div>
      <div className="sim-muted">{t("unit.crew")}: {unit.crew || "—"} · {unit.shift || "—"}</div>
      <div>{t("unit.attachments")}: {(unit.attachments ?? []).join(", ") || "—"} ({unit.attachmentCapacity ?? 0})</div>
      <div>{t("unit.util")} {formatNumber((unit.utilisation ?? 0) * 100, 1)}% · {t("unit.motor")} {formatNumber(unit.motorHours ?? 0, 2)}</div>
      <span className={unit.busy ? "sim-tag warn" : "sim-tag ok"}>{unit.busy ? t("unit.busy") : t("unit.idle")}</span>
    </article>
  );
}

export function OccupancyView({ lang, rows }: { lang: SimLang; rows: OccupancyRow[] }) {
  const t = useSimT(lang);
  if (!rows.length) return <EmptyState title={t("state.empty")} />;
  return (
    <div className="sim-panel">
      <h3 className="sim-h">{t("occ.title")}</h3>
      {rows.map((row) => {
        const ratio = row.capacity > 0 ? row.level / row.capacity : 0;
        return (
          <div key={row.id} style={{ marginBottom: 8 }}>
            <div className="sim-row" style={{ justifyContent: "space-between" }}>
              <span>{row.label}</span>
              <span className="sim-muted">{formatNumber(row.level, 0)} / {formatNumber(row.capacity, 0)} {row.unit ?? ""}</span>
            </div>
            <div className="sim-bar"><span style={{ width: `${Math.max(0, Math.min(1, ratio)) * 100}%`, background: ratio > 0.9 ? "var(--danger)" : "var(--accent)" }} /></div>
          </div>
        );
      })}
    </div>
  );
}

export function CompareTable({ lang, scenarios, rows }: { lang: SimLang; scenarios: { id: string; label: string }[]; rows: CompareRow[] }) {
  const t = useSimT(lang);
  if (!rows.length) return <EmptyState title={t("state.empty")} />;
  return (
    <div className="sim-panel" style={{ overflowX: "auto" }}>
      <h3 className="sim-h">{t("compare.title")}</h3>
      <table className="sim-table">
        <thead>
          <tr><th></th>{scenarios.map((scenario) => <th key={scenario.id}>{scenario.label}</th>)}</tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={row.metric}>
              <td>{row.metric}{row.unit ? <span className="sim-muted">, {row.unit}</span> : null}</td>
              {scenarios.map((scenario) => {
                const cell = row.values.find((value) => value.scenarioId === scenario.id);
                return (
                  <td key={scenario.id}>
                    {formatNumber(cell?.value ?? null, 1)}
                    {cell?.low != null && cell.high != null ? (
                      <div className="sim-muted">{t("compare.ci")} {formatNumber(cell.low, 1)}–{formatNumber(cell.high, 1)}</div>
                    ) : null}
                  </td>
                );
              })}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function OptimisationResults({ lang, trials }: { lang: SimLang; trials: OptimisationTrial[] }) {
  const t = useSimT(lang);
  if (!trials.length) return <EmptyState title={t("state.empty")} />;
  const best = trials.filter((trial) => trial.meetsTarget).sort((a, b) => a.score - b.score)[0];
  return (
    <div className="sim-panel">
      <h3 className="sim-h">{t("opt.title")}</h3>
      {best ? <p>{t("opt.sufficient")}: <strong>{best.label}</strong> ({formatNumber(best.score, 1)})</p> : <p>{t("opt.short")}</p>}
      <table className="sim-table">
        <tbody>
          {trials.map((trial) => (
            <tr key={trial.id}>
              <td>{trial.label}</td>
              <td>{formatNumber(trial.score, 1)} / {formatNumber(trial.target, 1)}</td>
              <td><span className={trial.meetsTarget ? "sim-tag ok" : "sim-tag warn"}>{trial.meetsTarget ? "OK" : t("opt.short")}</span></td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function ImportWizard({
  lang, rules, onApply,
}: {
  lang: SimLang;
  rules: ImportColumnRule[];
  onApply?: (rows: Record<string, string>[]) => void;
}) {
  const t = useSimT(lang);
  const [text, setText] = useState("id,qty\nA,10\nB,\n");
  const [renameFrom, setRenameFrom] = useState("");
  const [renameTo, setRenameTo] = useState("");
  const parsed = useMemo(() => parseCsv(text), [text]);
  const renamed = useMemo(() => {
    if (!renameFrom || !renameTo) return parsed;
    return parsed.map((row) => {
      const copy = { ...row };
      if (renameFrom in copy) {
        copy[renameTo] = copy[renameFrom];
        delete copy[renameFrom];
      }
      return copy;
    });
  }, [parsed, renameFrom, renameTo]);
  const issues = validateImportRows(renamed, rules);
  return (
    <div className="sim-panel">
      <h3 className="sim-h">{t("import.title")}</h3>
      <textarea value={text} onChange={(e) => setText(e.target.value)} rows={5} style={{ width: "100%" }} />
      <div className="sim-row" style={{ marginTop: 8 }}>
        <label>{t("import.map")} <input value={renameFrom} placeholder="from" onChange={(e) => setRenameFrom(e.target.value)} /></label>
        <input value={renameTo} placeholder="to" onChange={(e) => setRenameTo(e.target.value)} />
      </div>
      <div className="sim-muted">{renamed.length} rows</div>
      {issues.length ? (
        <ul className="sim-issues">{issues.slice(0, 8).map((issue, index) => (
          <li key={index}>{t("import.errors")} {issue.row} / {issue.column}: {issue.message}</li>
        ))}</ul>
      ) : null}
      <button type="button" className="primary" disabled={issues.length > 0} onClick={() => onApply?.(renamed)}>{t("import.apply")}</button>
    </div>
  );
}

function parseCsv(text: string): Record<string, string>[] {
  const lines = text.split(/\r?\n/).filter((line) => line.trim().length);
  if (!lines.length) return [];
  const header = lines[0].split(",").map((cell) => cell.trim());
  return lines.slice(1).map((line) => {
    const cells = line.split(",");
    const row: Record<string, string> = {};
    header.forEach((name, index) => { row[name] = (cells[index] ?? "").trim(); });
    return row;
  });
}

export function ExportDialog({
  lang, open, onClose, onExcel, onJson,
}: {
  lang: SimLang;
  open: boolean;
  onClose: () => void;
  onExcel?: () => void;
  onJson?: () => void;
}) {
  const t = useSimT(lang);
  if (!open) return null;
  return (
    <div className="sim-dialog-back" role="presentation" onClick={onClose}>
      <div className="sim-panel sim-dialog" role="dialog" aria-label={t("export.title")} onClick={(e) => e.stopPropagation()}>
        <h3 className="sim-h">{t("export.title")}</h3>
        <div className="sim-row">
          <button type="button" className="primary" onClick={onExcel}>{t("export.excel")}</button>
          <button type="button" onClick={onJson}>{t("export.json")}</button>
          <button type="button" onClick={onClose}>{t("export.close")}</button>
        </div>
      </div>
    </div>
  );
}

const STATUS: Record<string, string> = { ok: "var(--success)", warn: "var(--warn)", alarm: "var(--danger)", idle: "var(--text-muted)" };

export function LayoutScene2D({
  lang, zones, nodes, links, poses, timeLabel, legend,
}: {
  lang: SimLang;
  zones: SceneZone[];
  nodes: SceneNode[];
  links: SceneLink[];
  poses?: Pose[];
  timeLabel?: string;
  legend?: { kind: string; label: string; color: string }[];
}) {
  const t = useSimT(lang);
  const byId = new Map(nodes.map((node) => [node.id, node]));
  return (
    <div className="sim-panel">
      <div className="sim-row" style={{ justifyContent: "space-between" }}>
        <h3 className="sim-h">{t("scene.2d")}</h3>
        <span className="sim-muted">{t("scene.timeline")}: {timeLabel ?? "—"}</span>
      </div>
      <div className="sim-scene">
        <svg viewBox="0 0 100 70">
          {zones.map((zone) => (
            <g key={zone.id}>
              <rect x={zone.x} y={zone.y} width={zone.w} height={zone.h} rx="1.2" fill="var(--bg-muted, var(--surface-2))" stroke="var(--border)" />
              <text x={zone.x + 1} y={zone.y + 3.2} fontSize="2.2" fill="var(--text-muted)">{zone.label}</text>
            </g>
          ))}
          {links.map((link) => {
            const a = byId.get(link.from);
            const b = byId.get(link.to);
            if (!a || !b) return null;
            return <line key={`${link.from}-${link.to}`} x1={a.x} y1={a.y} x2={b.x} y2={b.y} stroke="var(--network-edge-color, var(--border))" strokeWidth="0.4" />;
          })}
          {nodes.map((node) => (
            <g key={node.id}>
              <circle cx={node.x} cy={node.y} r="1.6" fill={STATUS[node.status ?? "ok"]} />
              <text x={node.x + 2} y={node.y + 0.8} fontSize="2.1" fill="var(--text)">{node.label}</text>
            </g>
          ))}
          {(poses ?? []).map((pose) => (
            <rect key={pose.id} x={pose.x} y={pose.y} width="1.4" height="1.4" fill="var(--accent)" />
          ))}
        </svg>
      </div>
      <div className="sim-legend" style={{ marginTop: 8 }}>
        <span>{t("scene.legend")}</span>
        {(legend ?? []).map((item) => <span key={item.kind}><i className="sim-dot" style={{ background: item.color }} />{item.label}</span>)}
      </div>
    </div>
  );
}

export function Viewer3DFrame({ lang, poses }: { lang: SimLang; poses: Pose[] }) {
  const t = useSimT(lang);
  const host = useRef<HTMLDivElement>(null);
  const viewer = useRef<SimViewer3D | null>(null);
  useEffect(() => {
    if (!host.current) return;
    const next = new SimViewer3D();
    viewer.current = next;
    next.create(host.current);
    return () => {
      next.dispose();
      viewer.current = null;
    };
  }, []);
  useEffect(() => {
    viewer.current?.setEntities(poses.map((pose) => ({ id: pose.id, x: pose.x, y: pose.z ?? 0, z: pose.y })));
  }, [poses]);
  return (
    <div className="sim-panel">
      <h3 className="sim-h">{t("scene.3d")}</h3>
      <div ref={host} className="sim-3d" />
    </div>
  );
}

export function KitFrame({ children }: { children: ReactNode }) {
  return <div className="sim-kit">{children}</div>;
}
