import type { ReportSummary } from "../../api/reports";
import { chartData, type PageBlock } from "./reportPage";

export default function ReportChart({ block, summary }: { block: PageBlock; summary?: ReportSummary }) {
  const chart = chartData(block, summary);
  if (!chart) return null;
  return <div className="rp-bars">
    <strong>{chart.title}</strong>
    {chart.bars.map((bar, i) => <div className="rp-bar" key={i}>
      <span>{bar.group}</span>
      <svg aria-hidden="true" width="100%" height="14">
        <rect width="100%" height="100%" fill="currentColor" opacity=".08" />
        <rect x={bar.left + "%"} width={bar.width + "%"} height="100%" fill="currentColor" />
        <rect x={chart.zero + "%"} width="1" height="100%" fill="currentColor" />
      </svg>
      <strong>{bar.value}</strong>
    </div>)}
  </div>;
}
