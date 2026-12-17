import type { TrendPoint } from "../../hooks/useTrendSeries";
import type { VariableHistorySample } from "../../api/objectsCore";
import { isPlottableTelemetryQuality } from "./telemetryQuality";

export function historyPoints(samples: VariableHistorySample[], formatDate?: (ts: string) => string): TrendPoint[] {
  return samples.flatMap(({ ts, value, quality }) => {
    const t = Date.parse(ts);
    if (!Number.isFinite(t)) return [];
    return [{
      t,
      time: formatDate ? formatDate(ts) : new Date(t).toLocaleString(),
      quality: quality?.trim().toUpperCase() || undefined,
      value: isPlottableTelemetryQuality(quality) && Number.isFinite(value) ? value : null,
    }];
  }).sort((a, b) => a.t - b.t);
}

type PlotRow = TrendPoint & { comparison?: number | null };

// Only bucketed series share a grid. Never invent or interpolate raw observations.
export function historyPlot(points: TrendPoint[], other: TrendPoint[], bucket: string | null): PlotRow[] {
  if (!bucket) return points;
  const rows = new Map<number, PlotRow>();
  for (const point of points) rows.set(point.t, { ...point, comparison: null });
  for (const point of other) {
    const row = rows.get(point.t) ?? { ...point, value: null };
    rows.set(point.t, { ...row, comparison: point.value });
  }
  const interval = { "5m": 300000, "1h": 3600000, "8h": 28800000 }[bucket];
  const result: PlotRow[] = [];
  for (const row of [...rows.values()].sort((a, b) => a.t - b.t)) {
    const previous = result.at(-1);
    if (previous && interval && row.t - previous.t > interval) {
      result.push({ t: previous.t + interval, time: "", value: null, comparison: null });
    }
    result.push(row);
  }
  return result;
}
