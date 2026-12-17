import type { ReportSummary } from "../../api/reports";
import { highlighted, kpiData, trendData, type PageBlock } from "./reportPage";

export function ReportKpi({ block, count, summary }: { block: PageBlock; count: number; summary?: ReportSummary }) {
  const data = kpiData(block, count, summary);
  return data && <div className={"rp-card" + (highlighted(block, data.value) ? " rp-alert" : "")}>
    <span>{data.label}</span><strong>{data.value}</strong>
  </div>;
}

export function ReportTrend({ block, summary, hint }: { block: PageBlock; summary?: ReportSummary; hint: string }) {
  const data = trendData(block, summary);
  if (!data) return <span className="hint">{hint}</span>;
  return <div className="rp-plot"><strong>{data.title}</strong>
    <svg viewBox="0 0 620 200" role="img" aria-label={data.title}>
      {[20, 90, 160].map(y => <path key={y} d={"M100 " + y + "h500"} stroke="currentColor" opacity=".16" />)}
      <text x="92" y="25" textAnchor="end">{data.max}</text>
      <text x="92" y="165" textAnchor="end">{data.min}</text>
      {data.points.map((p, i) => {
        const prev = data.points[i - 1];
        return p && <g key={i}>
          {prev && <line x1={prev.x} x2={p.x} y1={prev.y} y2={p.y} stroke="currentColor" strokeWidth="2" />}
          <circle cx={p.x} cy={p.y} r="3" fill="currentColor"><title>{p.group} · {p.value}</title></circle>
        </g>;
      })}
      <text x="100" y="188">{data.first.slice(0, 28)}</text>
      <text x="600" y="188" textAnchor="end">{data.last.slice(0, 28)}</text>
    </svg>
  </div>;
}
